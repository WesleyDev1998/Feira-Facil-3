# Feira Fácil — Aplicativo Android Offline (`.apk`)

Conversão oficial do aplicativo **Feira Fácil — Estoque, Vendas e Cardápio** para Android (`com.feirafacil.app`), preservando 100% da interface original, regras de negócio, cálculos e persistência local (`IndexedDB` + fallback `localStorage`).

## Estrutura do Projeto

- `index.html` / `www/index.html` / `app/src/main/assets/public/index.html`: Aplicação original **Feira Fácil** com as duas únicas correções autorizadas:
  1. **Botão Voltar do Android (`initBackHandling`)**: No segundo toque consecutivo em Voltar para sair, aciona `FeiraNative.exitApp()`.
  2. **Tratamento de Erro no Salvamento Nativo (`deliverBlob`)**: Caso o salvamento nativo falhe, não executa fallback silencioso e exibe `"Não foi possível salvar"`.
- `native-bridge.js`: Ponte JavaScript compatível com `FeiraNative.exitApp()` e `FeiraNative.saveFile(blob, filename, mimeType)` para Android WebView, Capacitor e navegadores comuns.
- `capacitor.config.json` & `package.json`: Configuração Capacitor para sincronização e empacotamento Android.
- `app/src/main/java/com/example/MainActivity.kt` & `FeiraNativeBridge.kt`: Container nativo Android WebView com suporte a `IndexedDB`, `localStorage`, botão Voltar nativo, salvamento direto na pasta `Downloads` e abertura da folha de compartilhamento do sistema.
- `.github/workflows/build-apk.yml`: Workflow do GitHub Actions para geração automática e manual do arquivo `.apk`.

## Como Baixar e Instalar o APK pelo GitHub

1. No repositório do GitHub, toque na aba **Actions** (Ações).
2. Selecione o workflow **Build Feira Fácil Android APK** (`.github/workflows/build-apk.yml`).
3. Para gerar um novo build manualmente, toque em **Run workflow** -> **Run workflow**.
4. Aguarde a conclusão da execução (ícone verde ✅) e abra a execução concluída.
5. Role até a seção **Artifacts** (Artefatos) e baixe o arquivo **`feira-facil-debug-apk`** (contém o `app-debug.apk` dentro do `.zip`).
6. Extraia o arquivo `.zip` no celular Android, toque em `app-debug.apk` e confirme a instalação (caso solicitado pelo Android, autorize a opção *"Instalar apps desconhecidos"* para o seu navegador ou gerenciador de arquivos).
