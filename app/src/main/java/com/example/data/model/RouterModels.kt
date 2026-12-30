package com.example.data.model

enum class AppTab(val label: String) {
    DEVICES("Devices"),
    RULES("Rules"),
    WIFI("WiFi 2.4G"),
    MORE("More")
}

enum class FilterMode(val routerValue: String, val filterModeParam: String, val displayLabel: String) {
    BLACK("Black", "0", "Blacklist (Block listed)"),
    WHITE("White", "1", "Whitelist (Allow only listed)");

    companion object {
        fun fromRouterValue(value: String): FilterMode {
            return if (value.equals("White", ignoreCase = true)) WHITE else BLACK
        }
    }
}

enum class DeviceFilterChip(val label: String) {
    ALL("All"),
    TRUSTED("Trusted"),
    BLOCKED("Blocked"),
    UNKNOWN("Unknown")
}

data class RouterDevice(
    val ip: String,
    val mac: String,
    val hostName: String,
    val customName: String = "",
    val isTrusted: Boolean = false,
    val isSelfDevice: Boolean = false,
    val isInRouterList: Boolean = false,
    val matchedRuleIndex: Int? = null,
    val lastSeenAt: Long = System.currentTimeMillis(),
    val isOnline: Boolean = true,
    val ruleName: String = ""
) {
    val displayName: String
        get() = customName.ifBlank {
            hostName.ifBlank {
                ruleName.ifBlank { "Unnamed Device" }
            }
        }
}

data class MacFilterRule(
    val index: Int,
    val domain: String,
    val name: String,
    val mac: String,
    val enabled: Boolean
)

data class MacFilterState(
    val enabled: Boolean = false,
    val mode: FilterMode = FilterMode.BLACK
)

data class WifiConfig(
    val ssid: String = "",
    val password: String = "",
    val rawFields: List<Pair<String, String>> = emptyList(),
    val loadedAt: Long = 0L
)

data class UrlFilterRule(
    val index: Int,
    val url: String,
    val domain: String = ""
)

data class UrlFilterState(
    val enabled: Boolean = false,
    val mode: String = "0",
    val rules: List<UrlFilterRule> = emptyList(),
    val rawFields: List<Pair<String, String>> = emptyList()
)

data class AdminAccountForm(
    val currentUsername: String = "",
    val rawFields: List<Pair<String, String>> = emptyList()
)

sealed class LoginResult {
    data class Success(val token: String, val privilege: String) : LoginResult()
    data class Locked(val message: String) : LoginResult()
    data class AlreadyLoggedIn(val message: String) : LoginResult()
    data class WrongPassword(val message: String) : LoginResult()
    data class NetworkError(val message: String) : LoginResult()
}

sealed class RouterResult<out T> {
    data class Success<T>(val data: T, val message: String = "") : RouterResult<T>()
    data class Error(val message: String) : RouterResult<Nothing>()
}
