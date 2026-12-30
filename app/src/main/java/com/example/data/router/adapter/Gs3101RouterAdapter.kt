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
import com.example.data.router.EconetPortalSignature
import com.example.data.router.Gs3101Client
import com.example.data.router.RouterDashboardSnapshot
import com.example.data.router.RouterDetectResult

/**
 * Native adapter wrapping the verified [Gs3101Client] with zero behavior changes.
 */
class Gs3101RouterAdapter(
    private val client: Gs3101Client = Gs3101Client()
) : RouterAdapter {

    override val descriptor: RouterAdapterDescriptor = RouterAdapterRegistry.gs3101Descriptor

    override val isAuthenticated: Boolean
        get() = client.isAuthenticated

    override val lastDevicesDebug: String
        get() = client.lastDevicesDebug

    override fun setAuthenticatedSession(rawBaseUrl: String, token: String, cookies: Map<String, String>) {
        client.setAuthenticatedSession(rawBaseUrl, token, cookies)
    }

    override suspend fun detectRouter(candidateUrls: List<String>, gatewayIp: String?): RouterDetectResult? {
        return client.detectRouter(candidateUrls = candidateUrls, gatewayIp = gatewayIp)
    }

    override suspend fun login(rawBaseUrl: String, username: String, password: String): LoginResult {
        return client.login(rawBaseUrl, username, password)
    }

    override suspend fun logout(): RouterResult<Unit> = client.logout()

    override suspend fun verifyPortalSignature(): EconetPortalSignature? {
        return client.verifyEconetPortalSignature()
    }

    override suspend fun fetchDevices(): RouterResult<List<RouterDevice>> = client.fetchDevices()

    override suspend fun fetchDashboardSnapshot(): RouterDashboardSnapshot = client.fetchDashboardSnapshot()

    override suspend fun addMacFilterRule(name: String, mac: String): RouterResult<List<MacFilterRule>> {
        return client.addMacFilterRule(name, mac)
    }

    override suspend fun deleteMacFilterRuleByMac(
        mac: String,
        mode: FilterMode,
        filterEnabled: Boolean
    ): RouterResult<List<MacFilterRule>> {
        return client.deleteMacFilterRuleByMac(mac, mode, filterEnabled)
    }

    override suspend fun setMacFilterMode(
        targetMode: FilterMode,
        enableFilter: Boolean
    ): RouterResult<MacFilterState> {
        return client.setMacFilterMode(targetMode, enableFilter)
    }

    override suspend fun fetchWifiConfig(): RouterResult<WifiConfig> = client.fetchWifiConfig()

    override suspend fun saveWifiConfigHttp(newSsid: String, newPassword: String): RouterResult<WifiConfig> {
        return client.saveWifiConfigHttp(newSsid, newPassword)
    }

    override suspend fun fetchAdminAccountForm(): RouterResult<AdminAccountForm> {
        return client.fetchAdminAccountForm()
    }

    override suspend fun saveAdminAccount(
        oldUsername: String,
        newUsername: String,
        oldPassword: String,
        newPassword: String
    ): RouterResult<String> {
        return client.saveAdminAccount(oldUsername, newUsername, oldPassword, newPassword)
    }

    override suspend fun fetchUrlFilterState(): RouterResult<UrlFilterState> {
        return client.fetchUrlFilterState()
    }

    override suspend fun addUrlFilterRule(domainUrl: String): RouterResult<UrlFilterState> {
        return client.addUrlFilterRule(domainUrl)
    }
}
