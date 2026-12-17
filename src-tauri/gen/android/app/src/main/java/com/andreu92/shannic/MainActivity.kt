package com.andreu92.shannic

import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.WebView

import androidx.activity.enableEdgeToEdge
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

class MainActivity : TauriActivity() {
    inner class SplashBridge {
        @JavascriptInterface
        fun hide() {
            keepSplash = false
        }
    }

    inner class ScreenBridge {
        @JavascriptInterface
        fun setKeepScreenOn(on: Boolean) {
            runOnUiThread {
                if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
    }

    inner class AppStateBridge {
        @JavascriptInterface
        fun isActive(): Boolean = appActive
    }

    @Volatile
    private var keepSplash = true
    @Volatile
    private var appActive = false
    private val handler = Handler(Looper.getMainLooper())
    private var webView: WebView? = null
    private val cm by lazy { getSystemService(ConnectivityManager::class.java) }

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = setOnline(true)
        override fun onLost(network: Network) = setOnline(false)
    }

    private fun setOnline(value: Boolean) {
        webView?.post { webView?.setNetworkAvailable(value) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val splash = installSplashScreen()
        splash.setKeepOnScreenCondition { keepSplash }

        handler.postDelayed({ keepSplash = false }, 5000)

        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        cm.registerDefaultNetworkCallback(callback)
    }

    private fun setAppActive(value: Boolean) {
        if (appActive == value) return
        appActive = value
        webView?.post {
            webView?.evaluateJavascript(
                "window.dispatchEvent(" +
                    "new CustomEvent('appStateChange', { detail: { isActive: $value } }))",
                null
            )
        }
    }

    override fun onResume() {
        super.onResume()
        setAppActive(true)
    }

    override fun onPause() {
        setAppActive(false)
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)

        if (hasFocus) {
            val controller = WindowCompat.getInsetsController(window, window.decorView)
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    override fun onWebViewCreate(webView: WebView) {
        this.webView = webView
        val connected = cm.getNetworkCapabilities(cm.activeNetwork) != null
        webView.setNetworkAvailable(connected)
        webView.addJavascriptInterface(SplashBridge(), "SplashBridge")
        webView.addJavascriptInterface(ScreenBridge(), "ScreenBridge")
        webView.addJavascriptInterface(AppStateBridge(), "AppStateBridge")
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }

    override fun onDestroy() {
        runCatching { cm.unregisterNetworkCallback(callback) }
        webView = null
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
}
