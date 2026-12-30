package com.example.data.router

import com.example.data.model.AdminAccountForm
import com.example.data.model.FilterMode
import com.example.data.model.LoginResult
import com.example.data.model.MacFilterRule
import com.example.data.model.MacFilterState
import com.example.data.model.RouterDevice
import com.example.data.model.RouterResult
import com.example.data.model.UrlFilterState
import com.example.data.model.WifiConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class RouterDetectResult(
    val url: String,
    val isConfirmedGs3101: Boolean,
    val message: String
)

data class RouterDashboardSnapshot(
    val devices: RouterResult<List<RouterDevice>>,
    val filterState: RouterResult<MacFilterState>,
    val rules: RouterResult<List<MacFilterRule>>
)

/**
 * High-speed OkHttp client for the GS3101 XPON router (HW V2.0, SW V2.5.3).
 *
 * Performance & correctness guarantees:
 * - Shared ConnectionPool (keep-alive) for fast sequential & parallel requests.
 * - Parallel auto-detection probes candidate LAN IPs simultaneously (~1.5s max).
 * - Never auto-retries a wrong password.
 * - Sends exact form-ordered CRC32 EBOOVALUE cookie and Referer on every settings POST.
 * - Verifies every MAC rule add/delete/mode change by re-reading the router state.
 * - Does NOT implement any restart/reboot endpoint.
 */
class Gs3101Client {

    private val connectionPool = ConnectionPool(6, 30, TimeUnit.SECONDS)

    private val client = OkHttpClient.Builder()
        .connectionPool(connectionPool)
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(7, TimeUnit.SECONDS)
        .writeTimeout(7, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .followRedirects(false)
        .build()

    private val probeClient = client.newBuilder()
        .connectTimeout(1200, TimeUnit.MILLISECONDS)
        .readTimeout(1500, TimeUnit.MILLISECONDS)
        .retryOnConnectionFailure(false)
        .build()

    @Volatile
    private var baseUrl: String = "http://192.168.100.1"

    @Volatile
    private var ecntToken: String? = null

    @Volatile
    var lastDevicesDebug: String = ""
        private set

    // GS3101's embedded HTTP/CGI server drops or rotates sessions on concurrent requests.
    private val requestMutex = Mutex()
    private val sessionCookies = ConcurrentHashMap<String, String>()

    val currentBaseUrl: String
        get() = baseUrl

    val isAuthenticated: Boolean
        get() = Gs3101Protocol.isValidEcntToken(ecntToken)

    fun getSessionToken(): String? = ecntToken

    /**
     * Hands off an authenticated router session (cookies + non-zero ecntToken) captured
     * by the router's own doLogin() JS inside WebView so all subsequent API calls run
     * through fast native OkHttp.
     */
    fun setAuthenticatedSession(rawBaseUrl: String, token: String, cookies: Map<String, String>) {
        baseUrl = Gs3101Protocol.normalizeBaseUrl(rawBaseUrl)
        sessionCookies.clear()
        cookies.forEach { (k, v) ->
            if (k.isNotBlank() && v.isNotBlank()) {
                sessionCookies[k] = v
            }
        }
        ecntToken = token
        sessionCookies["ecntToken"] = token
    }

    private fun saveCookiesFromHeaders(headers: List<String>) {
        for (raw in headers) {
            val pair = Gs3101Protocol.parseSetCookiePair(raw) ?: continue
            val (name, value) = pair
            if (value.isEmpty() || value.equals("deleted", ignoreCase = true)) {
                sessionCookies.remove(name)
            } else {
                sessionCookies[name] = value
                if (name.equals("ecntToken", ignoreCase = true) && Gs3101Protocol.isValidEcntToken(value)) {
                    ecntToken = value
                }
            }
        }
    }

    /**
     * Probes candidate URLs in parallel to automatically locate the GS3101 router
     * regardless of whether it uses 192.168.100.1, 192.168.1.1, or another LAN IP.
     */
    suspend fun detectRouter(
        candidateUrls: List<String>,
        gatewayIp: String? = null
    ): RouterDetectResult? = withContext(Dispatchers.IO) {
        if (candidateUrls.isEmpty()) return@withContext null
        val results = coroutineScope {
            candidateUrls.map { candidate ->
                async {
                    probeSingleCandidate(candidate)
                }
            }.awaitAll()
        }
        // Prefer confirmed GS3101 match (gateway first because candidateUrls is prioritized)
        val confirmed = candidateUrls.firstNotNullOfOrNull { url ->
            results.firstOrNull { it != null && it.url == url && it.isConfirmedGs3101 }
        }
        if (confirmed != null) {
            baseUrl = confirmed.url
            return@withContext confirmed
        }
        // Fallback: if the active WiFi gateway responds at all, suggest it
        if (!gatewayIp.isNullOrBlank()) {
            val gwUrl = Gs3101Protocol.normalizeBaseUrl(gatewayIp)
            val gwHit = results.firstOrNull { it != null && it.url == gwUrl }
            if (gwHit != null) return@withContext gwHit
        }
        results.firstOrNull { it != null }
    }

    private fun probeSingleCandidate(candidateUrl: String): RouterDetectResult? {
        val clean = Gs3101Protocol.normalizeBaseUrl(candidateUrl)
        val indexUrl = "$clean/cgi-bin/index2.asp"
        return try {
            val req = Request.Builder().url(indexUrl).get().build()
            probeClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val body = resp.body?.string().orEmpty()
                    if (Gs3101Protocol.isGs3101LoginPage(body)) {
                        RouterDetectResult(
                            url = clean,
                            isConfirmedGs3101 = true,
                            message = "Econet/XPON compatible router detected at $clean"
                        )
                    } else {
                        null
                    }
                } else if (resp.code in listOf(301, 302, 401)) {
                    val loc = resp.header("Location").orEmpty()
                    if (loc.contains("index2.asp", ignoreCase = true) ||
                        loc.contains("cgi-bin", ignoreCase = true)
                    ) {
                        RouterDetectResult(
                            url = clean,
                            isConfirmedGs3101 = true,
                            message = "Econet/XPON compatible router detected at $clean"
                        )
                    } else null
                } else {
                    null
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Fetches devices, MAC filter state, and MAC rule list sequentially over keep-alive
     * connection so the single-threaded GS3101 CGI server never drops the session token.
     */
    suspend fun fetchDashboardSnapshot(): RouterDashboardSnapshot {
        val devices = fetchDevices()
        val filterState = fetchMacFilterState()
        val rules = fetchMacFilterRules()
        return RouterDashboardSnapshot(
            devices = devices,
            filterState = filterState,
            rules = rules
        )
    }

    private fun buildCookieHeader(ebooValue: String? = null): String {
        val merged = LinkedHashMap<String, String>()
        sessionCookies.forEach { (k, v) -> merged[k] = v }
        ecntToken?.takeIf { it.isNotBlank() }?.let { merged["ecntToken"] = it }
        ebooValue?.takeIf { it.isNotBlank() }?.let { merged["EBOOVALUE"] = it }
        return merged.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    private fun friendlyNetworkError(e: Exception, url: String): String = when (e) {
        is SocketTimeoutException -> "Connection timed out while reaching $baseUrl. Check that your phone is connected to the GS3101 WiFi."
        is ConnectException -> "Could not connect to $baseUrl. Make sure the router address is correct and you are on its WiFi network."
        is UnknownHostException -> "Invalid or unreachable router address: $baseUrl."
        is IOException -> "Network error talking to $url: ${e.message ?: "connection interrupted"}"
        else -> e.message ?: "Unexpected error communicating with router."
    }

    suspend fun login(rawBaseUrl: String, username: String, password: String): LoginResult =
        withContext(Dispatchers.IO) {
            baseUrl = Gs3101Protocol.normalizeBaseUrl(rawBaseUrl)
            ecntToken = null
            sessionCookies.clear()

            val indexUrl = "$baseUrl/cgi-bin/index2.asp"
            val loginHtml = try {
                val req = Request.Builder()
                    .url(indexUrl)
                    .header("Cache-Control", "no-cache")
                    .header("Pragma", "no-cache")
                    .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                    .get()
                    .build()
                client.newCall(req).execute().use { resp ->
                    saveCookiesFromHeaders(resp.headers("Set-Cookie"))
                    if (!resp.isSuccessful) {
                        return@withContext LoginResult.NetworkError(
                            "Router login page returned HTTP ${resp.code} at $indexUrl."
                        )
                    }
                    resp.body?.string().orEmpty()
                }
            } catch (e: Exception) {
                return@withContext LoginResult.NetworkError(friendlyNetworkError(e, indexUrl))
            }

            val rand = Gs3101Protocol.parseLoginRand(loginHtml)
                ?: return@withContext LoginResult.NetworkError(
                    "Could not find login challenge (var rand) on $indexUrl. Verify this is a GS3101 router."
                )

            val pageFields = Gs3101Protocol.parseHtmlFormFields(loginHtml)
            val passwordHash = Gs3101Protocol.md5Lowercase(password + rand)
            val fields = Gs3101Protocol.buildLoginFields(
                username = username,
                passwordHash = passwordHash,
                pageFields = pageFields
            )
            val usedLoginType = fields.firstOrNull { it.first == "logintype" }?.second ?: "usr"

            val authUrl = "$baseUrl/cgi-bin/check_auth.json"
            val encodedBody = Gs3101Protocol.encodeFormBody(fields)
            // Send exact Content-Type header without "; charset=utf-8" for older embedded HTTP servers
            val formBody = encodedBody.toRequestBody(null)

            val cookieHeader = buildCookieHeader()
            val rawJson = try {
                val reqBuilder = Request.Builder()
                    .url(authUrl)
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .header("Referer", indexUrl)
                    .header("Origin", baseUrl)
                    .header("X-Requested-With", "XMLHttpRequest")
                    .header("Accept", "application/json, text/javascript, */*; q=0.01")
                    .header("Cache-Control", "no-cache")
                    .header("Pragma", "no-cache")
                if (cookieHeader.isNotBlank()) {
                    reqBuilder.header("Cookie", cookieHeader)
                }
                client.newCall(reqBuilder.post(formBody).build()).execute().use { resp ->
                    saveCookiesFromHeaders(resp.headers("Set-Cookie"))
                    if (!resp.isSuccessful) {
                        return@withContext LoginResult.NetworkError(
                            "Auth endpoint returned HTTP ${resp.code}."
                        )
                    }
                    resp.body?.string().orEmpty()
                }
            } catch (e: Exception) {
                return@withContext LoginResult.NetworkError(friendlyNetworkError(e, authUrl))
            }

            try {
                val cleanedJson = rawJson.trim().removePrefix("\uFEFF")
                val jsonStart = cleanedJson.indexOf('{')
                val jsonEnd = cleanedJson.lastIndexOf('}')
                val jsonSlice = if (jsonStart >= 0 && jsonEnd > jsonStart) {
                    cleanedJson.substring(jsonStart, jsonEnd + 1)
                } else {
                    cleanedJson
                }
                val json = JSONObject(jsonSlice)
                val locked = json.optString("Locked", "0")
                val logged = json.optString("Logged", "0")
                val privilege = json.optString("Privilege", "0")
                val jsonToken = json.optString("ecntToken", "")
                val finalToken = jsonToken.ifBlank { ecntToken.orEmpty() }

                when {
                    locked == "1" -> LoginResult.Locked(
                        "Router is locked for 1 minute after 3 wrong password attempts. Please wait before trying again."
                    )
                    logged == "1" || logged == "2" -> LoginResult.AlreadyLoggedIn(
                        "Another session is already logged in to the router. Close other router tabs or wait for it to time out."
                    )
                    privilege == "1" || privilege == "2" -> {
                        if (!Gs3101Protocol.isValidEcntToken(finalToken)) {
                            LoginResult.NetworkError(
                                "Login succeeded (Privilege=$privilege), but router did not return valid ecntToken. Reply: ${jsonSlice.take(180)}"
                            )
                        } else {
                            ecntToken = finalToken
                            sessionCookies["ecntToken"] = finalToken
                            LoginResult.Success(token = finalToken, privilege = privilege)
                        }
                    }
                    else -> {
                        val cookieNames = sessionCookies.keys.joinToString(",").ifBlank { "none" }
                        val hint = Gs3101Protocol.extractLoginDebugHint(loginHtml)
                        val hintSuffix = if (hint.isNotBlank()) ", $hint" else ""
                        LoginResult.WrongPassword(
                            "Wrong username or password (Privilege=$privilege). Auto-retry is disabled.\n" +
                                "Debug: user=\"$username\", logintype=$usedLoginType, rand=$rand, cookies=$cookieNames$hintSuffix, reply=${jsonSlice.take(160)}"
                        )
                    }
                }
            } catch (e: Exception) {
                LoginResult.NetworkError(
                    "Invalid JSON from check_auth.json: ${e.message} (body=${rawJson.take(120)})"
                )
            }
        }

    suspend fun logout(): RouterResult<Unit> = withContext(Dispatchers.IO) {
        val token = ecntToken
        val cookieHeader = buildCookieHeader()
        ecntToken = null
        sessionCookies.clear()
        if (token.isNullOrBlank()) return@withContext RouterResult.Success(Unit)

        val logoutUrl = "$baseUrl/cgi-bin/logout.cgi"
        try {
            val req = Request.Builder()
                .url(logoutUrl)
                .header("Cookie", cookieHeader.ifBlank { "ecntToken=$token" })
                .header("Referer", "$baseUrl/cgi-bin/sta-user.asp")
                .get()
                .build()
            client.newCall(req).execute().use { /* best-effort logout */ }
            RouterResult.Success(Unit, "Logged out from router.")
        } catch (_: Exception) {
            RouterResult.Success(Unit, "Local session cleared.")
        }
    }

    private suspend fun getPage(path: String): RouterResult<String> = requestMutex.withLock {
        withContext(Dispatchers.IO) {
            if (!Gs3101Protocol.isValidEcntToken(ecntToken)) {
                return@withContext RouterResult.Error("SESSION_EXPIRED: Not logged in to router (invalid ecntToken).")
            }
            val url = "$baseUrl$path"
            try {
                val req = Request.Builder()
                    .url(url)
                    .header("Cookie", buildCookieHeader())
                    .header("Referer", url)
                    .header("Cache-Control", "no-cache")
                    .header("Pragma", "no-cache")
                    .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                    .get()
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (resp.code in listOf(301, 302, 303, 307, 308)) {
                        val loc = resp.header("Location").orEmpty()
                        return@withContext RouterResult.Error(
                            "SESSION_EXPIRED: GET $path redirected (HTTP ${resp.code}) to $loc."
                        )
                    }
                    if (resp.code == 401 || resp.code == 403) {
                        return@withContext RouterResult.Error(
                            "SESSION_EXPIRED: Router rejected GET $path (HTTP ${resp.code})."
                        )
                    }
                    if (!resp.isSuccessful) {
                        return@withContext RouterResult.Error("GET $path returned HTTP ${resp.code}.")
                    }
                    val body = resp.body?.string().orEmpty()
                    if (Gs3101Protocol.isUnauthenticatedPage(body)) {
                        return@withContext RouterResult.Error(
                            "SESSION_EXPIRED: GET $path returned login/redirect page (${body.length} bytes). Router session is NOT active."
                        )
                    }
                    // Only merge rotated session cookies on genuine authenticated responses
                    saveCookiesFromHeaders(resp.headers("Set-Cookie"))
                    RouterResult.Success(body)
                }
            } catch (e: Exception) {
                RouterResult.Error(friendlyNetworkError(e, url))
            }
        }
    }

    private suspend fun postSettings(
        path: String,
        fields: List<Pair<String, String>>,
        refererPath: String = path
    ): RouterResult<String> = requestMutex.withLock {
        withContext(Dispatchers.IO) {
            if (!Gs3101Protocol.isValidEcntToken(ecntToken)) {
                return@withContext RouterResult.Error("SESSION_EXPIRED: Not logged in to router.")
            }
            val url = "$baseUrl$path"
            val referer = "$baseUrl$refererPath"
            val eboo = Gs3101Protocol.computeEbooValue(fields)
            val body = Gs3101Protocol.encodeFormBody(fields)
                .toRequestBody("application/x-www-form-urlencoded".toMediaType())

            try {
                val req = Request.Builder()
                    .url(url)
                    .header("Cookie", buildCookieHeader(ebooValue = eboo))
                    .header("Referer", referer)
                    .post(body)
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (resp.code in listOf(301, 302, 303, 307, 308)) {
                        return@withContext RouterResult.Error(
                            "SESSION_EXPIRED: POST $path redirected (HTTP ${resp.code}) to login."
                        )
                    }
                    if (!resp.isSuccessful) {
                        RouterResult.Error("POST $path returned HTTP ${resp.code}.")
                    } else {
                        saveCookiesFromHeaders(resp.headers("Set-Cookie"))
                        RouterResult.Success(resp.body?.string().orEmpty())
                    }
                }
            } catch (e: Exception) {
                RouterResult.Error(friendlyNetworkError(e, url))
            }
        }
    }

    /**
     * Stage 2 post-login firmware family verification against /cgi-bin/content.asp
     * and (if model isn't in content.asp) /cgi-bin/sta-device.asp.
     */
    suspend fun verifyEconetPortalSignature(): EconetPortalSignature? {
        val contentHtml = when (val res = getPage("/cgi-bin/content.asp")) {
            is RouterResult.Success -> res.data
            is RouterResult.Error -> return null
        }
        val initialSig = Gs3101Protocol.parseEconetPortalSignature(contentHtml)
        if (initialSig.detectedModel.isNotBlank()) return initialSig

        val deviceHtml = when (val res = getPage("/cgi-bin/sta-device.asp")) {
            is RouterResult.Success -> res.data
            is RouterResult.Error -> ""
        }
        return Gs3101Protocol.parseEconetPortalSignature(contentHtml, deviceHtml)
    }

    suspend fun fetchDevices(): RouterResult<List<RouterDevice>> {
        return when (val res = getPage("/cgi-bin/sta-user.asp")) {
            is RouterResult.Success -> {
                val html = res.data
                val parsed = Gs3101Protocol.parseConnectedDevices(html)
                val hasAry = html.contains("aryInfoTemp", ignoreCase = true)
                val hasPortMac = html.contains("PortMac", ignoreCase = true)
                val hasPortIp = html.contains("PortIp", ignoreCase = true)
                val cookieKeys = sessionCookies.keys.joinToString(",").ifBlank { "none" }
                lastDevicesDebug = "sta-user.asp: ${html.length}B · parsed=${parsed.size} · ary=$hasAry · PortMac=$hasPortMac · PortIp=$hasPortIp · cookies=[$cookieKeys]"
                RouterResult.Success(parsed)
            }
            is RouterResult.Error -> {
                lastDevicesDebug = "sta-user.asp ERROR: ${res.message}"
                res
            }
        }
    }

    suspend fun fetchMacFilterState(): RouterResult<MacFilterState> {
        return when (val res = getPage("/cgi-bin/sec-macfilter.asp")) {
            is RouterResult.Success -> RouterResult.Success(Gs3101Protocol.parseMacFilterState(res.data))
            is RouterResult.Error -> res
        }
    }

    suspend fun fetchMacFilterRules(): RouterResult<List<MacFilterRule>> {
        return when (val res = getPage("/cgi-bin/sec_macfilterlist.cgi")) {
            is RouterResult.Success -> RouterResult.Success(Gs3101Protocol.parseMacFilterRules(res.data))
            is RouterResult.Error -> res
        }
    }

    /**
     * Adds a MAC rule using the next free curNum slot and a unique rule name, then
     * immediately re-reads sec_macfilterlist.cgi to verify BOTH that the new MAC was
     * added AND that no previously blocked MAC was overwritten.
     */
    suspend fun addMacFilterRule(name: String, mac: String): RouterResult<List<MacFilterRule>> {
        val normalizedMac = Gs3101Protocol.normalizeMac(mac)
        if (!Gs3101Protocol.isValidMac(normalizedMac)) {
            return RouterResult.Error("Invalid MAC address format: $mac")
        }

        val currentRulesRes = fetchMacFilterRules()
        if (currentRulesRes is RouterResult.Error) return currentRulesRes
        val currentRules = (currentRulesRes as RouterResult.Success).data

        if (currentRules.any { it.mac.equals(normalizedMac, ignoreCase = true) }) {
            return RouterResult.Success(currentRules, "$normalizedMac is already in the router list.")
        }
        if (currentRules.size >= Gs3101Protocol.MAX_MAC_RULES) {
            return RouterResult.Error("Router MAC rule limit reached (${Gs3101Protocol.MAX_MAC_RULES} max). Unblock an old device first.")
        }

        // Read add page to inspect real curNum & hidden defaults (best-effort)
        val addPageHtml = when (val pageRes = getPage("/cgi-bin/sec-addmacfilter.asp")) {
            is RouterResult.Success -> pageRes.data
            is RouterResult.Error -> ""
        }
        val pageFields = if (addPageHtml.isNotBlank()) {
            Gs3101Protocol.parseHtmlFormFields(addPageHtml)
        } else {
            emptyList()
        }

        val uniqueName = Gs3101Protocol.ensureUniqueRuleName(name, normalizedMac, currentRules)
        val primaryCurNum = Gs3101Protocol.computeNextMacFilterCurNum(currentRules, addPageHtml)

        val fields = Gs3101Protocol.buildAddMacFilterFields(
            name = uniqueName,
            mac = normalizedMac,
            curNum = primaryCurNum,
            pageFields = pageFields
        )
        val postRes = postSettings(
            path = "/cgi-bin/sec-addmacfilter.asp",
            fields = fields,
            refererPath = "/cgi-bin/sec-addmacfilter.asp"
        )
        if (postRes is RouterResult.Error) return postRes

        // Always verify by reading the router list again
        val verifyRes = fetchMacFilterRules()
        if (verifyRes is RouterResult.Error) return verifyRes
        var updatedRules = (verifyRes as RouterResult.Success).data

        val newAdded = updatedRules.any { it.mac.equals(normalizedMac, ignoreCase = true) }
        val lostRules = currentRules.filter { prev ->
            updatedRules.none { it.mac.equals(prev.mac, ignoreCase = true) }
        }

        // Safe recovery: if the router overwrote an existing rule (e.g. different 0/1-based curNum convention),
        // re-add each dropped rule using a strictly different free slot.
        if (lostRules.isNotEmpty() && newAdded) {
            val triedSlots = mutableSetOf(primaryCurNum)
            for (lost in lostRules) {
                val recoverySlot = Gs3101Protocol.computeNextMacFilterCurNum(
                    currentRules = updatedRules,
                    addPageHtml = "",
                    excludeSlots = triedSlots
                )
                triedSlots.add(recoverySlot)
                val recoveryName = Gs3101Protocol.ensureUniqueRuleName(lost.name, lost.mac, updatedRules)
                val recoveryFields = Gs3101Protocol.buildAddMacFilterFields(
                    name = recoveryName,
                    mac = lost.mac,
                    curNum = recoverySlot,
                    pageFields = pageFields
                )
                val recPost = postSettings(
                    path = "/cgi-bin/sec-addmacfilter.asp",
                    fields = recoveryFields,
                    refererPath = "/cgi-bin/sec-addmacfilter.asp"
                )
                if (recPost is RouterResult.Success) {
                    val recVerify = fetchMacFilterRules()
                    if (recVerify is RouterResult.Success) {
                        updatedRules = recVerify.data
                    }
                }
            }
        }

        val finalHasNew = updatedRules.any { it.mac.equals(normalizedMac, ignoreCase = true) }
        val stillLost = currentRules.filter { prev ->
            updatedRules.none { it.mac.equals(prev.mac, ignoreCase = true) }
        }

        return when {
            finalHasNew && stillLost.isEmpty() -> {
                RouterResult.Success(
                    updatedRules,
                    "Verified: $normalizedMac added (total ${updatedRules.size}/${Gs3101Protocol.MAX_MAC_RULES} rules on router)."
                )
            }
            finalHasNew && stillLost.isNotEmpty() -> {
                val lostDesc = stillLost.joinToString { it.mac }
                RouterResult.Error(
                    "Added $normalizedMac (curNum=$primaryCurNum), but router dropped previous rule(s): $lostDesc. Please refresh Rules tab and check."
                )
            }
            else -> {
                RouterResult.Error(
                    "Rule POST finished (curNum=$primaryCurNum), but verification failed: $normalizedMac was not found on the router."
                )
            }
        }
    }

    /**
     * Deletes a single rule by MAC using a freshly fetched rule index & count from the router,
     * so concurrent refreshes or previous edits never cause the wrong slot to be removed.
     */
    suspend fun deleteMacFilterRuleByMac(
        mac: String,
        mode: FilterMode,
        filterEnabled: Boolean
    ): RouterResult<List<MacFilterRule>> {
        val normalizedMac = Gs3101Protocol.normalizeMac(mac)
        val freshRes = fetchMacFilterRules()
        if (freshRes is RouterResult.Error) return freshRes
        val freshRules = (freshRes as RouterResult.Success).data
        val target = freshRules.firstOrNull { it.mac.equals(normalizedMac, ignoreCase = true) }
            ?: return RouterResult.Success(freshRules, "$normalizedMac is already removed from the router list.")

        return deleteMacFilterRules(
            ruleIndices = listOf(target.index),
            expectedRemovedMacs = listOf(normalizedMac),
            mode = mode,
            filterEnabled = filterEnabled,
            totalRuleCount = freshRules.size
        )
    }

    /**
     * Deletes one or more MAC rule indices and verifies removal on the router.
     */
    suspend fun deleteMacFilterRules(
        ruleIndices: List<Int>,
        expectedRemovedMacs: List<String>,
        mode: FilterMode,
        filterEnabled: Boolean,
        totalRuleCount: Int
    ): RouterResult<List<MacFilterRule>> {
        if (ruleIndices.isEmpty()) {
            return RouterResult.Error("No MAC filter rule selected for deletion.")
        }
        val fields = Gs3101Protocol.buildDeleteMacFilterFields(
            ruleIndices = ruleIndices,
            mode = mode,
            filterEnabled = filterEnabled,
            totalRuleCount = totalRuleCount
        )
        val postRes = postSettings(
            path = "/cgi-bin/sec-macfilter.asp",
            fields = fields,
            refererPath = "/cgi-bin/sec-macfilter.asp"
        )
        if (postRes is RouterResult.Error) return postRes

        val verifyRes = fetchMacFilterRules()
        if (verifyRes is RouterResult.Error) return verifyRes
        val updatedRules = (verifyRes as RouterResult.Success).data

        val stillPresent = expectedRemovedMacs.filter { target ->
            updatedRules.any { it.mac.equals(Gs3101Protocol.normalizeMac(target), ignoreCase = true) }
        }
        return if (stillPresent.isEmpty()) {
            RouterResult.Success(
                updatedRules,
                "Verified: removed ${ruleIndices.size} rule(s) (${updatedRules.size}/${Gs3101Protocol.MAX_MAC_RULES} left on router)."
            )
        } else {
            RouterResult.Error("Verification failed: ${stillPresent.joinToString()} still present in router list.")
        }
    }

    /**
     * Changes router MAC filter mode (Black/White) and enable state, then verifies.
     */
    suspend fun setMacFilterMode(targetMode: FilterMode, enableFilter: Boolean): RouterResult<MacFilterState> {
        val fields = Gs3101Protocol.buildModeChangeFields(targetMode, enableFilter)
        val postRes = postSettings(
            path = "/cgi-bin/sec-macfilter.asp",
            fields = fields,
            refererPath = "/cgi-bin/sec-macfilter.asp"
        )
        if (postRes is RouterResult.Error) return postRes

        val verifyRes = fetchMacFilterState()
        if (verifyRes is RouterResult.Error) return verifyRes
        val verified = (verifyRes as RouterResult.Success).data

        return if (verified.mode == targetMode && verified.enabled == enableFilter) {
            RouterResult.Success(
                verified,
                "Verified: router mode is ${verified.mode.routerValue}, filter ${if (verified.enabled) "ON" else "OFF"}."
            )
        } else {
            RouterResult.Error(
                "Mode verification mismatch. Expected ${targetMode.routerValue}/${if (enableFilter) "ON" else "OFF"}, got ${verified.mode.routerValue}/${if (verified.enabled) "ON" else "OFF"}."
            )
        }
    }

    suspend fun fetchWifiConfig(): RouterResult<WifiConfig> {
        return when (val res = getPage("/cgi-bin/net-wlan.asp")) {
            is RouterResult.Success -> RouterResult.Success(Gs3101Protocol.parseWifiConfig(res.data))
            is RouterResult.Error -> res
        }
    }

    /**
     * Direct HTTP fallback for 2.4G WiFi settings: sends every field scraped from
     * net-wlan.asp unchanged except wlSsid and wlWpaPsk, then reloads to verify.
     */
    suspend fun saveWifiConfigHttp(newSsid: String, newPassword: String): RouterResult<WifiConfig> {
        val loadedRes = fetchWifiConfig()
        if (loadedRes is RouterResult.Error) return loadedRes
        val loaded = (loadedRes as RouterResult.Success).data

        if (loaded.rawFields.isEmpty()) {
            return RouterResult.Error("Could not scrape form fields from net-wlan.asp. Use WebView mode instead.")
        }

        val updatedFields = loaded.rawFields.map { (k, v) ->
            when {
                k.equals("wlSsid", ignoreCase = true) -> k to newSsid
                k.equals("wlWpaPsk", ignoreCase = true) -> k to newPassword
                else -> k to v
            }
        }.toMutableList()

        if (updatedFields.none { it.first.equals("wlSsid", ignoreCase = true) }) {
            updatedFields.add("wlSsid" to newSsid)
        }
        if (updatedFields.none { it.first.equals("wlWpaPsk", ignoreCase = true) }) {
            updatedFields.add("wlWpaPsk" to newPassword)
        }

        val postRes = postSettings(
            path = "/cgi-bin/net-wlan.asp",
            fields = updatedFields,
            refererPath = "/cgi-bin/net-wlan.asp"
        )
        if (postRes is RouterResult.Error) return postRes

        val verifyRes = fetchWifiConfig()
        if (verifyRes is RouterResult.Error) return verifyRes
        val verified = (verifyRes as RouterResult.Success).data

        return if (verified.ssid == newSsid && verified.password == newPassword) {
            RouterResult.Success(verified, "Verified: 2.4G WiFi updated to \"$newSsid\".")
        } else {
            RouterResult.Error(
                "WiFi saved via HTTP, but read-back mismatch (SSID='${verified.ssid}'). Try WebView Automation mode."
            )
        }
    }

    suspend fun fetchAdminAccountForm(): RouterResult<AdminAccountForm> {
        return when (val res = getPage("/cgi-bin/mag-account.asp")) {
            is RouterResult.Success -> {
                val fields = Gs3101Protocol.parseHtmlFormFields(res.data)
                val user = fields.firstOrNull {
                    it.first.equals("oldUsername", ignoreCase = true) ||
                        it.first.equals("Username", ignoreCase = true)
                }?.second ?: Gs3101Protocol.parseJsVar(res.data, "curUserName") ?: ""
                RouterResult.Success(AdminAccountForm(currentUsername = user, rawFields = fields))
            }
            is RouterResult.Error -> res
        }
    }

    /**
     * Preserves every scraped field unchanged except the edited admin account fields.
     * Experimental until verified against a HAR capture from your exact router.
     */
    suspend fun saveAdminAccount(
        oldUsername: String,
        newUsername: String,
        oldPassword: String,
        newPassword: String
    ): RouterResult<String> {
        val formRes = fetchAdminAccountForm()
        if (formRes is RouterResult.Error) return formRes
        val raw = (formRes as RouterResult.Success).data.rawFields

        val overrides = mapOf(
            "oldUsername" to oldUsername,
            "newUsername" to newUsername,
            "oldPassword" to oldPassword,
            "newPassword" to newPassword,
            "cfmPassword" to newPassword,
            "accountflg" to "1"
        )

        val merged = raw.map { (k, v) -> k to (overrides[k] ?: v) }.toMutableList()
        overrides.forEach { (k, v) ->
            if (merged.none { it.first == k }) merged.add(k to v)
        }

        val postRes = postSettings(
            path = "/cgi-bin/mag-account.asp",
            fields = merged,
            refererPath = "/cgi-bin/mag-account.asp"
        )
        return when (postRes) {
            is RouterResult.Success -> RouterResult.Success(
                "Admin account form submitted to mag-account.asp. Log in again with your new password to confirm."
            )
            is RouterResult.Error -> postRes
        }
    }

    suspend fun fetchUrlFilterState(): RouterResult<UrlFilterState> {
        return when (val res = getPage("/cgi-bin/sec-urlfilter.asp")) {
            is RouterResult.Success -> RouterResult.Success(Gs3101Protocol.parseUrlFilterState(res.data))
            is RouterResult.Error -> res
        }
    }

    suspend fun addUrlFilterRule(domainUrl: String): RouterResult<UrlFilterState> {
        val clean = domainUrl.trim().removePrefix("http://").removePrefix("https://").trimEnd('/')
        if (clean.isBlank()) {
            return RouterResult.Error("Enter a website domain (for example: example.com).")
        }
        val stateRes = fetchUrlFilterState()
        if (stateRes is RouterResult.Error) return stateRes
        val state = (stateRes as RouterResult.Success).data

        val merged = state.rawFields.map { (k, v) ->
            when {
                k.equals("UrlAddress", ignoreCase = true) -> k to clean
                k.equals("Actionflag", ignoreCase = true) -> k to "Add"
                k.equals("Save_Flag", ignoreCase = true) -> k to "1"
                else -> k to v
            }
        }.toMutableList()
        if (merged.none { it.first.equals("UrlAddress", ignoreCase = true) }) merged.add("UrlAddress" to clean)
        if (merged.none { it.first.equals("Actionflag", ignoreCase = true) }) merged.add("Actionflag" to "Add")
        if (merged.none { it.first.equals("Save_Flag", ignoreCase = true) }) merged.add("Save_Flag" to "1")

        val postRes = postSettings(
            path = "/cgi-bin/sec-urlfilter.asp",
            fields = merged,
            refererPath = "/cgi-bin/sec-urlfilter.asp"
        )
        if (postRes is RouterResult.Error) return postRes
        return fetchUrlFilterState()
    }
}
