package com.example.data.router

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import com.example.data.model.RouterResult
import com.example.data.model.WifiConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import kotlin.coroutines.resume

/**
 * Android WebView automation equivalent of headless Edge + Selenium:
 * 1. Load /cgi-bin/index2.asp and submit via router's own doLogin() JS.
 * 2. Navigate to /cgi-bin/net-wlan.asp via location.href.
 * 3. Fill wlSsid and wlWpaPsk and call SubmitForm().
 * 4. Reload /cgi-bin/net-wlan.asp and read back wlSsid / wlWpaPsk to verify.
 * 5. Visit /cgi-bin/logout.cgi to release the router session.
 */
class WifiWebViewAutomator(private val context: Context) {

    @SuppressLint("SetJavaScriptEnabled")
    suspend fun updateWifiViaWebView(
        baseUrl: String,
        username: String,
        password: String,
        newSsid: String,
        newPassword: String,
        onProgress: (String) -> Unit
    ): RouterResult<WifiConfig> {
        val cleanBase = Gs3101Protocol.normalizeBaseUrl(baseUrl)

        return withTimeoutOrNull(45_000L) {
            withContext(Dispatchers.Main) {
                suspendCancellableCoroutine { cont ->
                    var finished = false
                    var step = Step.INIT
                    val mainHandler = Handler(Looper.getMainLooper())
                    var webViewRef: WebView? = null

                    val cookieManager = CookieManager.getInstance()
                    cookieManager.setAcceptCookie(true)

                    val webView = try {
                        HeadlessWebViewHelper.create(context)
                    } catch (e: Exception) {
                        if (cont.isActive) {
                            cont.resume(
                                RouterResult.Error(
                                    "Could not initialize router WebView: ${e.message ?: "unknown error"}"
                                )
                            )
                        }
                        return@suspendCancellableCoroutine
                    }
                    webViewRef = webView

                    fun cleanupAndResume(result: RouterResult<WifiConfig>, rendererGone: Boolean = false) {
                        if (finished) return
                        finished = true
                        mainHandler.removeCallbacksAndMessages(null)
                        webViewRef?.let { HeadlessWebViewHelper.safeDestroy(it, rendererGone = rendererGone) }
                        webViewRef = null
                        if (cont.isActive) cont.resume(result)
                    }

                    cont.invokeOnCancellation {
                        mainHandler.post {
                            if (finished) return@post
                            finished = true
                            mainHandler.removeCallbacksAndMessages(null)
                            webViewRef?.let { HeadlessWebViewHelper.safeDestroy(it, rendererGone = false) }
                            webViewRef = null
                        }
                    }

                    webView.webViewClient = object : WebViewClient() {
                        override fun onRenderProcessGone(
                            view: WebView?,
                            detail: RenderProcessGoneDetail?
                        ): Boolean {
                            cleanupAndResume(
                                RouterResult.Error(
                                    "Router WebView renderer stopped unexpectedly. Please try again or turn off Router WebView Mode."
                                ),
                                rendererGone = true
                            )
                            return true
                        }

                        override fun onReceivedError(
                            view: WebView?,
                            request: WebResourceRequest?,
                            error: WebResourceError?
                        ) {
                            if (request?.isForMainFrame == true && step != Step.LOGOUT) {
                                cleanupAndResume(
                                    RouterResult.Error(
                                        "WebView failed to load ${request.url}: ${error?.description ?: "network error"}"
                                    )
                                )
                            }
                        }

                        override fun onPageFinished(view: WebView?, url: String?) {
                            if (view == null || finished) return
                            val safeUrl = url.orEmpty()

                            when (step) {
                                Step.LOGIN_PAGE -> {
                                    if (!safeUrl.contains("index2.asp")) return
                                    onProgress("Logging into router WebView with doLogin()...")
                                    step = Step.WAITING_LOGIN
                                    val userJson = JSONObject.quote(username)
                                    val passJson = JSONObject.quote(password)
                                    val js = """
                                        (function() {
                                          var u = document.getElementById('Username') || document.querySelector('input[name="Username"]');
                                          var p = document.getElementById('Password') || document.querySelector('input[name="Password"]');
                                          if (u) u.value = $userJson;
                                          if (p) p.value = $passJson;
                                          if (typeof doLogin === 'function') {
                                            doLogin();
                                            return 'doLogin_called';
                                          }
                                          return 'no_doLogin';
                                        })();
                                    """.trimIndent()
                                    view.evaluateJavascript(js) { res ->
                                        if (res?.contains("no_doLogin") == true) {
                                            cleanupAndResume(
                                                RouterResult.Error("Router login page did not expose doLogin().")
                                            )
                                            return@evaluateJavascript
                                        }
                                        mainHandler.postDelayed({
                                            if (finished) return@postDelayed
                                            onProgress("Opening net-wlan.asp...")
                                            step = Step.WLAN_FILL
                                            view.evaluateJavascript(
                                                "location.href = ${JSONObject.quote("$cleanBase/cgi-bin/net-wlan.asp")};",
                                                null
                                            )
                                        }, 2500L)
                                    }
                                }

                                Step.WLAN_FILL -> {
                                    if (!safeUrl.contains("net-wlan.asp")) return
                                    onProgress("Applying wlSsid & wlWpaPsk and calling SubmitForm()...")
                                    step = Step.VERIFY_RELOAD
                                    val ssidJson = JSONObject.quote(newSsid)
                                    val pskJson = JSONObject.quote(newPassword)
                                    val js = """
                                        (function() {
                                          var s = document.getElementById('wlSsid') || document.querySelector('input[name="wlSsid"]');
                                          var k = document.getElementById('wlWpaPsk') || document.querySelector('input[name="wlWpaPsk"]');
                                          if (!s || !k) return 'missing_fields';
                                          s.value = $ssidJson;
                                          k.value = $pskJson;
                                          if (typeof SubmitForm === 'function') {
                                            SubmitForm();
                                            return 'submitted';
                                          }
                                          if (s.form) { s.form.submit(); return 'form_submitted'; }
                                          return 'no_submit';
                                        })();
                                    """.trimIndent()
                                    view.evaluateJavascript(js) { res ->
                                        when {
                                            res?.contains("missing_fields") == true -> cleanupAndResume(
                                                RouterResult.Error("Could not find wlSsid / wlWpaPsk fields on net-wlan.asp. Login may have failed.")
                                            )
                                            res?.contains("no_submit") == true -> cleanupAndResume(
                                                RouterResult.Error("Could not find SubmitForm() on net-wlan.asp.")
                                            )
                                            else -> {
                                                mainHandler.postDelayed({
                                                    if (finished) return@postDelayed
                                                    onProgress("Reloading net-wlan.asp to verify...")
                                                    view.loadUrl("$cleanBase/cgi-bin/net-wlan.asp")
                                                }, 3500L)
                                            }
                                        }
                                    }
                                }

                                Step.VERIFY_RELOAD -> {
                                    if (!safeUrl.contains("net-wlan.asp")) return
                                    step = Step.LOGOUT
                                    val js = """
                                        (function() {
                                          var s = document.getElementById('wlSsid') || document.querySelector('input[name="wlSsid"]');
                                          var k = document.getElementById('wlWpaPsk') || document.querySelector('input[name="wlWpaPsk"]');
                                          return JSON.stringify({
                                            ssid: s ? s.value : '',
                                            psk: k ? k.value : ''
                                          });
                                        })();
                                    """.trimIndent()
                                    view.evaluateJavascript(js) { raw ->
                                        val decoded = try {
                                            val unwrapped = JSONObject("{\"v\":$raw}").getString("v")
                                            JSONObject(unwrapped)
                                        } catch (_: Exception) {
                                            null
                                        }
                                        val readSsid = decoded?.optString("ssid", "").orEmpty()
                                        val readPsk = decoded?.optString("psk", "").orEmpty()

                                        onProgress("Logging out WebView session...")
                                        view.loadUrl("$cleanBase/cgi-bin/logout.cgi")

                                        mainHandler.postDelayed({
                                            if (readSsid == newSsid && readPsk == newPassword) {
                                                cleanupAndResume(
                                                    RouterResult.Success(
                                                        WifiConfig(
                                                            ssid = readSsid,
                                                            password = readPsk,
                                                            loadedAt = System.currentTimeMillis()
                                                        ),
                                                        "Verified via WebView: 2.4G WiFi updated to \"$readSsid\"."
                                                    )
                                                )
                                            } else {
                                                cleanupAndResume(
                                                    RouterResult.Error(
                                                        "WebView submit ran, but verification read SSID='$readSsid'. Confirm directly in router UI."
                                                    )
                                                )
                                            }
                                        }, 800L)
                                    }
                                }

                                Step.INIT, Step.WAITING_LOGIN, Step.LOGOUT -> Unit
                            }
                        }
                    }

                    onProgress("Opening router login page in headless WebView...")
                    step = Step.LOGIN_PAGE
                    cookieManager.removeAllCookies {
                        cookieManager.flush()
                        if (!finished) {
                            webView.loadUrl("$cleanBase/cgi-bin/index2.asp")
                        }
                    }
                }
            }
        } ?: RouterResult.Error("WebView WiFi update timed out after 45 seconds.")
    }

    private enum class Step {
        INIT,
        LOGIN_PAGE,
        WAITING_LOGIN,
        WLAN_FILL,
        VERIFY_RELOAD,
        LOGOUT
    }
}
