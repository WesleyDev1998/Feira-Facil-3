package com.example

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.viewinterop.AndroidView
import com.example.ui.theme.MyApplicationTheme

class MainActivity : ComponentActivity() {

    private var webViewRef: WebView? = null
    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    lateinit var nativeBridge: FeiraNativeBridge
        private set

    private val fileChooserLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val callback = filePathCallback
        filePathCallback = null
        if (callback == null) return@registerForActivityResult

        if (result.resultCode == Activity.RESULT_OK) {
            val data = result.data
            val uris = WebChromeClient.FileChooserParams.parseResult(result.resultCode, data)
                ?: data?.data?.let { arrayOf(it) }
            callback.onReceiveValue(uris)
        } else {
            callback.onReceiveValue(null)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        nativeBridge = FeiraNativeBridge(
            context = applicationContext,
            activityProvider = { this }
        )

        // Intercepta o botão Voltar do Android e encaminha para a lógica popstate do Feira Fácil.
        // Na 2ª tentativa de sair, o próprio HTML corrigido invoca FeiraNative.exitApp().
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    dispatchBackToWebView()
                }
            }
        )

        setContent {
            MyApplicationTheme {
                FeiraFacilWebViewScreen(
                    onWebViewCreated = { wv ->
                        webViewRef = wv
                        configureWebView(wv)
                    }
                )
            }
        }
    }

    fun dispatchBackToWebView() {
        val wv = webViewRef
        if (wv != null) {
            wv.evaluateJavascript(
                "(function(){ if (window.FeiraNative && typeof window.FeiraNative.onAndroidBackPressed === 'function') { window.FeiraNative.onAndroidBackPressed(); } else { history.back(); } })();",
                null
            )
        } else {
            finishAffinity()
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureWebView(webView: WebView) {
        webView.setBackgroundColor(Color.parseColor("#0F172A"))
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            allowFileAccess = true
            allowContentAccess = true
            @Suppress("DEPRECATION")
            allowFileAccessFromFileURLs = true
            @Suppress("DEPRECATION")
            allowUniversalAccessFromFileURLs = true
            cacheMode = WebSettings.LOAD_DEFAULT
            mediaPlaybackRequiresUserGesture = false
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
        }

        // Registra a ponte nativa Android acessível por native-bridge.js
        webView.addJavascriptInterface(nativeBridge, "FeiraNativeAndroid")

        webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                // Garante que saveFile esteja vinculado quando FeiraNativeAndroid está ativo
                view?.evaluateJavascript(
                    "(function(){ if (window.FeiraNative && typeof window.FeiraNative.nativeSaveFile === 'function') { window.FeiraNative.saveFile = window.FeiraNative.nativeSaveFile; } })();",
                    null
                )
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                this@MainActivity.filePathCallback?.onReceiveValue(null)
                this@MainActivity.filePathCallback = filePathCallback

                return try {
                    val acceptTypes = fileChooserParams?.acceptTypes
                        ?.filter { it.isNotBlank() }
                        .orEmpty()
                    val mimeType = when {
                        acceptTypes.any { it.contains("image") } -> "image/*"
                        acceptTypes.any { it.contains("json") } -> "application/json"
                        else -> "*/*"
                    }
                    val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = mimeType
                    }
                    val chooser = Intent.createChooser(
                        intent,
                        getString(R.string.file_picker_chooser_title)
                    )
                    fileChooserLauncher.launch(chooser)
                    true
                } catch (e: Exception) {
                    this@MainActivity.filePathCallback = null
                    false
                }
            }
        }

        if (webView.url == null) {
            webView.loadUrl("file:///android_asset/public/index.html")
        }
    }

    override fun onPause() {
        // Dispara flushPersist() via visibilitychange/pagehide antes de pausar
        webViewRef?.evaluateJavascript(
            "(function(){ try { window.dispatchEvent(new Event('pagehide')); } catch(e){} })();",
            null
        )
        super.onPause()
    }

    override fun onDestroy() {
        webViewRef = null
        super.onDestroy()
    }
}

@Composable
fun FeiraFacilWebViewScreen(
    onWebViewCreated: (WebView) -> Unit
) {
    val contentDesc = stringResource(id = R.string.webview_content_description)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(androidx.compose.ui.graphics.Color(0xFF0F172A))
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .testTag("feira_facil_root_container")
    ) {
        AndroidView(
            modifier = Modifier
                .fillMaxSize()
                .testTag("feira_facil_webview")
                .semantics { contentDescription = contentDesc },
            factory = { ctx ->
                WebView(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    onWebViewCreated(this)
                }
            }
        )
    }
}
