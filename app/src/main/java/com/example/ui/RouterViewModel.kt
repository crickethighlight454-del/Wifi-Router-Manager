package com.example.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.DeviceAliasEntity
import com.example.data.local.RouterDatabase
import com.example.data.local.RouterLocalRepository
import com.example.data.local.RouterLogEntity
import com.example.data.local.SecureCredentialStore
import com.example.data.model.AppTab
import com.example.data.model.DeviceFilterChip
import com.example.data.model.FilterMode
import com.example.data.model.LoginResult
import com.example.data.model.MacFilterRule
import com.example.data.model.MacFilterState
import com.example.data.model.RouterDevice
import com.example.data.model.RouterResult
import com.example.data.model.UrlFilterState
import com.example.data.model.WifiConfig
import com.example.data.router.Gs3101Protocol
import com.example.data.router.LocalNetworkHelper
import com.example.data.router.LoginWebViewAuth
import com.example.data.router.WifiWebViewAutomator
import com.example.data.router.adapter.RouterAdapter
import com.example.data.router.adapter.RouterAdapterDescriptor
import com.example.data.router.adapter.RouterAdapterRegistry
import com.example.data.router.adapter.RouterFingerprintReport
import com.example.data.router.adapter.RouterFingerprintScanner
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ActionOverlayState(
    val title: String,
    val subtitle: String,
    val targetMac: String? = null,
    val footnote: String = "Please wait • Sending one request at a time"
)

data class RouterUiState(
    val isLoggedIn: Boolean = false,
    val isLoggingIn: Boolean = false,
    val loginError: String? = null,
    val lockoutSecondsRemaining: Int = 0,
    val routerUrl: String = "http://192.168.100.1",
    val username: String = "admin",
    val passwordInput: String = "",
    val savePasswordEnabled: Boolean = true,
    val hasSavedPassword: Boolean = false,
    val isWifiConnected: Boolean = true,
    val localPhoneIp: String? = null,
    val gatewayIp: String? = null,
    val isDetectingRouter: Boolean = false,
    val routerDetectedConfirmed: Boolean = false,
    val detectionMessage: String? = null,
    val useRouterJsLogin: Boolean = true,
    val selfDeviceMac: String = "",

    val activeTab: AppTab = AppTab.DEVICES,
    val isRefreshing: Boolean = false,
    val isManualRefreshing: Boolean = false,
    val isBusy: Boolean = false,
    val busyMessage: String? = null,
    val actionOverlay: ActionOverlayState? = null,
    val bannerMessage: String? = null,
    val bannerIsError: Boolean = false,
    val sessionVerified: Boolean = false,
    val lastDevicesDebug: String = "",
    val lastRefreshedAt: Long = 0L,

    val rawDevices: List<RouterDevice> = emptyList(),
    val devices: List<RouterDevice> = emptyList(),
    val blockedDevices: List<RouterDevice> = emptyList(),
    val aliases: List<DeviceAliasEntity> = emptyList(),
    val macFilterState: MacFilterState = MacFilterState(),
    val macFilterRules: List<MacFilterRule> = emptyList(),
    val searchQuery: String = "",
    val activeFilterChip: DeviceFilterChip = DeviceFilterChip.ALL,

    val autoRefreshEnabled: Boolean = true,
    val autoRefreshSeconds: Int = 15,
    val autoBlockNewDevices: Boolean = false,
    val nextRefreshCountdown: Int = 15,

    val wifiConfig: WifiConfig = WifiConfig(),
    val preferWebViewWifi: Boolean = true,
    val wifiProgressMessage: String? = null,
    val wifiStatusMessage: String? = null,
    val wifiStatusIsError: Boolean = false,

    val urlFilterState: UrlFilterState = UrlFilterState(),
    val adminCurrentUser: String = "",
    val adminStatusMessage: String? = null,
    val adminStatusIsError: Boolean = false,
    val logs: List<RouterLogEntity> = emptyList(),

    // Multi-router adapter architecture, Web Admin fallback & safe support diagnostics
    val activeAdapter: RouterAdapterDescriptor = RouterAdapterRegistry.gs3101Descriptor,
    val detectedAdapter: RouterAdapterDescriptor? = null,
    val detectedModelName: String = "",
    val showWebAdmin: Boolean = false,
    val webAdminUrl: String = "",
    val showSupportDialog: Boolean = false,
    val supportInitialUrl: String = "",
    val showAdaptersDialog: Boolean = false,
    val isScanningFingerprint: Boolean = false,
    val fingerprintReport: RouterFingerprintReport? = null,
    val fingerprintError: String? = null
)

class RouterViewModel(application: Application) : AndroidViewModel(application) {

    private val client: RouterAdapter = RouterAdapterRegistry.createDefaultNativeAdapter()
    private val fingerprintScanner = RouterFingerprintScanner()
    private val webViewAuth = LoginWebViewAuth(application)
    private val webViewAutomator = WifiWebViewAutomator(application)
    private val credStore = SecureCredentialStore(application)
    private val localRepo = RouterLocalRepository(RouterDatabase.getInstance(application))

    private val _uiState = MutableStateFlow(
        RouterUiState(
            routerUrl = credStore.routerUrl,
            username = credStore.username,
            passwordInput = credStore.getSavedPassword(),
            savePasswordEnabled = credStore.savePasswordEnabled,
            hasSavedPassword = credStore.hasSavedPassword(),
            autoRefreshEnabled = credStore.autoRefreshEnabled,
            autoRefreshSeconds = credStore.autoRefreshSeconds,
            autoBlockNewDevices = credStore.autoBlockNewDevices,
            nextRefreshCountdown = credStore.autoRefreshSeconds,
            preferWebViewWifi = credStore.preferWebViewWifi,
            useRouterJsLogin = credStore.useRouterJsLogin,
            selfDeviceMac = credStore.selfDeviceMac,
            isWifiConnected = LocalNetworkHelper.isConnectedToWifi(application),
            localPhoneIp = LocalNetworkHelper.getLocalIpv4Address(application),
            gatewayIp = LocalNetworkHelper.getGatewayIpv4Address(application)
        )
    )
    val uiState: StateFlow<RouterUiState> = _uiState.asStateFlow()

    // Track in-memory password for WebView WiFi automation (cleared on logout)
    private var activeSessionPassword: String = ""
    private var knownSessionMacs: MutableSet<String> = mutableSetOf()
    private val lastRecordedMeta: MutableMap<String, String> = mutableMapOf()
    private var hasCompletedInitialScan = false
    private var lastAutoReconnectAt = 0L

    private var autoRefreshJob: Job? = null
    private var detectJob: Job? = null
    private var lockoutJob: Job? = null

    init {
        viewModelScope.launch {
            localRepo.allAliases.collect { aliases ->
                _uiState.update { state ->
                    val merged = mergeDevicesWithAliasesAndRules(
                        rawDevices = state.rawDevices,
                        aliases = aliases,
                        rules = state.macFilterRules,
                        localIp = state.localPhoneIp,
                        pinnedSelfMac = state.selfDeviceMac
                    )
                    val blocked = buildBlockedDevicesList(
                        onlineDevices = merged,
                        aliases = aliases,
                        rules = state.macFilterRules,
                        mode = state.macFilterState.mode
                    )
                    state.copy(aliases = aliases, devices = merged, blockedDevices = blocked)
                }
            }
        }
        viewModelScope.launch {
            localRepo.recentLogs.collect { logs ->
                _uiState.update { it.copy(logs = logs) }
            }
        }
        // Automatically detect GS3101 IP (e.g. 192.168.1.1 vs 192.168.100.1) on startup
        autoDetectRouter(overwriteSavedUrl = true)
    }

    fun onRouterUrlChanged(value: String) {
        _uiState.update { it.copy(routerUrl = value, loginError = null) }
    }

    fun onUsernameChanged(value: String) {
        _uiState.update { it.copy(username = value, loginError = null) }
    }

    fun onPasswordChanged(value: String) {
        _uiState.update { it.copy(passwordInput = value, loginError = null) }
    }

    fun onSavePasswordToggled(enabled: Boolean) {
        credStore.savePasswordEnabled = enabled
        _uiState.update {
            it.copy(
                savePasswordEnabled = enabled,
                hasSavedPassword = credStore.hasSavedPassword()
            )
        }
    }

    fun clearSavedPassword() {
        credStore.clearPassword()
        _uiState.update { it.copy(passwordInput = "", hasSavedPassword = false) }
    }

    fun selectTab(tab: AppTab) {
        _uiState.update { it.copy(activeTab = tab) }
        if (tab == AppTab.WIFI && _uiState.value.isLoggedIn && _uiState.value.wifiConfig.loadedAt == 0L) {
            loadWifiConfig()
        }
        if (tab == AppTab.MORE && _uiState.value.isLoggedIn && _uiState.value.urlFilterState.rawFields.isEmpty()) {
            loadAdvancedPages()
        }
    }

    fun onSearchQueryChanged(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    fun onFilterChipSelected(chip: DeviceFilterChip) {
        _uiState.update { it.copy(activeFilterChip = chip) }
    }

    fun dismissBanner() {
        _uiState.update { it.copy(bannerMessage = null, bannerIsError = false) }
    }

    fun refreshLocalNetworkStatus() {
        val ctx = getApplication<Application>()
        _uiState.update {
            it.copy(
                isWifiConnected = LocalNetworkHelper.isConnectedToWifi(ctx),
                localPhoneIp = LocalNetworkHelper.getLocalIpv4Address(ctx),
                gatewayIp = LocalNetworkHelper.getGatewayIpv4Address(ctx)
            )
        }
    }

    /**
     * Fast parallel scan to automatically discover the GS3101 router address
     * (handles 192.168.1.1, 192.168.100.1, 192.168.0.1, or any WiFi gateway IP).
     */
    fun autoDetectRouter(overwriteSavedUrl: Boolean = true) {
        detectJob?.cancel()
        val ctx = getApplication<Application>()
        val isWifi = LocalNetworkHelper.isConnectedToWifi(ctx)
        val localIp = LocalNetworkHelper.getLocalIpv4Address(ctx)
        val gatewayIp = LocalNetworkHelper.getGatewayIpv4Address(ctx)
        val savedUrl = _uiState.value.routerUrl

        _uiState.update {
            it.copy(
                isWifiConnected = isWifi,
                localPhoneIp = localIp,
                gatewayIp = gatewayIp,
                isDetectingRouter = true,
                routerDetectedConfirmed = false,
                detectionMessage = gatewayIp?.let { gw -> "Scanning gateway $gw & common IPs..." }
                    ?: "Scanning local WiFi for GS3101..."
            )
        }

        // If gateway is found and different, pre-fill immediately when overwrite is allowed
        val candidates = LocalNetworkHelper.getCandidateRouterUrls(ctx, savedUrl)

        detectJob = viewModelScope.launch {
            val found = client.detectRouter(candidateUrls = candidates, gatewayIp = gatewayIp)
            if (found != null) {
                if (overwriteSavedUrl) {
                    credStore.routerUrl = found.url
                }
                _uiState.update {
                    it.copy(
                        routerUrl = if (overwriteSavedUrl) found.url else it.routerUrl,
                        isDetectingRouter = false,
                        routerDetectedConfirmed = found.isConfirmedGs3101,
                        detectedAdapter = if (found.isConfirmedGs3101) RouterAdapterRegistry.gs3101Descriptor else it.detectedAdapter,
                        activeAdapter = if (found.isConfirmedGs3101) RouterAdapterRegistry.gs3101Descriptor else it.activeAdapter,
                        detectionMessage = found.message,
                        loginError = null
                    )
                }
            } else {
                // Fall back to live WiFi gateway IP & safely fingerprint non-GS3101 brand if reachable
                val suggestedUrl = gatewayIp?.let { Gs3101Protocol.normalizeBaseUrl(it) }
                val probeUrl = suggestedUrl ?: savedUrl
                val fpResult = if (isWifi && probeUrl.isNotBlank()) {
                    fingerprintScanner.scan(probeUrl)
                } else null
                val fpAdapter = (fpResult as? RouterResult.Success)?.data?.detectedAdapter
                val fpReport = (fpResult as? RouterResult.Success)?.data

                _uiState.update {
                    it.copy(
                        routerUrl = if (overwriteSavedUrl && suggestedUrl != null) suggestedUrl else it.routerUrl,
                        isDetectingRouter = false,
                        routerDetectedConfirmed = false,
                        detectedAdapter = fpAdapter,
                        fingerprintReport = fpReport ?: it.fingerprintReport,
                        detectionMessage = when {
                            fpAdapter != null && !fpAdapter.isNativeSupported && fpAdapter.id != RouterAdapterRegistry.genericWebDescriptor.id ->
                                "${fpAdapter.displayName} detected — use Smart Web Admin or Request Support."
                            suggestedUrl != null ->
                                "Gateway found at $suggestedUrl — GS3101 not confirmed. You can open Smart Web Admin or Request Support."
                            !isWifi ->
                                "Connect to your WiFi router to auto-detect its IP."
                            else ->
                                "No GS3101 auto-detected. Enter router IP manually or use Smart Web Admin."
                        }
                    )
                }
            }
        }
    }

    fun openWebAdmin(url: String = _uiState.value.routerUrl) {
        val normalized = Gs3101Protocol.normalizeBaseUrl(url.ifBlank { _uiState.value.routerUrl })
        _uiState.update {
            it.copy(
                showWebAdmin = true,
                webAdminUrl = normalized
            )
        }
    }

    fun closeWebAdmin() {
        _uiState.update { it.copy(showWebAdmin = false) }
    }

    fun openAdaptersDialog() {
        _uiState.update { it.copy(showAdaptersDialog = true) }
    }

    fun closeAdaptersDialog() {
        _uiState.update { it.copy(showAdaptersDialog = false) }
    }

    fun openSupportDialog(url: String = _uiState.value.routerUrl) {
        val normalized = Gs3101Protocol.normalizeBaseUrl(url.ifBlank { _uiState.value.routerUrl })
        _uiState.update {
            it.copy(
                showSupportDialog = true,
                supportInitialUrl = normalized,
                fingerprintError = null
            )
        }
    }

    fun closeSupportDialog() {
        _uiState.update { it.copy(showSupportDialog = false) }
    }

    fun scanRouterFingerprint(url: String, brandModel: String, isp: String, notes: String) {
        if (_uiState.value.isScanningFingerprint) return
        val normalized = Gs3101Protocol.normalizeBaseUrl(url.ifBlank { _uiState.value.routerUrl })
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isScanningFingerprint = true,
                    fingerprintError = null
                )
            }
            when (val res = fingerprintScanner.scan(normalized, brandModel, isp, notes)) {
                is RouterResult.Success -> {
                    _uiState.update {
                        it.copy(
                            isScanningFingerprint = false,
                            fingerprintReport = res.data,
                            detectedAdapter = res.data.detectedAdapter,
                            fingerprintError = null
                        )
                    }
                }
                is RouterResult.Error -> {
                    _uiState.update {
                        it.copy(
                            isScanningFingerprint = false,
                            fingerprintError = res.message
                        )
                    }
                }
            }
        }
    }

    fun onUseRouterJsLoginToggled(enabled: Boolean) {
        credStore.useRouterJsLogin = enabled
        _uiState.update { it.copy(useRouterJsLogin = enabled, loginError = null) }
    }

    fun login() {
        val state = _uiState.value
        if (state.isLoggingIn || state.lockoutSecondsRemaining > 0) return

        val url = Gs3101Protocol.normalizeBaseUrl(state.routerUrl)
        val user = state.username.trim()
        val pass = state.passwordInput

        if (user.isBlank()) {
            _uiState.update { it.copy(loginError = "Please enter the router username.") }
            return
        }
        if (pass.isEmpty()) {
            _uiState.update { it.copy(loginError = "Please enter the router password.") }
            return
        }

        refreshLocalNetworkStatus()
        _uiState.update { it.copy(isLoggingIn = true, loginError = null, routerUrl = url) }

        viewModelScope.launch {
            val authResult: LoginResult = if (state.useRouterJsLogin) {
                val wv = webViewAuth.authenticate(url, user, pass)
                val res = wv.loginResult
                if (res is LoginResult.Success) {
                    client.setAuthenticatedSession(url, res.token, wv.cookies)
                }
                res
            } else {
                client.login(url, user, pass)
            }

            when (val res = authResult) {
                is LoginResult.Success -> {
                    // Verify that the session actually works on /cgi-bin/sta-user.asp before entering dashboard!
                    val verifyRes = client.fetchDevices()
                    val debugLine = client.lastDevicesDebug
                    if (verifyRes is RouterResult.Error && verifyRes.message.startsWith("SESSION_EXPIRED")) {
                        client.logout()
                        _uiState.update {
                            it.copy(
                                isLoggedIn = false,
                                isLoggingIn = false,
                                sessionVerified = false,
                                lastDevicesDebug = debugLine,
                                loginError = "Router session was NOT accepted on /cgi-bin/sta-user.asp.\n${verifyRes.message}\nDebug: $debugLine"
                            )
                        }
                        return@launch
                    }

                    activeSessionPassword = pass
                    credStore.routerUrl = url
                    credStore.username = user
                    if (state.savePasswordEnabled) {
                        credStore.savePassword(pass)
                    } else {
                        credStore.clearPassword()
                    }
                    hasCompletedInitialScan = false
                    knownSessionMacs.clear()
                    val portalSig = client.verifyPortalSignature()
                    val extractedModel = portalSig?.detectedModel.orEmpty()
                    val tabsLabel = portalSig?.matchedTabs?.joinToString("/").orEmpty()
                    val verifiedOk = verifyRes is RouterResult.Success
                    val verifiedCount = (verifyRes as? RouterResult.Success)?.data?.size ?: 0
                    val incompatibleHint = !verifiedOk && portalSig != null && !portalSig.isCompatible
                    val connectedModelSuffix = if (extractedModel.isNotBlank()) " ($extractedModel)" else ""
                    _uiState.update {
                        it.copy(
                            isLoggedIn = true,
                            isLoggingIn = false,
                            loginError = null,
                            sessionVerified = verifiedOk,
                            detectedModelName = extractedModel,
                            lastDevicesDebug = debugLine,
                            hasSavedPassword = credStore.hasSavedPassword(),
                            bannerMessage = when {
                                verifiedOk -> "Connected & verified$connectedModelSuffix at $url ($verifiedCount device(s) read)"
                                incompatibleHint -> "Connected, but this router's portal tabs differ from the Econet/XPON family. Try Smart Web Admin if device data is empty."
                                else -> "Signed in, check device read: ${(verifyRes as? RouterResult.Error)?.message.orEmpty()}"
                            },
                            bannerIsError = !verifiedOk
                        )
                    }
                    val modeLabel = if (state.useRouterJsLogin) "Router JS" else "Direct MD5"
                    val sigNote = if (portalSig != null) {
                        " · Verified Econet/XPON portal (Model: ${extractedModel.ifBlank { "unknown" }}, Tabs: ${tabsLabel.ifBlank { "none" }})"
                    } else ""
                    localRepo.logAction("Login", "Authenticated ($modeLabel) to $url as $user$sigNote · $debugLine", verifiedOk)
                    refreshAllData()
                    startAutoRefreshLoop()
                }
                is LoginResult.Locked -> {
                    _uiState.update {
                        it.copy(
                            isLoggingIn = false,
                            loginError = res.message
                        )
                    }
                    startLockoutCountdown(60)
                }
                is LoginResult.AlreadyLoggedIn -> {
                    _uiState.update { it.copy(isLoggingIn = false, loginError = res.message) }
                }
                is LoginResult.WrongPassword -> {
                    _uiState.update { it.copy(isLoggingIn = false, loginError = res.message) }
                }
                is LoginResult.NetworkError -> {
                    _uiState.update { it.copy(isLoggingIn = false, loginError = res.message) }
                }
            }
        }
    }

    private fun startLockoutCountdown(seconds: Int) {
        lockoutJob?.cancel()
        lockoutJob = viewModelScope.launch {
            for (remaining in seconds downTo 0) {
                _uiState.update { it.copy(lockoutSecondsRemaining = remaining) }
                if (remaining > 0) delay(1000L)
            }
        }
    }

    fun logout() {
        autoRefreshJob?.cancel()
        viewModelScope.launch {
            client.logout()
            activeSessionPassword = ""
            hasCompletedInitialScan = false
            knownSessionMacs.clear()
            _uiState.update {
                it.copy(
                    isLoggedIn = false,
                    isRefreshing = false,
                    isManualRefreshing = false,
                    isBusy = false,
                    actionOverlay = null,
                    sessionVerified = false,
                    detectedModelName = "",
                    lastDevicesDebug = "",
                    busyMessage = null,
                    bannerMessage = null,
                    passwordInput = if (credStore.savePasswordEnabled) credStore.getSavedPassword() else ""
                )
            }
            localRepo.logAction("Logout", "Sent GET /cgi-bin/logout.cgi and cleared session.", true)
        }
    }

    fun logoutOnExitBestEffort() {
        if (!client.isAuthenticated) return
        autoRefreshJob?.cancel()
        viewModelScope.launch {
            client.logout()
        }
    }

    private fun startAutoRefreshLoop() {
        autoRefreshJob?.cancel()
        autoRefreshJob = viewModelScope.launch {
            while (_uiState.value.isLoggedIn) {
                val interval = _uiState.value.autoRefreshSeconds.coerceIn(5, 120)
                if (!_uiState.value.autoRefreshEnabled) {
                    delay(1000L)
                    continue
                }
                for (sec in interval downTo 1) {
                    if (!_uiState.value.isLoggedIn || !_uiState.value.autoRefreshEnabled) break
                    delay(1000L)
                }
                val snap = _uiState.value
                if (snap.isLoggedIn &&
                    snap.autoRefreshEnabled &&
                    !snap.isBusy &&
                    snap.actionOverlay == null &&
                    !snap.isRefreshing &&
                    !snap.isManualRefreshing &&
                    snap.activeTab in listOf(AppTab.DEVICES, AppTab.RULES)
                ) {
                    refreshAllData(silent = true)
                }
            }
        }
    }

    /**
     * Re-establishes a dropped session using the already-verified credentials in memory.
     * Never called after a wrong password.
     */
    fun reconnectSession(isAuto: Boolean = false) {
        val state = _uiState.value
        val pass = activeSessionPassword
        if (pass.isEmpty() || state.isBusy) return
        val now = System.currentTimeMillis()
        if (isAuto && (now - lastAutoReconnectAt) < 20_000L) return
        lastAutoReconnectAt = now

        val url = state.routerUrl
        val user = state.username.trim()
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isBusy = true,
                    busyMessage = if (isAuto) "Session expired — reconnecting..." else "Reconnecting to router...",
                    actionOverlay = if (isAuto) null else ActionOverlayState(
                        title = "Reconnecting",
                        subtitle = "Restoring your GS3101 router session...",
                        footnote = "Please wait • Establishing secure session"
                    )
                )
            }
            val authResult: LoginResult = if (state.useRouterJsLogin) {
                val wv = webViewAuth.authenticate(url, user, pass)
                val res = wv.loginResult
                if (res is LoginResult.Success) {
                    client.setAuthenticatedSession(url, res.token, wv.cookies)
                }
                res
            } else {
                client.login(url, user, pass)
            }

            when (authResult) {
                is LoginResult.Success -> {
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            busyMessage = null,
                            actionOverlay = null,
                            sessionVerified = true,
                            bannerMessage = "Reconnected to GS3101.",
                            bannerIsError = false
                        )
                    }
                    localRepo.logAction("Reconnect", "Re-established dropped session cleanly.", true)
                    refreshAllData(silent = true)
                }
                is LoginResult.Locked -> {
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            busyMessage = null,
                            actionOverlay = null,
                            sessionVerified = false,
                            bannerMessage = authResult.message,
                            bannerIsError = true
                        )
                    }
                }
                is LoginResult.AlreadyLoggedIn -> {
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            busyMessage = null,
                            actionOverlay = null,
                            sessionVerified = false,
                            bannerMessage = "Router session opened on another device (e.g. PC). Close it there, then tap Reconnect.",
                            bannerIsError = true
                        )
                    }
                }
                is LoginResult.WrongPassword -> {
                    // Clear in-memory password so auto-reconnect never retries a bad password
                    activeSessionPassword = ""
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            busyMessage = null,
                            actionOverlay = null,
                            sessionVerified = false,
                            bannerMessage = authResult.message,
                            bannerIsError = true
                        )
                    }
                }
                is LoginResult.NetworkError -> {
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            busyMessage = null,
                            actionOverlay = null,
                            sessionVerified = false,
                            bannerMessage = authResult.message,
                            bannerIsError = true
                        )
                    }
                }
            }
        }
    }

    fun setAutoRefreshEnabled(enabled: Boolean) {
        credStore.autoRefreshEnabled = enabled
        _uiState.update {
            it.copy(
                autoRefreshEnabled = enabled,
                nextRefreshCountdown = it.autoRefreshSeconds
            )
        }
    }

    fun setAutoRefreshSeconds(seconds: Int) {
        val clamped = seconds.coerceIn(5, 120)
        credStore.autoRefreshSeconds = clamped
        _uiState.update {
            it.copy(
                autoRefreshSeconds = clamped,
                nextRefreshCountdown = clamped
            )
        }
    }

    fun setAutoBlockNewDevices(enabled: Boolean) {
        credStore.autoBlockNewDevices = enabled
        _uiState.update { it.copy(autoBlockNewDevices = enabled) }
        viewModelScope.launch {
            localRepo.logAction(
                "Auto-Block",
                "Auto-block new unknown devices turned ${if (enabled) "ON" else "OFF"}.",
                true
            )
        }
    }

    fun setPreferWebViewWifi(prefer: Boolean) {
        credStore.preferWebViewWifi = prefer
        _uiState.update { it.copy(preferWebViewWifi = prefer) }
    }

    fun refreshAllData(silent: Boolean = false) {
        val current = _uiState.value
        if (!current.isLoggedIn) return
        if (silent && (current.isBusy || current.actionOverlay != null || current.isRefreshing)) return
        refreshLocalNetworkStatus()
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isRefreshing = true,
                    isManualRefreshing = !silent
                )
            }

            val snapshot = client.fetchDashboardSnapshot()
            val devicesRes = snapshot.devices
            val filterStateRes = snapshot.filterState
            val rulesRes = snapshot.rules

            val errors = mutableListOf<String>()
            val rawDevices = when (devicesRes) {
                is RouterResult.Success -> devicesRes.data
                is RouterResult.Error -> {
                    errors.add(devicesRes.message)
                    _uiState.value.rawDevices
                }
            }
            val filterState = when (filterStateRes) {
                is RouterResult.Success -> filterStateRes.data
                is RouterResult.Error -> {
                    errors.add(filterStateRes.message)
                    _uiState.value.macFilterState
                }
            }
            var rules = when (rulesRes) {
                is RouterResult.Success -> rulesRes.data
                is RouterResult.Error -> {
                    errors.add(rulesRes.message)
                    _uiState.value.macFilterRules
                }
            }

            // Smart Room write throttling: only persist devices that are new or changed IP/hostname
            rawDevices.forEach { d ->
                val metaKey = "${d.ip}|${d.hostName}"
                if (lastRecordedMeta[d.mac] != metaKey) {
                    lastRecordedMeta[d.mac] = metaKey
                    localRepo.recordSeen(d.mac, d.ip, d.hostName)
                }
            }

            // Auto-detect self device MAC via local IP match if not manually pinned yet
            val localIp = _uiState.value.localPhoneIp
            if (_uiState.value.selfDeviceMac.isBlank() && !localIp.isNullOrBlank()) {
                rawDevices.firstOrNull { it.ip == localIp }?.let { self ->
                    credStore.selfDeviceMac = self.mac
                    localRepo.setSelfDevice(self.mac, self.ip, self.hostName)
                    _uiState.update { it.copy(selfDeviceMac = self.mac) }
                }
            }

            val currentAliases = _uiState.value.aliases
            val merged = mergeDevicesWithAliasesAndRules(
                rawDevices = rawDevices,
                aliases = currentAliases,
                rules = rules,
                localIp = localIp,
                pinnedSelfMac = _uiState.value.selfDeviceMac
            )

            // Optional auto-block new unknown devices (only after initial scan & only in Blacklist mode)
            if (hasCompletedInitialScan &&
                _uiState.value.autoBlockNewDevices &&
                filterState.mode == FilterMode.BLACK
            ) {
                val newlyJoinedUnknowns = merged.filter { dev ->
                    dev.mac !in knownSessionMacs &&
                        !dev.isSelfDevice &&
                        !dev.isTrusted &&
                        !dev.isInRouterList
                }
                for (unknown in newlyJoinedUnknowns) {
                    if (rules.size >= Gs3101Protocol.MAX_MAC_RULES) break
                    val addRes = client.addMacFilterRule(
                        name = unknown.displayName.ifBlank { "Auto_${unknown.mac.takeLast(5)}" },
                        mac = unknown.mac
                    )
                    if (addRes is RouterResult.Success) {
                        rules = addRes.data
                        localRepo.logAction("Auto-Block", "Blocked & verified new device ${unknown.mac} (${unknown.ip})", true)
                    } else if (addRes is RouterResult.Error) {
                        localRepo.logAction("Auto-Block Failed", "${unknown.mac}: ${addRes.message}", false)
                    }
                }
            }

            rawDevices.forEach { knownSessionMacs.add(it.mac) }
            hasCompletedInitialScan = true

            val finalMerged = mergeDevicesWithAliasesAndRules(
                rawDevices = rawDevices,
                aliases = currentAliases,
                rules = rules,
                localIp = localIp,
                pinnedSelfMac = _uiState.value.selfDeviceMac
            )
            val blockedDevicesList = buildBlockedDevicesList(
                onlineDevices = finalMerged,
                aliases = currentAliases,
                rules = rules,
                mode = filterState.mode
            )

            val sessionExpired = devicesRes is RouterResult.Error &&
                devicesRes.message.startsWith("SESSION_EXPIRED")

            _uiState.update {
                it.copy(
                    isRefreshing = false,
                    isManualRefreshing = false,
                    sessionVerified = devicesRes is RouterResult.Success && !sessionExpired,
                    lastDevicesDebug = client.lastDevicesDebug,
                    rawDevices = rawDevices,
                    devices = finalMerged,
                    blockedDevices = blockedDevicesList,
                    macFilterState = filterState,
                    macFilterRules = rules,
                    lastRefreshedAt = System.currentTimeMillis(),
                    bannerMessage = when {
                        sessionExpired -> "Session dropped by router. Tap Reconnect or check if PC admin page is open."
                        errors.isNotEmpty() && !silent -> errors.first()
                        else -> if (devicesRes is RouterResult.Success && it.bannerIsError &&
                            it.bannerMessage?.contains("Session", ignoreCase = true) == true
                        ) null else it.bannerMessage
                    },
                    bannerIsError = when {
                        sessionExpired -> true
                        errors.isNotEmpty() && !silent -> true
                        else -> if (devicesRes is RouterResult.Success && it.bannerIsError &&
                            it.bannerMessage?.contains("Session", ignoreCase = true) == true
                        ) false else it.bannerIsError
                    }
                )
            }

            if (sessionExpired && activeSessionPassword.isNotEmpty()) {
                reconnectSession(isAuto = true)
            }
        }
    }

    private fun mergeDevicesWithAliasesAndRules(
        rawDevices: List<RouterDevice>,
        aliases: List<DeviceAliasEntity>,
        rules: List<MacFilterRule>,
        localIp: String?,
        pinnedSelfMac: String
    ): List<RouterDevice> {
        val aliasMap = aliases.associateBy { it.mac.uppercase() }
        val ruleMap = rules.associateBy { it.mac.uppercase() }

        return rawDevices.map { d ->
            val mac = d.mac.uppercase()
            val alias = aliasMap[mac]
            val rule = ruleMap[mac]
            val isSelf = (pinnedSelfMac.isNotBlank() && mac == pinnedSelfMac.uppercase()) ||
                (alias?.isSelfDevice == true) ||
                (!localIp.isNullOrBlank() && d.ip == localIp)
            d.copy(
                customName = alias?.customName.orEmpty(),
                isTrusted = (alias?.isTrusted == true) || isSelf,
                isSelfDevice = isSelf,
                isInRouterList = rule != null,
                matchedRuleIndex = rule?.index,
                ruleName = rule?.name.orEmpty(),
                isOnline = true
            )
        }.sortedWith(
            compareByDescending<RouterDevice> { it.isSelfDevice }
                .thenByDescending { it.isTrusted }
                .thenBy { it.displayName.lowercase() }
        )
    }

    /**
     * Builds the complete list of blocked devices so disconnected (offline) devices
     * remain visible with their saved name, last known IP, and MAC for one-tap Unblock.
     */
    private fun buildBlockedDevicesList(
        onlineDevices: List<RouterDevice>,
        aliases: List<DeviceAliasEntity>,
        rules: List<MacFilterRule>,
        mode: FilterMode
    ): List<RouterDevice> {
        val onlineByMac = onlineDevices.associateBy { it.mac.uppercase() }
        val aliasByMac = aliases.associateBy { it.mac.uppercase() }

        return if (mode == FilterMode.BLACK) {
            rules.map { rule ->
                val mac = rule.mac.uppercase()
                val online = onlineByMac[mac]
                if (online != null) {
                    online.copy(
                        isInRouterList = true,
                        matchedRuleIndex = rule.index,
                        ruleName = rule.name,
                        isOnline = true
                    )
                } else {
                    val alias = aliasByMac[mac]
                    RouterDevice(
                        ip = alias?.lastSeenIp?.takeIf { it.isNotBlank() } ?: "Offline",
                        mac = mac,
                        hostName = alias?.lastSeenHost.orEmpty(),
                        customName = alias?.customName.orEmpty(),
                        isTrusted = alias?.isTrusted == true,
                        isSelfDevice = alias?.isSelfDevice == true,
                        isInRouterList = true,
                        matchedRuleIndex = rule.index,
                        lastSeenAt = alias?.lastSeenAt ?: 0L,
                        isOnline = false,
                        ruleName = rule.name
                    )
                }
            }.sortedWith(
                compareByDescending<RouterDevice> { it.isOnline }
                    .thenBy { it.displayName.lowercase() }
            )
        } else {
            // In Whitelist mode, blocked devices are connected devices missing from the router allow-list
            onlineDevices.filter { !it.isInRouterList && !it.isSelfDevice }
        }
    }

    fun saveCustomDeviceName(device: RouterDevice, customName: String) {
        viewModelScope.launch {
            localRepo.saveCustomName(device.mac, customName, device.ip, device.hostName)
            localRepo.logAction("Renamed", "${device.mac} → \"${customName.ifBlank { device.hostName }}\"", true)
            _uiState.update {
                it.copy(
                    bannerMessage = "Saved name for ${device.mac}.",
                    bannerIsError = false
                )
            }
        }
    }

    fun markAsThisDevice(device: RouterDevice) {
        credStore.selfDeviceMac = device.mac
        _uiState.update { it.copy(selfDeviceMac = device.mac) }
        viewModelScope.launch {
            localRepo.setSelfDevice(device.mac, device.ip, device.hostName)
            localRepo.logAction("This Device", "Locked protection for ${device.mac} (${device.displayName}).", true)
            _uiState.update {
                it.copy(
                    bannerMessage = "${device.displayName} is now locked as This Device and can never be blocked.",
                    bannerIsError = false
                )
            }
        }
    }

    fun toggleTrusted(device: RouterDevice) {
        if (device.isSelfDevice && device.isTrusted) {
            _uiState.update {
                it.copy(
                    bannerMessage = "This Device must stay trusted to prevent locking yourself out.",
                    bannerIsError = true
                )
            }
            return
        }
        val next = !device.isTrusted
        viewModelScope.launch {
            localRepo.setTrusted(device.mac, next, device.displayName, device.ip, device.hostName)
            localRepo.logAction(
                if (next) "Trusted" else "Untrusted",
                "${device.displayName} (${device.mac})",
                true
            )
            _uiState.update {
                it.copy(
                    bannerMessage = "${device.displayName} ${if (next) "added to" else "removed from"} Trusted List.",
                    bannerIsError = false
                )
            }
        }
    }

    /**
     * One-click Block / Unblock that adapts safely to Blacklist or Whitelist mode
     * and ALWAYS verifies the change by re-reading the router list.
     */
    fun toggleBlockDevice(device: RouterDevice) {
        val state = _uiState.value
        if (state.isBusy || state.actionOverlay != null) return
        val isWhitelist = state.macFilterState.mode == FilterMode.WHITE

        // Hard safety guard: NEVER block this phone!
        if (device.isSelfDevice) {
            _uiState.update {
                it.copy(
                    bannerMessage = "Blocked! This Device (${device.mac}) is protected so you cannot lose router access.",
                    bannerIsError = true
                )
            }
            return
        }

        val currentlyBlocked = if (isWhitelist) !device.isInRouterList else device.isInRouterList
        val shouldAddRule = if (isWhitelist) currentlyBlocked else !currentlyBlocked
        val overlayTitle = when {
            isWhitelist && shouldAddRule -> "Allowing Device"
            isWhitelist && !shouldAddRule -> "Blocking Device"
            shouldAddRule -> "Blocking Device"
            else -> "Unblocking Device"
        }
        val overlaySubtitle = when {
            isWhitelist && shouldAddRule -> "Adding ${device.displayName} to the router allow-list..."
            shouldAddRule -> "Applying block rule for ${device.displayName}..."
            else -> "Removing block rule for ${device.displayName}..."
        }

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isBusy = true,
                    busyMessage = null,
                    actionOverlay = ActionOverlayState(
                        title = overlayTitle,
                        subtitle = overlaySubtitle,
                        targetMac = device.mac,
                        footnote = "Please wait • Sending one request at a time"
                    )
                )
            }

            val resultMsg: Pair<String, Boolean> = if (shouldAddRule) {
                // Save metadata locally before router kicks device offline so name/IP stay visible
                if (device.isOnline) {
                    localRepo.recordSeen(device.mac, device.ip, device.hostName)
                }
                when (val res = client.addMacFilterRule(device.displayName, device.mac)) {
                    is RouterResult.Success -> {
                        val actionLabel = if (isWhitelist) "Allowed (Whitelist)" else "Blocked"
                        localRepo.logAction(actionLabel, "${device.displayName} (${device.mac}) — verified", true)
                        (res.message.ifBlank { "$actionLabel ${device.displayName}." }) to false
                    }
                    is RouterResult.Error -> {
                        localRepo.logAction("Rule Error", res.message, false)
                        res.message to true
                    }
                }
            } else {
                when (
                    val res = client.deleteMacFilterRuleByMac(
                        mac = device.mac,
                        mode = state.macFilterState.mode,
                        filterEnabled = state.macFilterState.enabled
                    )
                ) {
                    is RouterResult.Success -> {
                        val actionLabel = if (isWhitelist) "Blocked (Removed from Whitelist)" else "Unblocked"
                        localRepo.logAction(actionLabel, "${device.displayName} (${device.mac}) — verified", true)
                        (res.message.ifBlank { "$actionLabel ${device.displayName}." }) to false
                    }
                    is RouterResult.Error -> {
                        localRepo.logAction("Delete Error", res.message, false)
                        res.message to true
                    }
                }
            }

            _uiState.update {
                it.copy(
                    isBusy = false,
                    busyMessage = null,
                    actionOverlay = null,
                    bannerMessage = resultMsg.first,
                    bannerIsError = resultMsg.second
                )
            }
            refreshAllData(silent = true)
        }
    }

    fun addManualMacRule(name: String, mac: String) {
        val state = _uiState.value
        if (state.isBusy || state.actionOverlay != null) return
        val normalized = Gs3101Protocol.normalizeMac(mac)
        if (!Gs3101Protocol.isValidMac(normalized)) {
            _uiState.update {
                it.copy(
                    bannerMessage = "Invalid MAC address. Use format AA:BB:CC:DD:EE:FF.",
                    bannerIsError = true
                )
            }
            return
        }
        if (state.macFilterState.mode == FilterMode.BLACK &&
            state.selfDeviceMac.isNotBlank() &&
            normalized.equals(state.selfDeviceMac, ignoreCase = true)
        ) {
            _uiState.update {
                it.copy(
                    bannerMessage = "Refused: cannot add This Device ($normalized) to the Blacklist.",
                    bannerIsError = true
                )
            }
            return
        }

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isBusy = true,
                    busyMessage = null,
                    actionOverlay = ActionOverlayState(
                        title = "Adding MAC Rule",
                        subtitle = "Saving \"$name\" and verifying on router...",
                        targetMac = normalized
                    )
                )
            }
            when (val res = client.addMacFilterRule(name, normalized)) {
                is RouterResult.Success -> {
                    localRepo.logAction("Add Rule", "$name ($normalized) — verified", true)
                    _uiState.update {
                        val updatedBlocked = buildBlockedDevicesList(
                            onlineDevices = it.devices,
                            aliases = it.aliases,
                            rules = res.data,
                            mode = it.macFilterState.mode
                        )
                        it.copy(
                            isBusy = false,
                            busyMessage = null,
                            actionOverlay = null,
                            macFilterRules = res.data,
                            blockedDevices = updatedBlocked,
                            bannerMessage = res.message,
                            bannerIsError = false
                        )
                    }
                }
                is RouterResult.Error -> {
                    localRepo.logAction("Add Rule Failed", res.message, false)
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            busyMessage = null,
                            actionOverlay = null,
                            bannerMessage = res.message,
                            bannerIsError = true
                        )
                    }
                }
            }
            refreshAllData(silent = true)
        }
    }

    fun deleteMacRule(rule: MacFilterRule) {
        val state = _uiState.value
        if (state.isBusy || state.actionOverlay != null) return
        if (state.macFilterState.mode == FilterMode.WHITE &&
            state.macFilterState.enabled &&
            state.selfDeviceMac.isNotBlank() &&
            rule.mac.equals(state.selfDeviceMac, ignoreCase = true)
        ) {
            _uiState.update {
                it.copy(
                    bannerMessage = "Refused: cannot remove This Device from an active Whitelist.",
                    bannerIsError = true
                )
            }
            return
        }
        val isWhitelist = state.macFilterState.mode == FilterMode.WHITE
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isBusy = true,
                    busyMessage = null,
                    actionOverlay = ActionOverlayState(
                        title = if (isWhitelist) "Removing Rule" else "Unblocking Device",
                        subtitle = "Deleting ${rule.name.ifBlank { "rule" }} and verifying on router...",
                        targetMac = rule.mac
                    )
                )
            }
            when (
                val res = client.deleteMacFilterRuleByMac(
                    mac = rule.mac,
                    mode = state.macFilterState.mode,
                    filterEnabled = state.macFilterState.enabled
                )
            ) {
                is RouterResult.Success -> {
                    localRepo.logAction("Delete Rule", "Removed ${rule.name} (${rule.mac}) — verified", true)
                    _uiState.update {
                        val updatedBlocked = buildBlockedDevicesList(
                            onlineDevices = it.devices,
                            aliases = it.aliases,
                            rules = res.data,
                            mode = it.macFilterState.mode
                        )
                        it.copy(
                            isBusy = false,
                            busyMessage = null,
                            actionOverlay = null,
                            macFilterRules = res.data,
                            blockedDevices = updatedBlocked,
                            bannerMessage = res.message,
                            bannerIsError = false
                        )
                    }
                }
                is RouterResult.Error -> {
                    localRepo.logAction("Delete Rule Failed", res.message, false)
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            busyMessage = null,
                            actionOverlay = null,
                            bannerMessage = res.message,
                            bannerIsError = true
                        )
                    }
                }
            }
            refreshAllData(silent = true)
        }
    }

    fun toggleFilterEnabled(enable: Boolean) {
        val state = _uiState.value
        if (state.isBusy || state.actionOverlay != null) return
        if (enable && state.macFilterState.mode == FilterMode.WHITE) {
            val selfMac = state.selfDeviceMac
            if (selfMac.isBlank() || state.macFilterRules.none { it.mac.equals(selfMac, true) }) {
                _uiState.update {
                    it.copy(
                        bannerMessage = "Safety block: mark This Device and add it to the router list before enabling Whitelist.",
                        bannerIsError = true
                    )
                }
                return
            }
        }

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isBusy = true,
                    busyMessage = null,
                    actionOverlay = ActionOverlayState(
                        title = "Updating MAC Filter",
                        subtitle = "Turning router filter ${if (enable) "ON" else "OFF"}..."
                    )
                )
            }
            when (val res = client.setMacFilterMode(state.macFilterState.mode, enable)) {
                is RouterResult.Success -> {
                    localRepo.logAction("Filter Switch", res.message, true)
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            busyMessage = null,
                            actionOverlay = null,
                            macFilterState = res.data,
                            bannerMessage = res.message,
                            bannerIsError = false
                        )
                    }
                }
                is RouterResult.Error -> {
                    localRepo.logAction("Filter Switch Failed", res.message, false)
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            busyMessage = null,
                            actionOverlay = null,
                            bannerMessage = res.message,
                            bannerIsError = true
                        )
                    }
                }
            }
        }
    }

    /**
     * Safe Whitelist setup matching the exact protocol sequence:
     * 1. Set ListType_Flag=White with filter OFF (Mac_Flag=2, EnMacFilter_Flag=0, Actionflag=Mod).
     * 2. Add this phone & every trusted MAC to the router list.
     * 3. Verify every trusted MAC is present.
     * 4. Turn Whitelist filter ON.
     */
    fun enableSafeWhitelistMode() {
        val state = _uiState.value
        if (state.isBusy || state.actionOverlay != null) return
        val selfDevice = state.devices.firstOrNull { it.isSelfDevice }
        val trustedMacs = state.aliases.filter { it.isTrusted || it.isSelfDevice }.toMutableList()

        if (selfDevice != null && trustedMacs.none { it.mac.equals(selfDevice.mac, true) }) {
            trustedMacs.add(
                DeviceAliasEntity(
                    mac = selfDevice.mac,
                    customName = selfDevice.displayName,
                    isTrusted = true,
                    isSelfDevice = true
                )
            )
        }

        if (selfDevice == null && state.selfDeviceMac.isBlank()) {
            _uiState.update {
                it.copy(
                    bannerMessage = "Safety check: first mark your phone as \"This Device\" in the Devices tab so you don't lock yourself out.",
                    bannerIsError = true
                )
            }
            return
        }

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isBusy = true,
                    busyMessage = null,
                    actionOverlay = ActionOverlayState(
                        title = "Enabling Whitelist",
                        subtitle = "Step 1 of 3 • Switching to Whitelist with filter OFF..."
                    )
                )
            }
            val step1 = client.setMacFilterMode(FilterMode.WHITE, enableFilter = false)
            if (step1 is RouterResult.Error) {
                localRepo.logAction("Whitelist Failed", step1.message, false)
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        busyMessage = null,
                        actionOverlay = null,
                        bannerMessage = step1.message,
                        bannerIsError = true
                    )
                }
                return@launch
            }

            _uiState.update {
                it.copy(
                    actionOverlay = ActionOverlayState(
                        title = "Enabling Whitelist",
                        subtitle = "Step 2 of 3 • Adding This Device & trusted MACs..."
                    )
                )
            }
            var addedCount = 0
            for (trusted in trustedMacs.take(Gs3101Protocol.MAX_MAC_RULES)) {
                val res = client.addMacFilterRule(
                    name = trusted.customName.ifBlank { trusted.lastSeenHost.ifBlank { "Trusted" } },
                    mac = trusted.mac
                )
                if (res is RouterResult.Success) {
                    addedCount++
                } else if (res is RouterResult.Error) {
                    localRepo.logAction("Whitelist Add Failed", res.message, false)
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            busyMessage = null,
                            actionOverlay = null,
                            bannerMessage = "Stopped before enabling Whitelist because ${trusted.mac} failed: ${res.message}",
                            bannerIsError = true
                        )
                    }
                    refreshAllData(silent = true)
                    return@launch
                }
            }

            _uiState.update {
                it.copy(
                    actionOverlay = ActionOverlayState(
                        title = "Enabling Whitelist",
                        subtitle = "Step 3 of 3 • Turning Whitelist filter ON..."
                    )
                )
            }
            val step3 = client.setMacFilterMode(FilterMode.WHITE, enableFilter = true)
            when (step3) {
                is RouterResult.Success -> {
                    localRepo.logAction("Whitelist ON", "Verified $addedCount trusted MAC(s) active in Whitelist.", true)
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            busyMessage = null,
                            actionOverlay = null,
                            macFilterState = step3.data,
                            bannerMessage = "Whitelist mode is now ON with $addedCount trusted device(s) verified.",
                            bannerIsError = false
                        )
                    }
                }
                is RouterResult.Error -> {
                    localRepo.logAction("Whitelist ON Failed", step3.message, false)
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            busyMessage = null,
                            actionOverlay = null,
                            bannerMessage = step3.message,
                            bannerIsError = true
                        )
                    }
                }
            }
            refreshAllData(silent = true)
        }
    }

    fun switchToBlacklistMode() {
        if (_uiState.value.isBusy || _uiState.value.actionOverlay != null) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isBusy = true,
                    busyMessage = null,
                    actionOverlay = ActionOverlayState(
                        title = "Switching Mode",
                        subtitle = "Changing router to Blacklist mode..."
                    )
                )
            }
            when (val res = client.setMacFilterMode(FilterMode.BLACK, enableFilter = true)) {
                is RouterResult.Success -> {
                    localRepo.logAction("Blacklist ON", res.message, true)
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            busyMessage = null,
                            actionOverlay = null,
                            macFilterState = res.data,
                            bannerMessage = "Switched to Blacklist mode (filter ON). Check your rules list to confirm.",
                            bannerIsError = false
                        )
                    }
                }
                is RouterResult.Error -> {
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            busyMessage = null,
                            actionOverlay = null,
                            bannerMessage = res.message,
                            bannerIsError = true
                        )
                    }
                }
            }
            refreshAllData(silent = true)
        }
    }

    fun blockAllUnknownDevices() {
        val state = _uiState.value
        if (state.isBusy || state.actionOverlay != null) return
        if (state.macFilterState.mode == FilterMode.WHITE) {
            _uiState.update {
                it.copy(
                    bannerMessage = "You're already in Whitelist mode — all unlisted unknown devices are blocked automatically.",
                    bannerIsError = false
                )
            }
            return
        }

        val unknowns = state.devices.filter {
            !it.isSelfDevice && !it.isTrusted && !it.isInRouterList
        }
        if (unknowns.isEmpty()) {
            _uiState.update {
                it.copy(
                    bannerMessage = "No unblocked unknown devices found on the network.",
                    bannerIsError = false
                )
            }
            return
        }

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isBusy = true,
                    busyMessage = null,
                    actionOverlay = ActionOverlayState(
                        title = "Blocking Unknown Devices",
                        subtitle = "Preparing to block ${unknowns.size} device(s)..."
                    )
                )
            }
            var blocked = 0
            var failed = 0
            for ((idx, u) in unknowns.withIndex()) {
                if (state.macFilterRules.size + blocked >= Gs3101Protocol.MAX_MAC_RULES) break
                _uiState.update {
                    it.copy(
                        actionOverlay = ActionOverlayState(
                            title = "Blocking Unknown (${idx + 1}/${unknowns.size})",
                            subtitle = "Blocking ${u.displayName}...",
                            targetMac = u.mac
                        )
                    )
                }
                val res = client.addMacFilterRule(u.displayName, u.mac)
                if (res is RouterResult.Success) {
                    blocked++
                } else {
                    failed++
                }
            }
            localRepo.logAction(
                "Block All Unknown",
                "Verified $blocked blocked, $failed failed.",
                failed == 0
            )
            _uiState.update {
                it.copy(
                    isBusy = false,
                    busyMessage = null,
                    actionOverlay = null,
                    bannerMessage = "Blocked $blocked unknown device(s)${if (failed > 0) " ($failed failed)" else ""}.",
                    bannerIsError = failed > 0
                )
            }
            refreshAllData(silent = true)
        }
    }

    fun loadWifiConfig() {
        viewModelScope.launch {
            _uiState.update { it.copy(wifiProgressMessage = "Reading net-wlan.asp...", wifiStatusMessage = null) }
            when (val res = client.fetchWifiConfig()) {
                is RouterResult.Success -> {
                    _uiState.update {
                        it.copy(
                            wifiConfig = res.data,
                            wifiProgressMessage = null,
                            wifiStatusMessage = if (res.data.ssid.isBlank()) {
                                "Page loaded, but SSID could not be auto-parsed. You can still type the new SSID & password."
                            } else {
                                "Loaded current 2.4G WiFi settings."
                            },
                            wifiStatusIsError = false
                        )
                    }
                }
                is RouterResult.Error -> {
                    _uiState.update {
                        it.copy(
                            wifiProgressMessage = null,
                            wifiStatusMessage = res.message,
                            wifiStatusIsError = true
                        )
                    }
                }
            }
        }
    }

    fun saveWifiSettings(newSsid: String, newPassword: String) {
        val cleanSsid = newSsid.trim()
        if (cleanSsid.isBlank() || cleanSsid.length > 32) {
            _uiState.update {
                it.copy(
                    wifiStatusMessage = "WiFi SSID must be 1 to 32 characters.",
                    wifiStatusIsError = true
                )
            }
            return
        }
        if (newPassword.length < 8 || newPassword.length > 63) {
            _uiState.update {
                it.copy(
                    wifiStatusMessage = "WiFi WPA password must be 8 to 63 characters.",
                    wifiStatusIsError = true
                )
            }
            return
        }

        val state = _uiState.value
        if (state.isBusy || state.actionOverlay != null) return
        val useWebView = state.preferWebViewWifi

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isBusy = true,
                    wifiStatusMessage = null,
                    wifiProgressMessage = null,
                    actionOverlay = ActionOverlayState(
                        title = "Updating 2.4G WiFi",
                        subtitle = if (useWebView) "Applying \"$cleanSsid\" via router WebView..." else "Submitting \"$cleanSsid\" to router...",
                        footnote = "Please wait • Your WiFi may reconnect briefly"
                    )
                )
            }

            if (useWebView) {
                val url = state.routerUrl
                val user = state.username
                val pass = activeSessionPassword.ifEmpty { credStore.getSavedPassword() }
                if (pass.isEmpty()) {
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            actionOverlay = null,
                            wifiProgressMessage = null,
                            wifiStatusMessage = "Router password is needed for WebView WiFi automation. Sign out and sign in again.",
                            wifiStatusIsError = true
                        )
                    }
                    return@launch
                }

                // Match exact spec: log app out first, run headless WebView flow, then log app back in
                client.logout()
                val wvRes = webViewAutomator.updateWifiViaWebView(
                    baseUrl = url,
                    username = user,
                    password = pass,
                    newSsid = cleanSsid,
                    newPassword = newPassword,
                    onProgress = { msg ->
                        _uiState.update {
                            it.copy(
                                actionOverlay = ActionOverlayState(
                                    title = "Updating 2.4G WiFi",
                                    subtitle = msg,
                                    footnote = "Please wait • Do not close the app"
                                )
                            )
                        }
                    }
                )

                // Re-authenticate app HTTP session silently after WebView finishes
                _uiState.update {
                    it.copy(
                        actionOverlay = ActionOverlayState(
                            title = "Reconnecting Session",
                            subtitle = "Restoring router dashboard connection..."
                        )
                    )
                }
                client.login(url, user, pass)

                when (wvRes) {
                    is RouterResult.Success -> {
                        localRepo.logAction("WiFi 2.4G", wvRes.message, true)
                        _uiState.update {
                            it.copy(
                                isBusy = false,
                                actionOverlay = null,
                                wifiProgressMessage = null,
                                wifiConfig = wvRes.data,
                                wifiStatusMessage = wvRes.message,
                                wifiStatusIsError = false
                            )
                        }
                    }
                    is RouterResult.Error -> {
                        localRepo.logAction("WiFi 2.4G Failed", wvRes.message, false)
                        _uiState.update {
                            it.copy(
                                isBusy = false,
                                actionOverlay = null,
                                wifiProgressMessage = null,
                                wifiStatusMessage = wvRes.message,
                                wifiStatusIsError = true
                            )
                        }
                    }
                }
            } else {
                when (val httpRes = client.saveWifiConfigHttp(cleanSsid, newPassword)) {
                    is RouterResult.Success -> {
                        localRepo.logAction("WiFi 2.4G (HTTP)", httpRes.message, true)
                        _uiState.update {
                            it.copy(
                                isBusy = false,
                                actionOverlay = null,
                                wifiProgressMessage = null,
                                wifiConfig = httpRes.data,
                                wifiStatusMessage = httpRes.message,
                                wifiStatusIsError = false
                            )
                        }
                    }
                    is RouterResult.Error -> {
                        localRepo.logAction("WiFi 2.4G Failed", httpRes.message, false)
                        _uiState.update {
                            it.copy(
                                isBusy = false,
                                actionOverlay = null,
                                wifiProgressMessage = null,
                                wifiStatusMessage = httpRes.message,
                                wifiStatusIsError = true
                            )
                        }
                    }
                }
            }
        }
    }

    fun loadAdvancedPages() {
        viewModelScope.launch {
            when (val res = client.fetchUrlFilterState()) {
                is RouterResult.Success -> _uiState.update { it.copy(urlFilterState = res.data) }
                is RouterResult.Error -> _uiState.update {
                    it.copy(bannerMessage = res.message, bannerIsError = true)
                }
            }
            when (val res = client.fetchAdminAccountForm()) {
                is RouterResult.Success -> _uiState.update { it.copy(adminCurrentUser = res.data.currentUsername) }
                is RouterResult.Error -> Unit
            }
        }
    }

    fun saveAdminPassword(oldUser: String, newUser: String, oldPass: String, newPass: String, confirmPass: String) {
        if (_uiState.value.isBusy || _uiState.value.actionOverlay != null) return
        if (newPass.isBlank() || newPass != confirmPass) {
            _uiState.update {
                it.copy(
                    adminStatusMessage = "New passwords do not match.",
                    adminStatusIsError = true
                )
            }
            return
        }
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isBusy = true,
                    busyMessage = null,
                    actionOverlay = ActionOverlayState(
                        title = "Updating Admin Account",
                        subtitle = "Submitting new credentials to router..."
                    )
                )
            }
            when (val res = client.saveAdminAccount(oldUser, newUser, oldPass, newPass)) {
                is RouterResult.Success -> {
                    localRepo.logAction("Admin Account", "Submitted mag-account.asp change for $newUser", true)
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            busyMessage = null,
                            actionOverlay = null,
                            adminStatusMessage = res.data,
                            adminStatusIsError = false
                        )
                    }
                }
                is RouterResult.Error -> {
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            busyMessage = null,
                            actionOverlay = null,
                            adminStatusMessage = res.message,
                            adminStatusIsError = true
                        )
                    }
                }
            }
        }
    }

    fun addWebsiteBlock(domain: String) {
        if (_uiState.value.isBusy || _uiState.value.actionOverlay != null) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isBusy = true,
                    busyMessage = null,
                    actionOverlay = ActionOverlayState(
                        title = "Blocking Website",
                        subtitle = "Adding $domain to router URL filter..."
                    )
                )
            }
            when (val res = client.addUrlFilterRule(domain)) {
                is RouterResult.Success -> {
                    localRepo.logAction("Website Block", "Added domain $domain to sec-urlfilter.asp", true)
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            busyMessage = null,
                            actionOverlay = null,
                            urlFilterState = res.data,
                            bannerMessage = "Website block submitted for $domain.",
                            bannerIsError = false
                        )
                    }
                }
                is RouterResult.Error -> {
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            busyMessage = null,
                            actionOverlay = null,
                            bannerMessage = res.message,
                            bannerIsError = true
                        )
                    }
                }
            }
        }
    }

    fun clearLogs() {
        viewModelScope.launch {
            localRepo.clearLogs()
        }
    }

    override fun onCleared() {
        autoRefreshJob?.cancel()
        detectJob?.cancel()
        lockoutJob?.cancel()
        super.onCleared()
    }
}
