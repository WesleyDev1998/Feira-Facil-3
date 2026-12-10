import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import vm from 'node:vm';

const rootDir = process.cwd();
const htmlPath = path.join(rootDir, 'index.html');
const bridgePath = path.join(rootDir, 'native-bridge.js');
const capConfigPath = path.join(rootDir, 'capacitor.config.json');
const androidAssetHtmlPath = path.join(rootDir, 'app/src/main/assets/public/index.html');
const androidAssetBridgePath = path.join(rootDir, 'app/src/main/assets/public/native-bridge.js');

test('Capacitor configuration and Android assets are present and synchronized', () => {
  assert.ok(fs.existsSync(htmlPath), 'index.html deve existir na raiz');
  assert.ok(fs.existsSync(bridgePath), 'native-bridge.js deve existir na raiz');
  assert.ok(fs.existsSync(capConfigPath), 'capacitor.config.json deve existir');
  assert.ok(fs.existsSync(androidAssetHtmlPath), 'app/src/main/assets/public/index.html deve existir');
  assert.ok(fs.existsSync(androidAssetBridgePath), 'app/src/main/assets/public/native-bridge.js deve existir');

  const capConfig = JSON.parse(fs.readFileSync(capConfigPath, 'utf8'));
  assert.equal(capConfig.appId, 'com.feirafacil.app');
  assert.equal(capConfig.appName, 'Feira Fácil');
  assert.equal(capConfig.webDir, 'www');

  const rootHtml = fs.readFileSync(htmlPath, 'utf8');
  const assetHtml = fs.readFileSync(androidAssetHtmlPath, 'utf8');
  assert.equal(rootHtml, assetHtml, 'index.html da raiz e de assets/public devem ser idênticos');
  assert.ok(rootHtml.includes('<script src="native-bridge.js"></script>'), 'index.html deve carregar native-bridge.js');
});

test('FIX 1 & FIX 2 are accurately applied in index.html without removing original features', () => {
  const html = fs.readFileSync(htmlPath, 'utf8');

  // Preservação das 5 abas e 14 itens padrão do catálogo
  assert.ok(html.includes('id="tab-feira"'));
  assert.ok(html.includes('id="tab-gastos"'));
  assert.ok(html.includes('id="tab-resumo"'));
  assert.ok(html.includes('id="tab-catalogo"'));
  assert.ok(html.includes('id="tab-cardapio"'));
  assert.ok(html.includes("const DB_NAME = 'FeiraFacilDB'"));
  assert.ok(html.includes("const LS_KEY = 'feira_facil_fallback_v2'"));

  // FIX 1: FeiraNative.exitApp() no segundo toque do botão Voltar
  const initBackMatch = html.match(/function initBackHandling\(\) \{[\s\S]*?\n      \}/);
  assert.ok(initBackMatch, 'initBackHandling deve existir');
  assert.ok(
    initBackMatch[0].includes('FeiraNative.exitApp()'),
    'initBackHandling deve chamar FeiraNative.exitApp() na segunda tentativa de Voltar'
  );
  assert.ok(
    initBackMatch[0].includes("showToast('Toque em Voltar de novo para sair')"),
    'initBackHandling deve preservar o aviso do primeiro toque em Voltar'
  );

  // FIX 2: Tratamento de erro no salvamento nativo em deliverBlob
  const deliverBlobMatch = html.match(/async function deliverBlob\(blob, filename\) \{[\s\S]*?\n      \}/);
  assert.ok(deliverBlobMatch, 'deliverBlob deve existir');
  assert.ok(
    deliverBlobMatch[0].includes("showToast('Não foi possível salvar'") &&
    deliverBlobMatch[0].includes("return 'error';"),
    'deliverBlob deve exibir "Não foi possível salvar" e retornar "error" sem cair no fallback quando o save nativo falhar'
  );
});

test('native-bridge.js handles exitApp, back-button forwarding, native save success, and native save failure', async () => {
  const bridgeCode = fs.readFileSync(bridgePath, 'utf8');

  let exitCalled = 0;
  let savedCalls = [];
  let shouldFailSave = false;
  let historyBackCalled = 0;

  class MockFileReader {
    readAsDataURL(blob) {
      setTimeout(() => {
        if (blob && blob.__corrupt) {
          if (this.onerror) this.onerror(new Error('Falha de leitura'));
          return;
        }
        const b64 = Buffer.from(blob.content || 'conteudo-teste').toString('base64');
        this.result = `data:${blob.type || 'text/plain'};base64,${b64}`;
        if (this.onloadend) this.onloadend();
      }, 1);
    }
  }

  class MockBlob {
    constructor(parts, opts = {}) {
      this.content = parts.join('');
      this.type = opts.type || 'application/octet-stream';
    }
  }

  const sandbox = {
    window: null,
    Blob: MockBlob,
    File: MockBlob,
    FileReader: MockFileReader,
    btoa: (s) => Buffer.from(s, 'binary').toString('base64'),
    unescape: (s) => s,
    encodeURIComponent
  };
  sandbox.window = {
    history: {
      back: () => { historyBackCalled += 1; }
    },
    FeiraNativeAndroid: {
      exitApp: () => { exitCalled += 1; },
      saveBase64File: (b64, name, mime) => {
        if (shouldFailSave) return false;
        savedCalls.push({ b64, name, mime });
        return true;
      }
    }
  };

  vm.createContext(sandbox);
  vm.runInContext(bridgeCode, sandbox);

  const FeiraNative = sandbox.window.FeiraNative;
  assert.ok(FeiraNative, 'window.FeiraNative deve ser inicializado');
  assert.equal(FeiraNative.isNative(), true, 'Deve detectar ambiente nativo Android');

  // 1. Teste de FeiraNative.exitApp()
  FeiraNative.exitApp();
  assert.equal(exitCalled, 1, 'FeiraNative.exitApp() deve acionar FeiraNativeAndroid.exitApp()');

  // 2. Teste de encaminhamento do botão Voltar
  FeiraNative.onAndroidBackPressed();
  assert.equal(historyBackCalled, 1, 'onAndroidBackPressed deve acionar history.back() para o listener popstate');

  // 3. Teste de salvamento nativo com sucesso
  const testBlob = new MockBlob(['{"ok":true}'], { type: 'application/json' });
  const saveRes = await FeiraNative.saveFile(testBlob, 'backup.json', 'application/json');
  assert.equal(saveRes, true);
  assert.equal(savedCalls.length, 1);
  assert.equal(savedCalls[0].name, 'backup.json');
  assert.equal(savedCalls[0].mime, 'application/json');

  // 4. Teste de falha no salvamento nativo
  shouldFailSave = true;
  await assert.rejects(
    async () => {
      await FeiraNative.saveFile(testBlob, 'backup-erro.json', 'application/json');
    },
    /Não foi possível salvar/,
    'Quando saveBase64File retorna false, FeiraNative.saveFile deve rejeitar com "Não foi possível salvar"'
  );
});

test('GitHub Actions workflow overrides setup-android packages without obsolete tools package', () => {
  const workflowPath = path.join(rootDir, '.github/workflows/build-apk.yml');
  assert.ok(fs.existsSync(workflowPath), '.github/workflows/build-apk.yml deve existir');
  const yml = fs.readFileSync(workflowPath, 'utf8');

  assert.ok(yml.includes('uses: android-actions/setup-android@v3'), 'Deve usar setup-android@v3');
  const pkgMatch = yml.match(/packages:\s*['"]([^'"]+)['"]/);
  assert.ok(pkgMatch, 'Deve especificar explicitamente o parâmetro packages em setup-android');
  const pkgTokens = pkgMatch[1].trim().split(/\s+/);
  assert.ok(!pkgTokens.includes('tools'), 'Não deve solicitar o pacote obsoleto "tools"');
  assert.ok(pkgTokens.includes('platform-tools'), 'Deve incluir platform-tools');
  assert.ok(pkgTokens.includes('platforms;android-36.1'), 'Deve incluir platforms;android-36.1');
  assert.ok(pkgTokens.includes('build-tools;36.0.0'), 'Deve incluir build-tools;36.0.0');
});

