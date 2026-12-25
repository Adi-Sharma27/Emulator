package com.pocketpc.emu

import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.ActivityInfo
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.webkit.WebViewAssetLoader
import com.pocketpc.emu.archive.ArchiveInstaller
import com.pocketpc.emu.bridge.NativeBridge
import com.pocketpc.emu.runtime.ContainerLauncher
import com.pocketpc.emu.runtime.RuntimeManager
import com.pocketpc.emu.storage.StorageRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONObject

class MainActivity : AppCompatActivity(), NativeBridge.BridgeCallbacks {

    private lateinit var webView: WebView
    private lateinit var storage: StorageRepository
    private lateinit var installer: ArchiveInstaller
    private lateinit var runtimeManager: RuntimeManager
    private lateinit var launcher: ContainerLauncher

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var pendingRuntimePackId: String = "dosbox"

    private val pickArchiveLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            handleInstallArchive(uri)
        }
    }

    private val pickRuntimeLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            handleImportRuntime(uri, pendingRuntimePackId)
        }
    }

    private val pickSafFolderLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        if (uri != null) {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            runCatching { contentResolver.takePersistableUriPermission(uri, flags) }
            storage.setSafTreeUri(uri)
            emitJs("window.__onStorageUpdated && window.__onStorageUpdated(${storage.getStorageStats()});")
        }
    }

    private val exportBackupLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch(Dispatchers.IO) {
                val ok = runCatching {
                    contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(storage.exportBackupJson().toByteArray(Charsets.UTF_8))
                    }
                    true
                }.getOrDefault(false)
                emitJs("window.__onToast && window.__onToast(${JSONObject.quote(if (ok) "Backup exported cleanly." else "Backup export failed.")});")
            }
        }
    }

    private val importBackupLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch(Dispatchers.IO) {
                val msg = runCatching {
                    val raw = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: "{}"
                    val count = storage.importBackupJson(raw)
                    emitJs("window.__onLibraryChanged && window.__onLibraryChanged();")
                    "Imported $count game record(s)."
                }.getOrElse { "Backup import error: ${it.message}" }
                emitJs("window.__onToast && window.__onToast(${JSONObject.quote(msg)});")
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        storage = StorageRepository(this)
        installer = ArchiveInstaller(this, storage)
        runtimeManager = RuntimeManager(storage)
        launcher = ContainerLauncher(storage, runtimeManager)

        val settings = storage.getSettingsJson()
        onSetKeepScreenOn(settings.optBoolean("keepScreenOn", true))
        onSetOrientation(settings.optString("orientation", "auto"))

        webView = WebView(this)
        setContentView(webView)

        val assetLoader = WebViewAssetLoader.Builder()
            .setDomain("appassets.androidplatform.net")
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            mediaPlaybackRequiresUserGesture = false
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
        }

        webView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView,
                request: WebResourceRequest
            ): WebResourceResponse? = assetLoader.shouldInterceptRequest(request.url)
        }

        webView.addJavascriptInterface(
            NativeBridge(this, storage, runtimeManager, this),
            "AndroidBridge"
        )

        webView.loadUrl("https://appassets.androidplatform.net/assets/www/index.html")
        onSetImmersive(true)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                webView.evaluateJavascript("Boolean(window.__onAndroidBack && window.__onAndroidBack())") { result ->
                    if (result != "true") {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                        isEnabled = true
                    }
                }
            }
        })
    }

    private fun handleInstallArchive(uri: Uri) {
        scope.launch {
            val result = installer.installGameArchive(uri) { phase, percent, detail, files, bytes ->
                val payload = JSONObject().apply {
                    put("phase", phase)
                    put("percent", percent)
                    put("detail", detail)
                    put("files", files)
                    put("bytes", bytes)
                }
                emitJs("window.__onInstallProgress && window.__onInstallProgress($payload);")
            }
            result.onSuccess { entry ->
                emitJs("window.__onInstallComplete && window.__onInstallComplete(${entry.toJson()});")
            }.onFailure { err ->
                val msg = JSONObject.quote(err.message ?: "Archive extraction failed.")
                emitJs("window.__onInstallError && window.__onInstallError($msg);")
            }
        }
    }

    private fun handleImportRuntime(uri: Uri, packId: String) {
        scope.launch {
            emitJs("window.__onToast && window.__onToast(${JSONObject.quote("Importing $packId runtime pack...")});")
            val res = installer.extractArchiveToDir(uri, runtimeManager.getPackDir(packId))
            res.onSuccess { count ->
                runtimeManager.markBinariesExecutable(packId)
                emitJs("window.__onRuntimesUpdated && window.__onRuntimesUpdated();")
                emitJs("window.__onToast && window.__onToast(${JSONObject.quote("Imported $packId pack ($count files).")});")
            }.onFailure { err ->
                emitJs("window.__onToast && window.__onToast(${JSONObject.quote("Runtime import failed: ${err.message}")});")
            }
        }
    }

    override fun onPickGameArchive() {
        runOnUiThread {
            pickArchiveLauncher.launch(arrayOf("*/*"))
        }
    }

    override fun onPickRuntimePack(packId: String) {
        pendingRuntimePackId = packId
        runOnUiThread {
            pickRuntimeLauncher.launch(arrayOf("*/*"))
        }
    }

    override fun onPickSafFolder() {
        runOnUiThread {
            pickSafFolderLauncher.launch(null)
        }
    }

    override fun onExportBackup() {
        runOnUiThread {
            exportBackupLauncher.launch("pocketpc-emu-backup.json")
        }
    }

    override fun onImportBackup() {
        runOnUiThread {
            importBackupLauncher.launch(arrayOf("application/json", "*/*"))
        }
    }

    override fun onCancelInstall() {
        installer.cancel()
    }

    override fun onLaunchGame(gameId: String, mode: String): String {
        val game = storage.listGames().firstOrNull { it.id == gameId }
            ?: return JSONObject().apply {
                put("started", false)
                put("reason", "not_found")
            }.toString()

        storage.upsertGame(game.copy(lastPlayedAt = System.currentTimeMillis()))

        val res = launcher.prepareAndLaunch(
            scope = scope,
            game = game,
            launchMode = mode,
            onLog = { line ->
                emitJs("window.__onRuntimeLog && window.__onRuntimeLog(${JSONObject.quote(line)});")
            },
            onExit = { code, reason ->
                val payload = JSONObject().apply {
                    put("code", code)
                    put("reason", reason)
                }
                emitJs("window.__onRuntimeExit && window.__onRuntimeExit($payload);")
            }
        )
        return res.toString()
    }

    override fun onStopActiveGame() {
        launcher.stopActive()
    }

    override fun onVibrate(durationMs: Long) {
        val ms = durationMs.coerceIn(5L, 120L)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = getSystemService(VIBRATOR_MANAGER_SERVICE) as VibratorManager
                vm.defaultVibrator.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                val v = getSystemService(VIBRATOR_SERVICE) as Vibrator
                v.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
            }
        }
    }

    override fun onSetImmersive(enabled: Boolean) {
        runOnUiThread {
            WindowCompat.setDecorFitsSystemWindows(window, !enabled)
            val controller = WindowInsetsControllerCompat(window, window.decorView)
            if (enabled) {
                controller.hide(WindowInsetsCompat.Type.systemBars())
                controller.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            } else {
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    override fun onSetKeepScreenOn(enabled: Boolean) {
        runOnUiThread {
            if (enabled) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    override fun onSetOrientation(mode: String) {
        runOnUiThread {
            requestedOrientation = when (mode) {
                "landscape" -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                "portrait" -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (isGamepadSource(event.source)) {
            val payload = JSONObject().apply {
                put("type", "key")
                put("down", true)
                put("code", keyCode)
                put("label", KeyEvent.keyCodeToString(keyCode))
            }
            emitJs("window.__onNativeGamepad && window.__onNativeGamepad($payload);")
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (isGamepadSource(event.source)) {
            val payload = JSONObject().apply {
                put("type", "key")
                put("down", false)
                put("code", keyCode)
                put("label", KeyEvent.keyCodeToString(keyCode))
            }
            emitJs("window.__onNativeGamepad && window.__onNativeGamepad($payload);")
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (isGamepadSource(event.source) && event.action == MotionEvent.ACTION_MOVE) {
            val payload = JSONObject().apply {
                put("type", "axis")
                put("lx", event.getAxisValue(MotionEvent.AXIS_X))
                put("ly", event.getAxisValue(MotionEvent.AXIS_Y))
                put("rx", event.getAxisValue(MotionEvent.AXIS_Z))
                put("ry", event.getAxisValue(MotionEvent.AXIS_RZ))
                put("hatX", event.getAxisValue(MotionEvent.AXIS_HAT_X))
                put("hatY", event.getAxisValue(MotionEvent.AXIS_HAT_Y))
            }
            emitJs("window.__onNativeGamepad && window.__onNativeGamepad($payload);")
            return true
        }
        return super.onGenericMotionEvent(event)
    }

    private fun isGamepadSource(source: Int): Boolean {
        return (source and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
            (source and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK ||
            (source and InputDevice.SOURCE_DPAD) == InputDevice.SOURCE_DPAD
    }

    private fun emitJs(js: String) {
        runOnUiThread {
            if (!isDestroyed && ::webView.isInitialized) {
                webView.evaluateJavascript(js, null)
            }
        }
    }

    override fun onDestroy() {
        launcher.stopActive()
        installer.cancel()
        scope.cancel()
        if (::webView.isInitialized) {
            webView.destroy()
        }
        super.onDestroy()
    }
}
