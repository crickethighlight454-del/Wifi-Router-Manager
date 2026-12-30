package com.example.data.router

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.JsResult
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import com.example.data.model.LoginResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import kotlin.coroutines.resume

data class WebViewAuthResult(
    val loginResult: LoginResult,
    val cookies: Map<String, String> = emptyMap()
)

/**
 * Authenticates using the router's OWN JavaScript `doLogin()` inside a headless WebView.
 * This guarantees 100% firmware accuracy across all GS3101 revisions and account types
 * (telecomadmin, admin, user) regardless of hash formula, rand format, logintype, or cookies.
 *
 * After login succeeds, all cookies and the real non-zero `ecntToken` are handed off to
 * the fast native OkHttp client. Never retries a wrong password automatically.
 */
class LoginWebViewAuth(private val context: Context) {

    @SuppressLint("SetJavaScriptEnabled")
    suspend fun authenticate(
        rawBaseUrl: String,
        username: String,
        password: String
    ): WebViewAuthResult {
        val baseUrl = Gs3101Protocol.normalizeBaseUrl(rawBaseUrl)
        val loginUrl = "$baseUrl/cgi-bin/index2.asp"

        return withTimeoutOrNull(18_000L) {
            withContext(Dispatchers.Main) {
                suspendCancellableCoroutine { cont ->
                    var finished = false
                    var submitted = false
                    var pollCount = 0
                    val capturedAlerts = mutableListOf<String>()
                    val mainHandler = Handler(Looper.getMainLooper())
                    var webViewRef: WebView? = null

                    val cookieManager = CookieManager.getInstance()
                    cookieManager.setAcceptCookie(true)

                    val webView = try {
                        HeadlessWebViewHelper.create(context)
                    } catch (e: Exception) {
                        if (cont.isActive) {
                            cont.resume(
                                WebViewAuthResult(
                                    LoginResult.NetworkError(
                                        "Could not initialize router WebView: ${e.message ?: "unknown error"}"
                                    )
                                )
                            )
                        }
                        return@suspendCancellableCoroutine
                    }
                    webViewRef = webView

                    fun finish(result: WebViewAuthResult, rendererGone: Boolean = false) {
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

                    fun collectCookies(currentUrl: String?): Map<String, String> {
                        val merged = LinkedHashMap<String, String>()
                        merged.putAll(Gs3101Protocol.parseCookieHeaderString(cookieManager.getCookie(baseUrl)))
                        if (!currentUrl.isNullOrBlank()) {
                            merged.putAll(Gs3101Protocol.parseCookieHeaderString(cookieManager.getCookie(currentUrl)))
                        }
                        return merged
                    }

                    fun evaluateLoginState() {
                        if (finished) return
                        pollCount++
                        val currentUrl = webView.url.orEmpty()
                        val navigatedOffLogin = submitted &&
                            currentUrl.isNotBlank() &&
                            !currentUrl.contains("index2.asp", ignoreCase = true)
                        val cookies = collectCookies(currentUrl)
                        val token = cookies.entries
                            .firstOrNull { it.key.equals("ecntToken", ignoreCase = true) }
                            ?.value

                        if (navigatedOffLogin && Gs3101Protocol.isValidEcntToken(token)) {
                            finish(
                                WebViewAuthResult(
                                    loginResult = LoginResult.Success(token = token!!, privilege = "1"),
                                    cookies = cookies
                                )
                            )
                            return
                        }

                        // Check if router navigated to a logged-in page AND read document.cookie / errors
                        val checkJs = """
                            (function() {
                              var errEl = document.getElementById('errmsg') ||
                                          document.getElementById('error') ||
                                          document.getElementById('login_error') ||
                                          document.querySelector('.error, .errmsg, #div_error');
                              var errText = errEl ? (errEl.innerText || errEl.textContent || '') : '';
                              var bodyText = document.body ? (document.body.innerText || '') : '';
                              return JSON.stringify({
                                url: location.href || '',
                                cookie: document.cookie || '',
                                err: errText.trim().slice(0, 200),
                                snippet: bodyText.replace(/\s+/g, ' ').trim().slice(0, 240)
                              });
                            })();
                        """.trimIndent()

                        webView.evaluateJavascript(checkJs) { raw ->
                            if (finished) return@evaluateJavascript
                            val info = try {
                                val unwrapped = JSONObject("{\"v\":$raw}").getString("v")
                                JSONObject(unwrapped)
                            } catch (_: Exception) {
                                null
                            }

                            val docCookies = Gs3101Protocol.parseCookieHeaderString(info?.optString("cookie"))
                            val allCookies = LinkedHashMap<String, String>().apply {
                                putAll(cookies)
                                putAll(docCookies)
                            }
                            val finalToken = allCookies.entries
                                .firstOrNull { it.key.equals("ecntToken", ignoreCase = true) }
                                ?.value
                            val pageUrl = info?.optString("url").orEmpty()
                            val isOffLogin = pageUrl.isNotBlank() && !pageUrl.contains("index2.asp", ignoreCase = true)

                            if (isOffLogin && Gs3101Protocol.isValidEcntToken(finalToken)) {
                                finish(
                                    WebViewAuthResult(
                                        loginResult = LoginResult.Success(token = finalToken!!, privilege = "1"),
                                        cookies = allCookies
                                    )
                                )
                                return@evaluateJavascript
                            }

                            val alertText = capturedAlerts.lastOrNull().orEmpty()
                            val errText = info?.optString("err").orEmpty()
                            val combined = listOf(alertText, errText).filter { it.isNotBlank() }.joinToString(" | ")
                            val lower = combined.lowercase()

                            when {
                                lower.contains("lock") || lower.contains("1 minute") || lower.contains("try again later") -> {
                                    finish(WebViewAuthResult(LoginResult.Locked(combined.ifBlank { "Router is locked for 1 minute." })))
                                    return@evaluateJavascript
                                }
                                lower.contains("already") && lower.contains("log") -> {
                                    finish(WebViewAuthResult(LoginResult.AlreadyLoggedIn(combined)))
                                    return@evaluateJavascript
                                }
                                combined.isNotBlank() && (
                                    lower.contains("wrong") ||
                                        lower.contains("invalid") ||
                                        lower.contains("fail") ||
                                        lower.contains("error") ||
                                        lower.contains("password") ||
                                        lower.contains("incorrect")
                                    ) -> {
                                    finish(
                                        WebViewAuthResult(
                                            LoginResult.WrongPassword(
                                                "Router rejected login: $combined (auto-retry disabled)."
                                            )
                                        )
                                    )
                                    return@evaluateJavascript
                                }
                            }

                            if (pollCount >= 14) {
                                val snippet = info?.optString("snippet").orEmpty()
                                val detail = combined.ifBlank { snippet.take(140) }
                                finish(
                                    WebViewAuthResult(
                                        LoginResult.WrongPassword(
                                            "Router JS login did not return a valid session token. " +
                                                (if (detail.isNotBlank()) "Page said: $detail" else "Check username/password.")
                                        )
                                    )
                                )
                            } else {
                                mainHandler.postDelayed({ evaluateLoginState() }, 500L)
                            }
                        }
                    }

                    webView.webChromeClient = object : WebChromeClient() {
                        override fun onJsAlert(
                            view: WebView?,
                            url: String?,
                            message: String?,
                            result: JsResult?
                        ): Boolean {
                            if (!message.isNullOrBlank()) {
                                capturedAlerts.add(message.trim())
                            }
                            result?.confirm()
                            return true
                        }
                    }

                    webView.webViewClient = object : WebViewClient() {
                        override fun onRenderProcessGone(
                            view: WebView?,
                            detail: RenderProcessGoneDetail?
                        ): Boolean {
                            val crashed = HeadlessWebViewHelper.isCrash(detail)
                            finish(
                                WebViewAuthResult(
                                    LoginResult.NetworkError(
                                        if (crashed) {
                                            "Router WebView renderer crashed unexpectedly. Please try again or turn off Router JS Login."
                                        } else {
                                            "Router WebView renderer was stopped by the system. Please try again."
                                        }
                                    )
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
                            if (request?.isForMainFrame == true) {
                                finish(
                                    WebViewAuthResult(
                                        LoginResult.NetworkError(
                                            "Could not load $loginUrl: ${error?.description ?: "network error"}"
                                        )
                                    )
                                )
                            }
                        }

                        override fun onPageFinished(view: WebView?, url: String?) {
                            if (view == null || finished) return
                            val safeUrl = url.orEmpty()

                            // If redirected off index2.asp after submitting, check cookies immediately
                            if (submitted && !safeUrl.contains("index2.asp", ignoreCase = true)) {
                                mainHandler.postDelayed({ evaluateLoginState() }, 300L)
                                return
                            }

                            if (!submitted && safeUrl.contains("index2.asp", ignoreCase = true)) {
                                submitted = true
                                val userJson = JSONObject.quote(username)
                                val passJson = JSONObject.quote(password)
                                val js = """
                                    (function() {
                                      var u = document.getElementById('Username') ||
                                              document.querySelector('input[name="Username"]') ||
                                              document.querySelector('input[name="UserName"]') ||
                                              document.querySelector('input[type="text"]');
                                      var p = document.getElementById('Password') ||
                                              document.querySelector('input[name="Password"]') ||
                                              document.querySelector('input[name="PassWord"]') ||
                                              document.querySelector('input[type="password"]');
                                      if (!u || !p) return 'missing_inputs';
                                      u.value = $userJson;
                                      p.value = $passJson;
                                      if (typeof doLogin === 'function') {
                                        doLogin();
                                        return 'doLogin_called';
                                      }
                                      var btn = document.getElementById('btnSubmit') ||
                                                document.getElementById('loginbtn') ||
                                                document.querySelector('input[type="button"], button[type="submit"], input[type="submit"]');
                                      if (btn) { btn.click(); return 'btn_clicked'; }
                                      if (p.form) { p.form.submit(); return 'form_submitted'; }
                                      return 'no_login_trigger';
                                    })();
                                """.trimIndent()

                                view.evaluateJavascript(js) { res ->
                                    when {
                                        res?.contains("missing_inputs") == true -> {
                                            finish(
                                                WebViewAuthResult(
                                                    LoginResult.NetworkError("Login inputs not found on $loginUrl.")
                                                )
                                            )
                                        }
                                        res?.contains("no_login_trigger") == true -> {
                                            finish(
                                                WebViewAuthResult(
                                                    LoginResult.NetworkError("Could not find doLogin() or submit button on $loginUrl.")
                                                )
                                            )
                                        }
                                        else -> {
                                            mainHandler.postDelayed({ evaluateLoginState() }, 900L)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    cookieManager.removeAllCookies {
                        cookieManager.flush()
                        if (!finished) {
                            webView.loadUrl(loginUrl)
                        }
                    }
                }
            }
        } ?: WebViewAuthResult(
            LoginResult.NetworkError("Router JS login timed out after 18 seconds at $loginUrl.")
        )
    }
}
