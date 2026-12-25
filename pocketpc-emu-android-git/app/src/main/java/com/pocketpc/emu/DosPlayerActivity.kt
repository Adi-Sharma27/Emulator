package com.pocketpc.emu

import android.annotation.SuppressLint
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewClientCompat
import java.io.File
import java.io.FileInputStream
import java.net.URLEncoder

/**
 * Plays MS-DOS games completely offline using bundled create-dosbox (js-dos v7)
 * served over https://appassets.androidplatform.net via WebViewAssetLoader.
 */
class DosPlayerActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_TITLE = "extra_title"
        const val EXTRA_BUNDLE_PATH = "extra_bundle_path"
    }

    private lateinit var webView: WebView
    private var bundleFile: File? = null

    @SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_dos_player)
        enterImmersive()

        val path = intent.getStringExtra(EXTRA_BUNDLE_PATH) ?: ""
        bundleFile = File(path).takeIf { it.exists() }
        webView = findViewById(R.id.webViewDos)
        webView.setBackgroundColor(android.graphics.Color.BLACK)

        val assetLoader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()

        webView.webViewClient = object : WebViewClientCompat() {
            override fun shouldInterceptRequest(
                view: WebView,
                request: WebResourceRequest
            ): WebResourceResponse? {
                val url = request.url
                if (url.host == "appassets.androidplatform.net" && url.path == "/bundle/game.jsdos") {
                    val f = bundleFile ?: return null
                    return try {
                        WebResourceResponse("application/zip", null, FileInputStream(f))
                    } catch (_: Exception) {
                        null
                    }
                }
                val resp = assetLoader.shouldInterceptRequest(url)
                if (resp != null && url.path?.endsWith(".wasm") == true) {
                    return WebResourceResponse("application/wasm", null, resp.data)
                }
                return resp
            }
        }

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = false
            allowFileAccessFromFileURLs = false
            allowUniversalAccessFromFileURLs = false
            cacheMode = WebSettings.LOAD_NO_CACHE
        }

        val title = URLEncoder.encode(intent.getStringExtra(EXTRA_TITLE) ?: "DOS Game", "UTF-8")
        webView.loadUrl("https://appassets.androidplatform.net/assets/dos/player.html?title=$title")

        val padBar = findViewById<View>(R.id.padBar)
        findViewById<View>(R.id.btnTogglePad).setOnClickListener {
            padBar.visibility = if (padBar.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }
        findViewById<View>(R.id.btnExitDos).setOnClickListener { finish() }

        bindKey(R.id.keyLeft, KeyEvent.KEYCODE_DPAD_LEFT)
        bindKey(R.id.keyRight, KeyEvent.KEYCODE_DPAD_RIGHT)
        bindKey(R.id.keyUp, KeyEvent.KEYCODE_DPAD_UP)
        bindKey(R.id.keyDown, KeyEvent.KEYCODE_DPAD_DOWN)
        bindKey(R.id.keyEsc, KeyEvent.KEYCODE_ESCAPE)
        bindKey(R.id.keyCtrl, KeyEvent.KEYCODE_CTRL_LEFT)
        bindKey(R.id.keySpace, KeyEvent.KEYCODE_SPACE)
        bindKey(R.id.keyEnter, KeyEvent.KEYCODE_ENTER)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun bindKey(viewId: Int, keyCode: Int) {
        findViewById<View>(viewId).setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    webView.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    webView.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
                    true
                }
                else -> false
            }
        }
    }

    private fun enterImmersive() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    override fun onDestroy() {
        webView.destroy()
        super.onDestroy()
    }
}
