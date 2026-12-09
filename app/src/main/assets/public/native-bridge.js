/**
 * Feira Fácil — Ponte Nativa Android / Capacitor (native-bridge.js)
 *
 * Responsável por:
 * 1. Detecção de ambiente nativo (Android WebView / Capacitor).
 * 2. Encerramento nativo do aplicativo via FeiraNative.exitApp().
 * 3. Integração do botão Voltar do Android com o fluxo popstate original.
 * 4. Salvamento nativo de arquivos (PNG / JSON) em Downloads + Compartilhamento Android
 *    via FeiraNative.saveFile(blob, filename, mimeType), com tratamento rigoroso de erros.
 * 5. Preservação do comportamento padrão quando executado em navegador comum.
 */
(function () {
  'use strict';

  function hasAndroidInterface() {
    return typeof window !== 'undefined' &&
      Boolean(window.FeiraNativeAndroid) &&
      typeof window.FeiraNativeAndroid.exitApp === 'function';
  }

  function hasCapacitorNative() {
    return typeof window !== 'undefined' &&
      Boolean(window.Capacitor) &&
      typeof window.Capacitor.isNativePlatform === 'function' &&
      Boolean(window.Capacitor.isNativePlatform());
  }

  function isNativeEnvironment() {
    return hasAndroidInterface() || hasCapacitorNative();
  }

  function blobToBase64(blobOrData) {
    return new Promise((resolve, reject) => {
      if (!blobOrData) {
        reject(new Error('Não foi possível salvar'));
        return;
      }
      if (typeof blobOrData === 'string') {
        const commaIdx = blobOrData.indexOf(',');
        resolve(commaIdx >= 0 ? blobOrData.slice(commaIdx + 1) : btoa(unescape(encodeURIComponent(blobOrData))));
        return;
      }
      if (typeof FileReader !== 'undefined' && (blobOrData instanceof Blob || (typeof File !== 'undefined' && blobOrData instanceof File))) {
        const reader = new FileReader();
        reader.onerror = () => reject(new Error('Não foi possível salvar'));
        reader.onloadend = () => {
          const res = typeof reader.result === 'string' ? reader.result : '';
          const commaIdx = res.indexOf(',');
          if (commaIdx < 0) {
            reject(new Error('Não foi possível salvar'));
            return;
          }
          resolve(res.slice(commaIdx + 1));
        };
        reader.readAsDataURL(blobOrData);
        return;
      }
      reject(new Error('Não foi possível salvar'));
    });
  }

  async function nativeSaveFileImpl(blob, filename, mimeType) {
    const safeName = String(filename || '').trim();
    if (!blob || !safeName) {
      throw new Error('Não foi possível salvar');
    }
    const effectiveMime = String(mimeType || (blob && blob.type) || 'application/octet-stream');
    const base64Data = await blobToBase64(blob);
    if (!base64Data) {
      throw new Error('Não foi possível salvar');
    }

    // 1. Ponte direta Android WebView (@JavascriptInterface FeiraNativeAndroid)
    if (hasAndroidInterface() && typeof window.FeiraNativeAndroid.saveBase64File === 'function') {
      const ok = window.FeiraNativeAndroid.saveBase64File(base64Data, safeName, effectiveMime);
      if (!ok) {
        throw new Error('Não foi possível salvar');
      }
      return true;
    }

    // 2. Plugins nativos Capacitor (@capacitor/filesystem + @capacitor/share)
    if (hasCapacitorNative() && window.Capacitor.Plugins) {
      const { Filesystem, Share } = window.Capacitor.Plugins;
      if (Filesystem && typeof Filesystem.writeFile === 'function') {
        const writeResult = await Filesystem.writeFile({
          path: safeName,
          data: base64Data,
          directory: 'DOCUMENTS',
          recursive: true
        });
        if (!writeResult || !writeResult.uri) {
          throw new Error('Não foi possível salvar');
        }
        if (Share && typeof Share.share === 'function') {
          try {
            await Share.share({
              title: safeName,
              url: writeResult.uri,
              dialogTitle: 'Compartilhar arquivo do Feira Fácil'
            });
          } catch (shareErr) {
            // Se o usuário apenas fechar o menu de compartilhamento, o arquivo já foi salvo com sucesso
            const msg = String((shareErr && shareErr.message) || '');
            if (!/cancel|abort|dismiss/i.test(msg)) {
              // Ignora apenas cancelamento do diálogo de share após gravação concluída
            }
          }
        }
        return true;
      }
    }

    throw new Error('Não foi possível salvar');
  }

  function exitAppImpl() {
    try {
      if (hasAndroidInterface()) {
        window.FeiraNativeAndroid.exitApp();
        return true;
      }
      if (hasCapacitorNative() &&
          window.Capacitor.Plugins &&
          window.Capacitor.Plugins.App &&
          typeof window.Capacitor.Plugins.App.exitApp === 'function') {
        window.Capacitor.Plugins.App.exitApp();
        return true;
      }
    } catch (err) {
      // fallback abaixo
    }
    try {
      if (typeof window !== 'undefined' && window.history && typeof window.history.back === 'function') {
        window.history.back();
      }
    } catch (e) {}
    return false;
  }

  function handleNativeBackButton() {
    try {
      if (typeof window !== 'undefined' && window.history && typeof window.history.back === 'function') {
        window.history.back();
      }
    } catch (e) {}
  }

  // Configura listener do plugin @capacitor/app quando presente no runtime Capacitor
  function registerCapacitorBackListener() {
    try {
      if (hasCapacitorNative() &&
          window.Capacitor.Plugins &&
          window.Capacitor.Plugins.App &&
          typeof window.Capacitor.Plugins.App.addListener === 'function') {
        window.Capacitor.Plugins.App.addListener('backButton', () => {
          handleNativeBackButton();
        });
      }
    } catch (e) {}
  }

  const existing = (typeof window !== 'undefined' && window.FeiraNative && typeof window.FeiraNative === 'object')
    ? window.FeiraNative
    : {};

  const bridge = Object.assign(existing, {
    isNative: isNativeEnvironment,
    exitApp: existing.exitApp || exitAppImpl,
    onAndroidBackPressed: handleNativeBackButton,
    nativeSaveFile: nativeSaveFileImpl
  });

  // Define saveFile por padrão quando em ambiente nativo Android/Capacitor
  // Em navegador comum, não sobrescreve para manter o fluxo nativo do browser,
  // a menos que saveFile já tenha sido injetado ou o ambiente seja nativo.
  if (isNativeEnvironment() && typeof bridge.saveFile !== 'function') {
    bridge.saveFile = nativeSaveFileImpl;
  }

  if (typeof window !== 'undefined') {
    window.FeiraNative = bridge;
    registerCapacitorBackListener();
  }
})();
