package com.example

import android.content.Context
import android.content.Intent
import android.util.Base64
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun `verifica configuracao do aplicativo e recursos em portugues`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("Feira Fácil", context.getString(R.string.app_name))
        assertEquals("Não foi possível salvar", context.getString(R.string.error_save_failed))
        assertEquals("com.feirafacil.app", context.packageName)
    }

    @Test
    fun `verifica presenca do HTML original e das duas correcoes autorizadas nos assets do APK`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val htmlContent = context.assets.open("public/index.html").bufferedReader().use { it.readText() }
        val bridgeContent = context.assets.open("public/native-bridge.js").bufferedReader().use { it.readText() }

        // Verifica que o HTML original e todas as 5 abas estão presentes
        assertTrue(htmlContent.contains("Feira Fácil — Estoque, Vendas e Cardápio"))
        assertTrue(htmlContent.contains("id=\"tab-feira\""))
        assertTrue(htmlContent.contains("id=\"tab-gastos\""))
        assertTrue(htmlContent.contains("id=\"tab-resumo\""))
        assertTrue(htmlContent.contains("id=\"tab-catalogo\""))
        assertTrue(htmlContent.contains("id=\"tab-cardapio\""))

        // Verifica persistência offline IndexedDB + fallback localStorage
        assertTrue(htmlContent.contains("const DB_NAME = 'FeiraFacilDB'"))
        assertTrue(htmlContent.contains("const LS_KEY = 'feira_facil_fallback_v2'"))

        // Verifica FIX 1: FeiraNative.exitApp() na segunda tentativa de Voltar
        assertTrue(htmlContent.contains("FeiraNative.exitApp()"))
        assertTrue(htmlContent.contains("Toque em Voltar de novo para sair"))

        // Verifica FIX 2: Mensagem "Não foi possível salvar" sem fallback silencioso em caso de erro nativo
        assertTrue(htmlContent.contains("showToast('Não foi possível salvar'"))

        // Verifica ponte nativa native-bridge.js
        assertTrue(bridgeContent.contains("FeiraNativeAndroid"))
        assertTrue(bridgeContent.contains("exitApp"))
        assertTrue(bridgeContent.contains("saveBase64File"))
    }

    @Test
    fun `verifica FeiraNativeBridge exitApp encerra a Activity corretamente`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        var exitCallbackInvoked = false
        val bridge = FeiraNativeBridge(
            context = context,
            activityProvider = { null },
            onExitRequested = { exitCallbackInvoked = true }
        )

        assertTrue(bridge.isNativeAvailable())
        bridge.exitApp()
        assertEquals(1, bridge.exitRequestedCount)
        assertTrue(exitCallbackInvoked)
    }

    @Test
    fun `verifica FeiraNativeBridge saveBase64File salva arquivo e abre compartilhamento em caso de sucesso`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val bridge = FeiraNativeBridge(
            context = context,
            activityProvider = { null }
        )

        val sampleJson = """{"banca":"Feira Fácil","itens":14}"""
        val base64Payload = Base64.encodeToString(sampleJson.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)

        val result = bridge.saveBase64File(
            base64Data = base64Payload,
            filename = "feira-facil-backup-2026-12-09.json",
            mimeType = "application/json"
        )

        assertTrue("O salvamento nativo válido deve retornar true", result)
        assertEquals("feira-facil-backup-2026-12-09.json", bridge.lastSavedFileName)

        val exportedFile = File(context.cacheDir, "exports/feira-facil-backup-2026-12-09.json")
        assertTrue("O arquivo exportado deve existir no armazenamento local", exportedFile.exists())
        assertEquals(sampleJson, exportedFile.readText(Charsets.UTF_8))

        val sharedIntent = bridge.lastSharedIntent
        assertNotNull("A folha de compartilhamento do Android deve ser acionada", sharedIntent)
        assertEquals(Intent.ACTION_CHOOSER, sharedIntent?.action)
    }

    @Test
    fun `verifica FeiraNativeBridge saveBase64File retorna false quando ocorre erro nativo`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val bridge = FeiraNativeBridge(
            context = context,
            activityProvider = { null }
        )

        // 1. Dados vazios/inválidos devem falhar claramente (retornando false)
        assertFalse(bridge.saveBase64File("", "arquivo.png", "image/png"))
        assertFalse(bridge.saveBase64File("dGVzdGU=", "", "image/png"))

        // 2. Falha simulada de E/S na ponte nativa deve retornar false para exibir "Não foi possível salvar"
        bridge.forceSaveFailureForTesting = true
        val validBase64 = Base64.encodeToString("teste".toByteArray(), Base64.NO_WRAP)
        assertFalse(bridge.saveBase64File(validBase64, "fechamento.png", "image/png"))
    }

    @Test
    fun `verifica inicializacao da MainActivity e configuracao offline do WebView`() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                assertNotNull(activity.nativeBridge)
                val loadedUrl = shadowOf(
                    activity.window.decorView.findViewWithTagOrFirstWebView()
                )?.lastLoadedUrl
                assertEquals("file:///android_asset/public/index.html", loadedUrl)
            }
        }
    }

    private fun android.view.View.findViewWithTagOrFirstWebView(): android.webkit.WebView? {
        if (this is android.webkit.WebView) return this
        if (this is android.view.ViewGroup) {
            for (i in 0 until childCount) {
                val found = getChildAt(i).findViewWithTagOrFirstWebView()
                if (found != null) return found
            }
        }
        return null
    }
}
