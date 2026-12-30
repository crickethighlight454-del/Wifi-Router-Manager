package com.example.data.router.adapter

import com.example.data.model.RouterResult
import com.example.data.router.Gs3101Protocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

/**
 * Performs a lightweight, unauthenticated GET against a local router address to collect
 * ONLY safe public fingerprint data (title, headers, cookie names, form/input names).
 * Never sends credentials, WiFi keys, or private data.
 */
class RouterFingerprintScanner {

    private val client = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(4, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .build()

    suspend fun scan(
        rawBaseUrl: String,
        userBrandModel: String = "",
        userIsp: String = "",
        userNotes: String = ""
    ): RouterResult<RouterFingerprintReport> = withContext(Dispatchers.IO) {
        val baseUrl = Gs3101Protocol.normalizeBaseUrl(rawBaseUrl)
        try {
            val req = Request.Builder()
                .url(baseUrl)
                .header("User-Agent", "Mozilla/5.0 (Android; RouterPulse)")
                .get()
                .build()

            client.newCall(req).execute().use { resp ->
                val status = resp.code
                val redirectLocation = resp.header("Location").orEmpty()
                val redirectPath = redirectLocation.substringBefore('?').take(100)
                val serverHeader = resp.header("Server").orEmpty().take(80)
                val cookieNames = mutableListOf<String>()
                cookieNames.addAll(RouterAdapterRegistry.extractCookieNamesOnly(resp.headers("Set-Cookie")))

                var body = resp.body?.string().orEmpty().take(24_000)
                var finalRedirectPath = redirectPath

                // If root redirects to a local login path (e.g. /cgi-bin/index2.asp), probe that page too (still unauthenticated GET).
                if (status in 300..399 && redirectLocation.isNotBlank()) {
                    val followUrl = when {
                        redirectLocation.startsWith("http://") || redirectLocation.startsWith("https://") -> {
                            val sameHost = redirectLocation.startsWith(baseUrl, ignoreCase = true)
                            if (sameHost) redirectLocation else null
                        }
                        redirectLocation.startsWith("/") -> "$baseUrl$redirectLocation"
                        else -> "$baseUrl/$redirectLocation"
                    }
                    if (followUrl != null) {
                        runCatching {
                            val followReq = Request.Builder()
                                .url(followUrl)
                                .header("User-Agent", "Mozilla/5.0 (Android; RouterPulse)")
                                .get()
                                .build()
                            client.newCall(followReq).execute().use { fResp ->
                                cookieNames.addAll(
                                    RouterAdapterRegistry.extractCookieNamesOnly(fResp.headers("Set-Cookie"))
                                )
                                val followBody = fResp.body?.string().orEmpty().take(24_000)
                                if (followBody.isNotBlank()) body = followBody
                                finalRedirectPath = followUrl.removePrefix(baseUrl).substringBefore('?').take(100)
                            }
                        }
                    }
                }

                val meta = RouterAdapterRegistry.extractSafeHtmlMetadata(body)
                val distinctCookies = cookieNames.distinct().take(12)
                val matched = RouterAdapterRegistry.matchAdapterFromFingerprint(
                    title = meta.title,
                    bodySnippet = body.take(4000),
                    serverHeader = serverHeader,
                    redirectPath = finalRedirectPath,
                    cookieNames = distinctCookies,
                    inputNames = meta.inputNames
                )

                val isoNow = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("UTC")
                }.format(Date())

                RouterResult.Success(
                    RouterFingerprintReport(
                        routerUrl = baseUrl,
                        httpStatus = status,
                        redirectPath = finalRedirectPath,
                        pageTitle = meta.title,
                        serverHeader = serverHeader,
                        cookieNames = distinctCookies,
                        formActions = meta.formActions,
                        inputNames = meta.inputNames,
                        detectedAdapter = matched,
                        userBrandModel = userBrandModel.trim(),
                        userIsp = userIsp.trim(),
                        userNotes = userNotes.trim(),
                        timestampIso = isoNow
                    )
                )
            }
        } catch (e: Exception) {
            RouterResult.Error(
                "Could not scan $baseUrl. Make sure you are connected to the router's WiFi. (${e.localizedMessage ?: "connection error"})"
            )
        }
    }
}
