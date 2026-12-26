package com.designer1974.albadicaccia

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.View
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import java.io.ByteArrayInputStream
import java.io.IOException

/** Indirizzo riservato alle app: i file arrivano da assets/, mai da internet. */
private const val HOST = "appassets.androidplatform.net"
private const val HOME = "https://$HOST/gioco/index.html"

class MainActivity : Activity() {
    private lateinit var web: WebView
    private lateinit var updater: Updater

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= 28) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        web = WebView(this).apply {
            setBackgroundColor(Color.rgb(26, 38, 33))
            overScrollMode = View.OVER_SCROLL_NEVER
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true // progressi e coppe
            settings.mediaPlaybackRequiresUserGesture = false
            settings.allowFileAccess = false
            settings.textZoom = 100
            webViewClient = Client()
            addJavascriptInterface(Bridge(), "App")
        }
        setContentView(web)
        web.loadUrl(HOME)
        updater = Updater(this)
    }

    private inner class Client : WebViewClient() {
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
            val url = request.url
            val path = (url.path ?: "").removePrefix("/")
            if (url.host == HOST && path.startsWith("gioco/")) {
                try {
                    return WebResourceResponse(mime(path), null, 200, "OK",
                        mapOf("Cache-Control" to "no-cache"), assets.open(path))
                } catch (_: IOException) {
                }
            }
            return WebResourceResponse("text/plain", "utf-8", 404, "Not Found",
                emptyMap(), ByteArrayInputStream(ByteArray(0)))
        }

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) =
            request.url.host != HOST

        /** Se la grafica 3D esaurisce la memoria, si riparte dal menu invece di chiudere l'app. */
        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            view.destroy()
            recreate()
            return true
        }
    }

    private fun mime(path: String) = when (path.substringAfterLast('.')) {
        "html" -> "text/html"
        "js" -> "text/javascript"
        "json" -> "application/json"
        "jpg" -> "image/jpeg"
        "png" -> "image/png"
        "mp3" -> "audio/mpeg"
        "woff2" -> "font/woff2"
        else -> "application/octet-stream"
    }

    /** Funzioni del telefono che il gioco può chiamare. */
    private inner class Bridge {
        @Suppress("DEPRECATION")
        private val vibrator = getSystemService(VIBRATOR_SERVICE) as Vibrator

        @JavascriptInterface
        fun vibra(pattern: String) {
            val times = pattern.split(',').mapNotNull { it.toDoubleOrNull()?.toLong() }
                .take(20).map { it.coerceIn(0, 1000) }
            if (times.none { it > 0 } || !vibrator.hasVibrator()) return
            // sul web si parte vibrando, su Android dalla pausa: si aggiunge uno zero
            val wave = (listOf(0L) + times).toLongArray()
            if (Build.VERSION.SDK_INT >= 26) {
                vibrator.vibrate(VibrationEffect.createWaveform(wave, -1))
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(wave, -1)
            }
        }

        @JavascriptInterface
        fun versione(): Int = updater.current

        @JavascriptInterface
        fun lingua(code: String) {
            updater.lang = code
        }

        @JavascriptInterface
        fun aggiorna() = runOnUiThread { updater.check(manual = true) }
    }

    @Deprecated("Serve per i telefoni fino ad Android 12")
    override fun onBackPressed() {
        web.evaluateJavascript("window.indietro ? indietro() : 'esci'") {
            if (it == "\"esci\"") finish()
        }
    }

    override fun onPause() {
        web.onPause()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        web.onResume()
        updater.onResume()
    }

    override fun onDestroy() {
        updater.close()
        web.destroy()
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) return
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
    }
}
