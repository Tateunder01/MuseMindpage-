package app.pdfreader

import android.content.Intent
import androidx.compose.foundation.layout.fillMaxSize
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pdfreader.ui.AppRoot
import app.pdfreader.ui.AppViewModel
import app.pdfreader.ui.ReaderTheme

class MainActivity : ComponentActivity() {
    // Android 13+: needed to show the "now reading" media notification.
    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    private val vm: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
        // Sleep timer of the audio player: when it ends, the playback is already stopped; close the app as well.
        (applicationContext as ReaderApp).container.readAloud.onSleepTimerFinished = { runOnUiThread { finishAndRemoveTask() } }
        enableEdgeToEdge()
        val showSplashOnStart = savedInstanceState == null &&
            (intent?.action == null || intent?.action == Intent.ACTION_MAIN)
        if (savedInstanceState == null) handleIntent(intent)
        setContent {
            val settings = (applicationContext as ReaderApp).container.settings
            val currentSettings by settings.state.collectAsStateWithLifecycle()
            // The reader's night switch darkens the whole interface (chat, translation, tools, settings).
            val dark = currentSettings.nightMode || isSystemInDarkTheme()
            DisposableEffect(dark) {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(
                        android.graphics.Color.TRANSPARENT,
                        android.graphics.Color.TRANSPARENT,
                    ) { dark },
                    navigationBarStyle = SystemBarStyle.auto(
                        android.graphics.Color.argb(0xe6, 0xff, 0xff, 0xff),
                        android.graphics.Color.argb(0x80, 0x1b, 0x19, 0x17),
                    ) { dark },
                )
                onDispose { }
            }
            ReaderTheme(appLanguage = currentSettings.appLanguage, night = currentSettings.nightMode) {
                // Opening animation only on a normal launch (not when another app hands us a PDF).
                var showSplash by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(showSplashOnStart) }
                androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize()) {
                    AppRoot(vm)
                    androidx.compose.animation.AnimatedVisibility(
                        visible = showSplash,
                        exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(500)),
                    ) {
                        app.pdfreader.ui.AppSplash(onDone = { showSplash = false })
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isFinishing) (applicationContext as ReaderApp).container.readAloud.onSleepTimerFinished = null
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    @Suppress("DEPRECATION")
    private fun handleIntent(incoming: Intent?) {
        val i = incoming ?: return
        // The "your handout is ready" notification: the app opens the finished result.
        if (i.action == app.pdfreader.ai.AiJobService.ACTION_OPEN) {
            app.pdfreader.ai.AiJobBridge.openRequests.value++
            return
        }
        val uri: Uri = when (i.action) {
            Intent.ACTION_VIEW -> i.data
            Intent.ACTION_SEND ->
                if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                else i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
            else -> null
        } ?: return

        // A file handed over by another app (the Files app, a browser, a messenger) is usually readable only for
        // this session. Keep a copy in the app's own storage, or the book cannot be opened again after a restart.
        lifecycleScope.launch {
            val stable = withContext(Dispatchers.IO) { keepReadable(uri) }
            vm.openDocument(stable)
        }
    }

    /** The same file under an address that stays valid: the original if the permission can be kept, else a private copy. */
    private fun keepReadable(uri: Uri): Uri {
        if (uri.scheme == "file" && uri.path?.startsWith(filesDir.path) == true) return uri
        if (uri.scheme == "content") {
            try {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                return uri
            } catch (_: Exception) {
                // No lasting permission was offered: copy the file below.
            }
        }
        return try {
            var name = "document.pdf"
            var size = -1L
            if (uri.scheme == "content") {
                contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        c.getString(0)?.let { name = it }
                        if (!c.isNull(1)) size = c.getLong(1)
                    }
                }
            } else {
                uri.lastPathSegment?.let { name = it }
            }
            name = name.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "document.pdf" }
            if (!name.endsWith(".pdf", ignoreCase = true)) name += ".pdf"
            val dir = File(filesDir, "imported/" + (uri.toString().hashCode().toUInt().toString(16) + "_" + size))
            val target = File(dir, name)
            if (target.isFile && target.length() > 0 && (size < 0 || target.length() == size)) return Uri.fromFile(target)
            dir.mkdirs()
            val part = File(dir, "$name.part")
            val input = if (uri.scheme == "file") java.io.FileInputStream(File(uri.path ?: return uri)) else contentResolver.openInputStream(uri)
            input?.use { src -> part.outputStream().use { out -> src.copyTo(out) } } ?: return uri
            if (!part.renameTo(target)) return uri
            Uri.fromFile(target)
        } catch (_: Exception) {
            uri
        }
    }
}
