package com.example.data.router

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient

/**
 * Safe lifecycle helpers for unattached headless WebViews used for router auth and WiFi forms.
 * Prevents Chromium renderer crashes (aw_browser_terminator code -1) from terminating the app
 * or firing during synchronous teardown inside WebViewClient/JS callbacks.
 */
object HeadlessWebViewHelper {

    private val destroyHandler = Handler(Looper.getMainLooper())

    @SuppressLint("SetJavaScriptEnabled")
    fun create(context: Context): WebView {
        val appContext = context.applicationContext
        val webView = WebView(appContext)
        webView.setLayerType(View.LAYER_TYPE_SOFTWARE, null)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            webView.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
        }

        with(webView.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowContentAccess = false
            allowFileAccess = false
            loadsImagesAutomatically = false
            blockNetworkImage = true
            mediaPlaybackRequiresUserGesture = true
            cacheMode = WebSettings.LOAD_NO_CACHE
            setSupportMultipleWindows(false)
            setSupportZoom(false)
        }

        return webView
    }

    /**
     * Detaches clients, cancels active loads, and defers WebView.destroy() off the active
     * Chromium callback frame while keeping a crash-absorbing WebViewClient attached.
     */
    fun safeDestroy(webView: WebView, rendererGone: Boolean = false) {
        try {
            webView.webChromeClient = null
            webView.webViewClient = object : WebViewClient() {
                override fun onRenderProcessGone(
                    view: WebView?,
                    detail: RenderProcessGoneDetail?
                ): Boolean = true
            }
            if (!rendererGone) {
                webView.stopLoading()
                webView.onPause()
            }
            (webView.parent as? ViewGroup)?.removeView(webView)
        } catch (_: Exception) {
        }

        destroyHandler.postDelayed({
            try {
                webView.removeAllViews()
                webView.destroy()
            } catch (_: Exception) {
            }
        }, 150L)
    }

    fun isCrash(detail: RenderProcessGoneDetail?): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            detail?.didCrash() == true
        } else {
            true
        }
    }
}
