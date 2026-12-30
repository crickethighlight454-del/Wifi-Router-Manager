package com.example.data.router.adapter

import com.example.data.model.AdminAccountForm
import com.example.data.model.FilterMode
import com.example.data.model.LoginResult
import com.example.data.model.MacFilterRule
import com.example.data.model.MacFilterState
import com.example.data.model.RouterDevice
import com.example.data.model.RouterResult
import com.example.data.model.UrlFilterState
import com.example.data.model.WifiConfig
import com.example.data.router.RouterDashboardSnapshot
import com.example.data.router.RouterDetectResult

enum class AdapterSupportLevel(val label: String) {
    NATIVE("Full Native Support"),
    WEB_ADMIN_FALLBACK("Web Admin Available")
}

data class RouterAdapterDescriptor(
    val id: String,
    val brand: String,
    val displayName: String,
    val modelsHint: String,
    val defaultUrl: String,
    val supportLevel: AdapterSupportLevel,
    val badgeText: String,
    val notes: String
) {
    val isNativeSupported: Boolean get() = supportLevel == AdapterSupportLevel.NATIVE
}

/**
 * Privacy-safe public fingerprint report for requesting native support for a new router.
 * Never stores passwords, WiFi keys, cookie values, or private tokens.
 */
data class RouterFingerprintReport(
    val routerUrl: String,
    val httpStatus: Int,
    val redirectPath: String,
    val pageTitle: String,
    val serverHeader: String,
    val cookieNames: List<String>,
    val formActions: List<String>,
    val inputNames: List<String>,
    val detectedAdapter: RouterAdapterDescriptor,
    val userBrandModel: String = "",
    val userIsp: String = "",
    val userNotes: String = "",
    val timestampIso: String = "",
    val appVersion: String = "1.0"
) {
    fun toShareableReport(): String = buildString {
        appendLine("=== Router Pulse — Support Request ===")
        appendLine("Note: Safe public fingerprint only (no passwords, WiFi keys, or cookie values).")
        appendLine()
        appendLine("App Version: $appVersion")
        if (timestampIso.isNotBlank()) appendLine("Captured At: $timestampIso")
        if (userBrandModel.isNotBlank()) appendLine("Brand / Model (user): $userBrandModel")
        if (userIsp.isNotBlank()) appendLine("ISP (user): $userIsp")
        appendLine("Detected Profile: ${detectedAdapter.displayName} (${detectedAdapter.id})")
        appendLine("Support Level: ${detectedAdapter.supportLevel.label}")
        appendLine("Router URL: $routerUrl")
        appendLine("HTTP Status: $httpStatus")
        if (redirectPath.isNotBlank()) appendLine("Redirect Path: $redirectPath")
        if (pageTitle.isNotBlank()) appendLine("Page Title: $pageTitle")
        if (serverHeader.isNotBlank()) appendLine("Server Header: $serverHeader")
        if (cookieNames.isNotEmpty()) appendLine("Cookie Names: ${cookieNames.joinToString(", ")}")
        if (formActions.isNotEmpty()) appendLine("Form Actions: ${formActions.joinToString(", ")}")
        if (inputNames.isNotEmpty()) appendLine("Input Names: ${inputNames.joinToString(", ")}")
        if (userNotes.isNotBlank()) {
            appendLine()
            appendLine("User Notes: $userNotes")
        }
        appendLine("======================================")
    }
}

/**
 * Unified contract for native router drivers.
 * Adding a new brand/model (Huawei, ZTE, FiberHome, TP-Link, Tenda, etc.) requires only
 * implementing this interface and registering it in [RouterAdapterRegistry] — keeping all
 * UI screens, Room database, blocking overlay lock, and silent auto-scan unchanged.
 */
interface RouterAdapter {
    val descriptor: RouterAdapterDescriptor
    val isAuthenticated: Boolean
    val lastDevicesDebug: String

    fun setAuthenticatedSession(rawBaseUrl: String, token: String, cookies: Map<String, String>)
    suspend fun detectRouter(candidateUrls: List<String>, gatewayIp: String? = null): RouterDetectResult?
    suspend fun login(rawBaseUrl: String, username: String, password: String): LoginResult
    suspend fun logout(): RouterResult<Unit>

    suspend fun fetchDevices(): RouterResult<List<RouterDevice>>
    suspend fun fetchDashboardSnapshot(): RouterDashboardSnapshot

    suspend fun addMacFilterRule(name: String, mac: String): RouterResult<List<MacFilterRule>>
    suspend fun deleteMacFilterRuleByMac(
        mac: String,
        mode: FilterMode,
        filterEnabled: Boolean
    ): RouterResult<List<MacFilterRule>>
    suspend fun setMacFilterMode(targetMode: FilterMode, enableFilter: Boolean): RouterResult<MacFilterState>

    suspend fun fetchWifiConfig(): RouterResult<WifiConfig>
    suspend fun saveWifiConfigHttp(newSsid: String, newPassword: String): RouterResult<WifiConfig>

    suspend fun fetchAdminAccountForm(): RouterResult<AdminAccountForm>
    suspend fun saveAdminAccount(
        oldUsername: String,
        newUsername: String,
        oldPassword: String,
        newPassword: String
    ): RouterResult<String>

    suspend fun fetchUrlFilterState(): RouterResult<UrlFilterState>
    suspend fun addUrlFilterRule(domainUrl: String): RouterResult<UrlFilterState>

    suspend fun verifyPortalSignature(): com.example.data.router.EconetPortalSignature? = null
}
