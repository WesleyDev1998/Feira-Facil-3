package com.example

import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Base64
import android.webkit.JavascriptInterface
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream

/**
 * Ponte JavaScript <-> Android (@JavascriptInterface "FeiraNativeAndroid")
 * utilizada pelo script native-bridge.js do aplicativo Feira Fácil.
 */
class FeiraNativeBridge(
    private val context: Context,
    private val activityProvider: () -> Activity?,
    private val onExitRequested: (() -> Unit)? = null
) {
    @Volatile
    var forceSaveFailureForTesting: Boolean = false

    @Volatile
    var exitRequestedCount: Int = 0
        private set

    @Volatile
    var lastSavedFileName: String? = null
        private set

    @Volatile
    var lastSavedFileBytes: ByteArray? = null
        private set

    @Volatile
    var lastSharedIntent: Intent? = null
        private set

    private val mainHandler = Handler(Looper.getMainLooper())

    @JavascriptInterface
    fun isNativeAvailable(): Boolean = true

    @JavascriptInterface
    fun exitApp() {
        exitRequestedCount += 1
        onExitRequested?.invoke()
        mainHandler.post {
            val act = activityProvider()
            if (act != null && !act.isFinishing) {
                act.finishAffinity()
            }
        }
    }

    /**
     * Salva um arquivo codificado em Base64 na pasta Downloads do Android
     * e abre a folha de compartilhamento do sistema (Intent.ACTION_SEND).
     * Retorna true em caso de sucesso, ou false em caso de falha para que a aplicação
     * exiba "Não foi possível salvar".
     */
    @JavascriptInterface
    fun saveBase64File(base64Data: String?, filename: String?, mimeType: String?): Boolean {
        if (forceSaveFailureForTesting) {
            return false
        }
        val rawName = filename?.trim().orEmpty()
        val rawBase64 = base64Data?.trim().orEmpty()
        if (rawName.isEmpty() || rawBase64.isEmpty()) {
            return false
        }

        val sanitizedName = rawName.replace(Regex("[^A-Za-z0-9._-]"), "_")
            .takeIf { it.isNotBlank() } ?: return false

        val cleanBase64 = if (rawBase64.contains(",")) {
            rawBase64.substringAfter(",")
        } else {
            rawBase64
        }

        val bytes = try {
            Base64.decode(cleanBase64, Base64.DEFAULT)
        } catch (e: Exception) {
            return false
        }
        if (bytes.isEmpty()) {
            return false
        }

        val resolvedMime = mimeType?.takeIf { it.isNotBlank() } ?: when {
            sanitizedName.endsWith(".png", ignoreCase = true) -> "image/png"
            sanitizedName.endsWith(".json", ignoreCase = true) -> "application/json"
            else -> "application/octet-stream"
        }

        return try {
            // 1. Grava cópia local em cacheDir/exports para compartilhamento via FileProvider
            val exportsDir = File(context.cacheDir, "exports")
            if (!exportsDir.exists() && !exportsDir.mkdirs()) {
                return false
            }
            val localExportFile = File(exportsDir, sanitizedName)
            FileOutputStream(localExportFile).use { out ->
                out.write(bytes)
                out.flush()
            }

            // 2. Grava na pasta pública Downloads do Android
            val downloadsUri = saveToPublicDownloads(sanitizedName, resolvedMime, bytes)

            lastSavedFileName = sanitizedName
            lastSavedFileBytes = bytes

            // 3. Abre folha de compartilhamento (Share sheet)
            val shareUri = try {
                FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    localExportFile
                )
            } catch (_: Exception) {
                downloadsUri
            }

            if (shareUri != null) {
                openShareChooser(shareUri, sanitizedName, resolvedMime)
            }
            true
        } catch (e: Exception) {
            false
        }
    }

    private fun saveToPublicDownloads(
        fileName: String,
        mimeType: String,
        bytes: ByteArray
    ): Uri? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, mimeType)
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            if (uri != null) {
                resolver.openOutputStream(uri)?.use { out ->
                    out.write(bytes)
                    out.flush()
                } ?: throw IllegalStateException("Falha ao abrir OutputStream no MediaStore")

                val doneValues = ContentValues().apply {
                    put(MediaStore.Downloads.IS_PENDING, 0)
                }
                resolver.update(uri, doneValues, null, null)
                return uri
            }
        }

        // Fallback para API < 29 ou ambientes onde MediaStore não retorna URI (ex: testes JVM)
        val downloadsDir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: File(context.filesDir, "exports")
        if (!downloadsDir.exists()) {
            downloadsDir.mkdirs()
        }
        val destFile = File(downloadsDir, fileName)
        FileOutputStream(destFile).use { out ->
            out.write(bytes)
            out.flush()
        }
        return Uri.fromFile(destFile)
    }

    private fun openShareChooser(uri: Uri, fileName: String, mimeType: String) {
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TITLE, fileName)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooserTitle = context.getString(R.string.share_file_chooser_title)
        val chooserIntent = Intent.createChooser(sendIntent, chooserTitle).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        lastSharedIntent = chooserIntent
        mainHandler.post {
            try {
                val act = activityProvider()
                if (act != null && !act.isFinishing) {
                    act.startActivity(chooserIntent)
                } else {
                    context.startActivity(chooserIntent)
                }
            } catch (_: Exception) {
                // Em dispositivos sem app compatível para o chooser, o arquivo já permanece salvo em Downloads
            }
        }
    }
}
