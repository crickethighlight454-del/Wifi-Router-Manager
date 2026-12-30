package com.example.data.router

import com.example.data.model.FilterMode
import com.example.data.model.MacFilterRule
import com.example.data.model.MacFilterState
import com.example.data.model.RouterDevice
import com.example.data.model.UrlFilterRule
import com.example.data.model.UrlFilterState
import com.example.data.model.WifiConfig
import java.security.MessageDigest
import java.util.zip.CRC32

/**
 * Post-login Stage 2 firmware family signature captured from /cgi-bin/content.asp
 * and /cgi-bin/sta-device.asp.
 */
data class EconetPortalSignature(
    val isCompatible: Boolean,
    val detectedModel: String = "",
    val matchedTabs: List<String> = emptyList(),
    val hasRefreshEndpoint: Boolean = false,
    val hasDeviceEndpoint: Boolean = false
)

/**
 * Pure protocol helper for GS3101 XPON router (HW V2.0, SW V2.5.3).
 * Contains MD5 auth hashing, CRC32 EBOOVALUE checksum calculation,
 * and regex parsers for all router ASP/CGI pages.
 */
object Gs3101Protocol {

    const val MAX_MAC_RULES = 40
    const val MAX_RULE_NAME_LENGTH = 31

    fun md5Lowercase(input: String): String {
        val digest = MessageDigest.getInstance("MD5")
        val bytes = digest.digest(input.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    /**
     * Computes EBOOVALUE cookie: hex (no zero padding) of CRC32 of
     * name + value of all form fields joined in exact form order.
     */
    fun computeEbooValue(fields: List<Pair<String, String>>): String {
        val combined = buildString {
            for ((name, value) in fields) {
                append(name)
                append(value)
            }
        }
        val crc = CRC32()
        crc.update(combined.toByteArray(Charsets.UTF_8))
        return java.lang.Long.toHexString(crc.value)
    }

    fun normalizeBaseUrl(rawUrl: String): String {
        val trimmed = rawUrl.trim().trimEnd('/')
        if (trimmed.isEmpty()) return "http://192.168.100.1"
        return if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            trimmed
        } else {
            "http://$trimmed"
        }
    }

    fun normalizeMac(raw: String): String {
        val cleaned = raw.trim()
            .replace("-", ":")
            .replace(".", ":")
            .uppercase()
        val hexOnly = cleaned.filter { it in '0'..'9' || it in 'A'..'F' }
        return if (hexOnly.length == 12) {
            hexOnly.chunked(2).joinToString(":")
        } else {
            cleaned
        }
    }

    fun isValidMac(raw: String): Boolean {
        val normalized = normalizeMac(raw)
        return Regex("^([0-9A-F]{2}:){5}[0-9A-F]{2}$").matches(normalized)
    }

    fun sanitizeRuleName(raw: String, fallbackMac: String = "Device"): String {
        val cleaned = raw.trim()
            .replace(Regex("[^a-zA-Z0-9_\\- ]"), "")
            .replace(Regex("\\s+"), "_")
            .ifBlank {
                "DEV_${fallbackMac.replace(":", "").takeLast(6)}"
            }
        return cleaned.take(MAX_RULE_NAME_LENGTH)
    }

    /**
     * Parses the dynamic login challenge `var rand = "NNNN";` from /cgi-bin/index2.asp.
     * Strips JS/HTML comments first so commented-out template values are never picked,
     * prioritizes exact `var rand = ...` declarations with word boundaries, and handles
     * both quoted and unquoted values.
     */
    fun parseLoginRand(html: String): String? {
        val withoutComments = html
            .replace(Regex("""<!--[\s\S]*?-->"""), " ")
            .replace(Regex("""/\*[\s\S]*?\*/"""), " ")
            .replace(Regex("""//[^\r\n]*"""), " ")

        val exactVarQuoted = Regex("""\bvar\s+rand\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
        exactVarQuoted.find(withoutComments)?.groupValues?.get(1)?.trim()
            ?.takeIf { it.isNotEmpty() }?.let { return it }

        val exactVarUnquoted = Regex("""\bvar\s+rand\s*=\s*([0-9a-zA-Z]+)""", RegexOption.IGNORE_CASE)
        exactVarUnquoted.find(withoutComments)?.groupValues?.get(1)?.trim()
            ?.takeIf { it.isNotEmpty() }?.let { return it }

        val assignQuoted = Regex("""\brand\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
        assignQuoted.find(withoutComments)?.groupValues?.get(1)?.trim()
            ?.takeIf { it.isNotEmpty() }?.let { return it }

        val assignUnquoted = Regex("""\brand\s*=\s*([0-9a-zA-Z]+)""", RegexOption.IGNORE_CASE)
        return assignUnquoted.find(withoutComments)?.groupValues?.get(1)?.trim()
            ?.takeIf { it.isNotEmpty() }
    }

    /**
     * Returns true only when ecntToken is non-empty and not an all-zero placeholder
     * (GS3101 returns "00000000000000000000000000000000" when login fails).
     */
    fun isValidEcntToken(token: String?): Boolean {
        if (token.isNullOrBlank()) return false
        return token.any { it != '0' && !it.isWhitespace() }
    }

    /**
     * Parses a semicolon-separated Cookie header string (e.g. from WebView CookieManager).
     */
    fun parseCookieHeaderString(cookieHeader: String?): Map<String, String> {
        if (cookieHeader.isNullOrBlank()) return emptyMap()
        val map = LinkedHashMap<String, String>()
        for (segment in cookieHeader.split(';')) {
            val pair = parseSetCookiePair(segment) ?: continue
            map[pair.first] = pair.second
        }
        return map
    }

    /**
     * Extracts safe non-sensitive hints from index2.asp (never includes passwords).
     */
    fun extractLoginDebugHint(html: String): String {
        val hashLine = Regex("""(?:hex_md5|md5)\s*\([^)]{0,60}\)""", RegexOption.IGNORE_CASE)
            .find(html)?.value?.replace(Regex("""\s+"""), " ")
        val loginTypeOpt = Regex("""logintype["']?\s*(?:value=|:\s*)["']?([a-zA-Z0-9_]+)""", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.get(1)
        val parts = mutableListOf<String>()
        if (!hashLine.isNullOrBlank()) parts.add("jsHash=$hashLine")
        if (!loginTypeOpt.isNullOrBlank()) parts.add("jsType=$loginTypeOpt")
        return parts.joinToString(", ")
    }

    /**
     * Extracts name=value from a Set-Cookie header line.
     */
    fun parseSetCookiePair(headerValue: String): Pair<String, String>? {
        val firstPart = headerValue.substringBefore(';').trim()
        val eqIdx = firstPart.indexOf('=')
        if (eqIdx <= 0) return null
        val name = firstPart.substring(0, eqIdx).trim()
        val value = firstPart.substring(eqIdx + 1).trim()
        return if (name.isNotEmpty()) name to value else null
    }

    /**
     * Builds exact login POST form fields preserving any default hidden input values
     * from index2.asp while matching the GS3101 spec order.
     */
    fun buildLoginFields(
        username: String,
        passwordHash: String,
        pageFields: List<Pair<String, String>> = emptyList()
    ): List<Pair<String, String>> {
        val defaults = pageFields.associate { it.first to it.second }
        return listOf(
            "Username" to username,
            "Logoff" to (defaults["Logoff"] ?: "0"),
            "hLoginTimes" to (defaults["hLoginTimes"] ?: "0"),
            "hLoginTimes_Zero" to (defaults["hLoginTimes_Zero"] ?: "0"),
            "value_one" to (defaults["value_one"] ?: "1"),
            "Password1" to "",
            "Password2" to "",
            "logintype" to (defaults["logintype"]?.takeIf { it.isNotBlank() } ?: "usr"),
            "LoginFailTime" to (defaults["LoginFailTime"] ?: "0"),
            "hLoginFailTime" to (defaults["hLoginFailTime"] ?: "0"),
            "Password" to passwordHash
        )
    }

    /**
     * Stage 1 (Pre-Login) signature for the GS3101 / Econet XPON OEM firmware family.
     * Matches sibling OEM routers sharing /cgi-bin/index2.asp even when the model text
     * is NOT "GS3101".
     */
    fun isEconetFamilyLoginPage(
        html: String,
        inputNames: List<String> = emptyList(),
        path: String = ""
    ): Boolean {
        if (html.isBlank() && inputNames.isEmpty()) return false
        if (html.isNotBlank() && parseLoginRand(html) != null) return true

        val lower = html.lowercase()
        val inputSet = inputNames.map { it.lowercase() }.toSet()

        val strongMarkers = listOf(
            "hlogintimes",
            "hlogintimes_zero",
            "hloginfailtime",
            "loginfailtime",
            "value_one",
            "ecnttoken",
            "eboovalue",
            "check_auth.json"
        )
        val strongHits = strongMarkers.count { marker ->
            lower.contains(marker) || marker in inputSet
        }
        if (strongHits >= 2) return true

        val generalMarkers = listOf(
            "dologin",
            "logintype",
            "password1",
            "password2",
            "btnsubmit",
            "username",
            "password",
            "gs3101"
        )
        val generalHits = generalMarkers.count { marker ->
            lower.contains(marker) || marker in inputSet
        }
        val hasIndex2Path = path.contains("index2.asp", ignoreCase = true) ||
            lower.contains("/cgi-bin/index2.asp")

        return (strongHits >= 1 && generalHits >= 2) ||
            (lower.contains("check_auth.json") && lower.contains("dologin")) ||
            (hasIndex2Path && generalHits >= 3) ||
            (lower.contains("dologin") && lower.contains("logintype") && lower.contains("username"))
    }

    fun isGs3101LoginPage(html: String): Boolean = isEconetFamilyLoginPage(html)

    /**
     * Stage 2 (Post-Login) signature check against /cgi-bin/content.asp and /cgi-bin/sta-device.asp.
     * Verifies the expected Econet/XPON navigation tabs (Status, Wan, Security, APP, Manage, Diagnosis)
     * and extracts the actual router model string (e.g., GS3101 or sibling OEM model).
     */
    fun parseEconetPortalSignature(
        contentHtml: String,
        deviceHtml: String = ""
    ): EconetPortalSignature {
        val combined = "$contentHtml\n$deviceHtml"
        val lowerContent = contentHtml.lowercase()

        val expectedTabs = listOf("Status", "Wan", "Security", "APP", "Manage", "Diagnosis")
        val matchedTabs = expectedTabs.filter { tab ->
            Regex("""\b${Regex.escape(tab)}\b""", RegexOption.IGNORE_CASE).containsMatchIn(contentHtml)
        }

        val hasRefreshLink = lowerContent.contains("/cgi-bin/refresh.asp") || lowerContent.contains("refresh.asp")
        val hasStaDeviceLink = lowerContent.contains("/cgi-bin/sta-device.asp") || lowerContent.contains("sta-device.asp")
        val hasContentStructure = hasRefreshLink || hasStaDeviceLink

        val detectedModel = extractEconetModel(combined)
        val isCompatible = (matchedTabs.size >= 4 && hasContentStructure) ||
            (hasRefreshLink && hasStaDeviceLink) ||
            (matchedTabs.size >= 5)

        return EconetPortalSignature(
            isCompatible = isCompatible,
            detectedModel = detectedModel,
            matchedTabs = matchedTabs,
            hasRefreshEndpoint = hasRefreshLink,
            hasDeviceEndpoint = hasStaDeviceLink
        )
    }

    fun extractEconetModel(html: String): String {
        val patterns = listOf(
            Regex("""Device\s*Model\s*:?\s*</t[dh]>\s*<td[^>]*>\s*([A-Za-z0-9._\-]{2,32})""", RegexOption.IGNORE_CASE),
            Regex("""Model\s*:\s*([A-Za-z0-9._\-]{2,32})""", RegexOption.IGNORE_CASE)
        )
        for (p in patterns) {
            val found = p.find(html)?.groupValues?.getOrNull(1)?.trim()
            if (!found.isNullOrBlank()) return found
        }
        return ""
    }

    fun buildCandidateUrls(
        gatewayIp: String?,
        localIp: String?,
        savedUrl: String?,
        commonHosts: List<String> = listOf(
            "192.168.100.1",
            "192.168.1.1",
            "192.168.0.1",
            "192.168.18.1",
            "192.168.2.1",
            "192.168.10.1",
            "10.0.0.1"
        )
    ): List<String> {
        val ordered = LinkedHashSet<String>()
        if (!gatewayIp.isNullOrBlank()) {
            ordered.add(normalizeBaseUrl(gatewayIp))
        }
        if (!localIp.isNullOrBlank()) {
            val parts = localIp.split(".")
            if (parts.size == 4) {
                ordered.add(normalizeBaseUrl("${parts[0]}.${parts[1]}.${parts[2]}.1"))
            }
        }
        if (!savedUrl.isNullOrBlank()) {
            ordered.add(normalizeBaseUrl(savedUrl))
        }
        commonHosts.forEach { ordered.add(normalizeBaseUrl(it)) }
        return ordered.toList()
    }

    /**
     * Detects when a GS3101 CGI/ASP endpoint returned a login redirect or login page
     * instead of the real authenticated page (common when session cookie is invalid/expired).
     */
    fun isUnauthenticatedPage(html: String): Boolean {
        if (html.isBlank()) return true
        val lower = html.lowercase()
        val hasLoginRedirect = (lower.contains("index2.asp") || lower.contains("login.asp") || lower.contains("login.cgi")) &&
            (lower.contains("location.href") || lower.contains("location.replace") || lower.contains("location=") ||
                lower.contains("meta http-equiv=\"refresh\"") || html.length < 1200)
        if (hasLoginRedirect) return true
        if (lower.contains("check_auth.json") && lower.contains("dologin")) return true
        if (lower.contains("please login") || lower.contains("not logged in") || lower.contains("session timeout")) return true
        return false
    }

    /**
     * Parses /cgi-bin/sta-user.asp handling ALL common GS3101 / Econet / XPON formats:
     * 1. Spec format: `var aryInfoTemp = "...";` followed by `var PortIp|PortMac|PortHostName = aryInfoTemp.split(',');`
     *    (supports comments/newlines between lines and merges multiple blocks for LAN/2.4G/5G/88+ devices).
     * 2. Direct string `.split(',')` assignments.
     * 3. JS `new Array(...)` or `[...]` literal arrays.
     * 4. HTML `<tr>` table row fallback containing a MAC address + IPv4 address.
     */
    fun parseConnectedDevices(html: String): List<RouterDevice> {
        val devices = mutableListOf<RouterDevice>()
        val seenMacs = HashSet<String>()

        fun addBatch(ips: List<String>, macs: List<String>, hosts: List<String>) {
            val count = maxOf(ips.size, macs.size, hosts.size)
            for (i in 0 until count) {
                val macRaw = macs.getOrNull(i).orEmpty().trim()
                val ip = ips.getOrNull(i).orEmpty().trim()
                val host = hosts.getOrNull(i).orEmpty().trim()
                if (macRaw.isBlank() || macRaw.equals("N/A", ignoreCase = true)) continue
                val normalizedMac = normalizeMac(macRaw)
                if (!isValidMac(normalizedMac)) continue
                if (!seenMacs.add(normalizedMac)) continue
                devices.add(
                    RouterDevice(
                        ip = ip.ifBlank { "—" },
                        mac = normalizedMac,
                        hostName = if (host.equals("N/A", ignoreCase = true) ||
                            host.equals("Unknown", ignoreCase = true) ||
                            host == "-"
                        ) "" else host
                    )
                )
            }
        }

        // Strategy 1: Relaxed aryInfoTemp -> PortIp|PortMac|PortHostName (supports multiple blocks)
        val aryBlockRegex = Regex(
            """aryInfoTemp\s*=\s*["']([^"']*)["']\s*;(?:(?!aryInfoTemp\s*=)[\s\S]){0,300}?(PortIp|PortMac|PortHostName)\s*=\s*aryInfoTemp\.split\s*\(\s*['"],['"]\s*\)""",
            RegexOption.IGNORE_CASE
        )
        var ips = mutableListOf<String>()
        var macs = mutableListOf<String>()
        var hosts = mutableListOf<String>()

        for (match in aryBlockRegex.findAll(html)) {
            val parts = match.groupValues[1].split(',').map { it.trim() }
            val target = match.groupValues[2]
            when {
                target.equals("PortIp", ignoreCase = true) -> {
                    if (ips.isNotEmpty() && macs.isNotEmpty()) {
                        addBatch(ips, macs, hosts)
                        ips = mutableListOf(); macs = mutableListOf(); hosts = mutableListOf()
                    }
                    ips.addAll(parts)
                }
                target.equals("PortMac", ignoreCase = true) -> macs.addAll(parts)
                target.equals("PortHostName", ignoreCase = true) -> hosts.addAll(parts)
            }
        }
        if (macs.isNotEmpty()) {
            addBatch(ips, macs, hosts)
        }

        // Strategy 2: Direct `.split(',')` assignment
        if (devices.isEmpty()) {
            val lineIps = mutableListOf<String>()
            val lineMacs = mutableListOf<String>()
            val lineHosts = mutableListOf<String>()
            val lineFallback = Regex(
                """(PortIp|PortMac|PortHostName)\s*=\s*["']([^"']*)["']\.split\s*\(\s*['"],['"]\s*\)""",
                RegexOption.IGNORE_CASE
            )
            for (match in lineFallback.findAll(html)) {
                val target = match.groupValues[1]
                val parts = match.groupValues[2].split(',').map { it.trim() }
                when {
                    target.equals("PortIp", ignoreCase = true) -> lineIps.addAll(parts)
                    target.equals("PortMac", ignoreCase = true) -> lineMacs.addAll(parts)
                    target.equals("PortHostName", ignoreCase = true) -> lineHosts.addAll(parts)
                }
            }
            if (lineMacs.isNotEmpty()) addBatch(lineIps, lineMacs, lineHosts)
        }

        // Strategy 3: JS `new Array("...")` or `["..."]` assignments
        if (devices.isEmpty()) {
            val arrRegex = Regex(
                """(PortIp|PortMac|PortHostName|ip|mac|hostname)\s*=\s*(?:new\s+Array\s*\(([^)]*)\)|\[([^\]]*)\])""",
                RegexOption.IGNORE_CASE
            )
            val strRegex = Regex("""["']([^"']*)["']""")
            val aIps = mutableListOf<String>()
            val aMacs = mutableListOf<String>()
            val aHosts = mutableListOf<String>()
            for (m in arrRegex.findAll(html)) {
                val key = m.groupValues[1]
                val body = m.groupValues[2].ifEmpty { m.groupValues[3] }
                val items = strRegex.findAll(body).map { it.groupValues[1].trim() }.toList()
                when {
                    key.equals("PortIp", true) || key.equals("ip", true) -> aIps.addAll(items)
                    key.equals("PortMac", true) || key.equals("mac", true) -> aMacs.addAll(items)
                    key.equals("PortHostName", true) || key.equals("hostname", true) -> aHosts.addAll(items)
                }
            }
            if (aMacs.isNotEmpty()) addBatch(aIps, aMacs, aHosts)
        }

        // Strategy 4: HTML <tr> table row fallback (captures rows with MAC + IPv4)
        if (devices.isEmpty()) {
            val rowRegex = Regex("""<tr\b[^>]*>([\s\S]*?)</tr>""", RegexOption.IGNORE_CASE)
            val cellRegex = Regex("""<td\b[^>]*>([\s\S]*?)</td>""", RegexOption.IGNORE_CASE)
            val macRegex = Regex("""\b([0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}\b""")
            val ipRegex = Regex("""\b(?:\d{1,3}\.){3}\d{1,3}\b""")
            val tagStrip = Regex("""<[^>]+>""")

            for (rowMatch in rowRegex.findAll(html)) {
                val cells = cellRegex.findAll(rowMatch.groupValues[1])
                    .map { it.groupValues[1].replace(tagStrip, " ").replace("&nbsp;", " ").trim() }
                    .filter { it.isNotBlank() }
                    .toList()
                if (cells.isEmpty()) continue
                val macCell = cells.firstOrNull { macRegex.containsMatchIn(it) } ?: continue
                val mac = normalizeMac(macRegex.find(macCell)!!.value)
                if (!isValidMac(mac) || !seenMacs.add(mac)) continue
                val ipCell = cells.firstOrNull { ipRegex.containsMatchIn(it) }
                val ip = ipCell?.let { ipRegex.find(it)?.value } ?: "—"
                val host = cells.firstOrNull {
                    it != macCell && it != ipCell &&
                        !it.equals("DHCP", true) &&
                        !it.equals("Static", true) &&
                        !it.equals("Active", true) &&
                        !it.equals("Online", true) &&
                        !it.equals("LAN", true) &&
                        !it.equals("WLAN", true) &&
                        it.length <= 40
                }.orEmpty()
                devices.add(RouterDevice(ip = ip, mac = mac, hostName = host))
            }
        }

        return devices
    }

    /**
     * Parses /cgi-bin/sec-macfilter.asp:
     * var enableFilter = "1"; var Mode = "Black";
     */
    fun parseMacFilterState(html: String): MacFilterState {
        val enableRegex = Regex("""var\s+enableFilter\s*=\s*["']([^"']*)["']""", RegexOption.IGNORE_CASE)
        val modeRegex = Regex("""var\s+Mode\s*=\s*["']([^"']*)["']""", RegexOption.IGNORE_CASE)

        val enabledRaw = enableRegex.find(html)?.groupValues?.get(1)?.trim().orEmpty()
        val modeRaw = modeRegex.find(html)?.groupValues?.get(1)?.trim().orEmpty()

        val enabled = enabledRaw == "1" ||
            enabledRaw.equals("true", ignoreCase = true) ||
            enabledRaw.equals("on", ignoreCase = true) ||
            enabledRaw.equals("Yes", ignoreCase = true)

        return MacFilterState(
            enabled = enabled,
            mode = FilterMode.fromRouterValue(modeRaw)
        )
    }

    /**
     * Parses /cgi-bin/sec_macfilterlist.cgi:
     * new stMacFilter("domain", "NAME", "MAC", "Enabled")
     */
    fun parseMacFilterRules(jsOrHtml: String): List<MacFilterRule> {
        val regex = Regex(
            """new\s+stMacFilter\s*\(\s*["']([^"']*)["']\s*,\s*["']([^"']*)["']\s*,\s*["']([^"']*)["']\s*,\s*["']([^"']*)["']\s*\)""",
            RegexOption.IGNORE_CASE
        )
        return regex.findAll(jsOrHtml).mapIndexed { idx, match ->
            val domain = match.groupValues[1].trim()
            val name = match.groupValues[2].trim()
            val mac = normalizeMac(match.groupValues[3])
            val enabledRaw = match.groupValues[4].trim()
            val enabled = enabledRaw.equals("Enabled", ignoreCase = true) ||
                enabledRaw.equals("1") ||
                enabledRaw.equals("Yes", ignoreCase = true) ||
                enabledRaw.equals("on", ignoreCase = true)
            MacFilterRule(
                index = idx,
                domain = domain,
                name = name,
                mac = mac,
                enabled = enabled
            )
        }.toList()
    }

    /**
     * Scrapes form inputs & selects in exact document order while skipping buttons/submits.
     */
    fun parseHtmlFormFields(html: String): List<Pair<String, String>> {
        val result = mutableListOf<Pair<String, String>>()
        val inputRegex = Regex("""<input\b[^>]*>""", RegexOption.IGNORE_CASE)
        val attrRegex = Regex("""([a-zA-Z0-9_-]+)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))""")

        for (tag in inputRegex.findAll(html).map { it.value }) {
            val attrs = mutableMapOf<String, String>()
            for (a in attrRegex.findAll(tag)) {
                val key = a.groupValues[1].lowercase()
                val value = a.groupValues[2].ifEmpty {
                    a.groupValues[3].ifEmpty { a.groupValues[4] }
                }
                attrs[key] = value
            }
            val type = attrs["type"]?.lowercase().orEmpty()
            if (type in listOf("button", "submit", "reset", "image")) continue
            val name = attrs["name"].orEmpty()
            if (name.isBlank()) continue
            if ((type == "checkbox" || type == "radio") && !tag.contains("checked", ignoreCase = true)) {
                continue
            }
            val value = attrs["value"] ?: if (type == "checkbox") "on" else ""
            result.add(name to value)
        }
        return result
    }

    fun parseJsVar(html: String, varName: String): String? {
        val regex = Regex(
            """var\s+${Regex.escape(varName)}\s*=\s*["']([^"']*)["']\s*;?""",
            RegexOption.IGNORE_CASE
        )
        return regex.find(html)?.groupValues?.get(1)
    }

    fun parseWifiConfig(html: String): WifiConfig {
        val fields = parseHtmlFormFields(html)
        val ssidFromField = fields.firstOrNull { it.first.equals("wlSsid", ignoreCase = true) }?.second
        val pskFromField = fields.firstOrNull { it.first.equals("wlWpaPsk", ignoreCase = true) }?.second

        val ssid = ssidFromField?.takeIf { it.isNotBlank() }
            ?: parseJsVar(html, "wlSsid")
            ?: parseJsVar(html, "SSID")
            ?: ""

        val psk = pskFromField?.takeIf { it.isNotBlank() }
            ?: parseJsVar(html, "wlWpaPsk")
            ?: parseJsVar(html, "PreSharedKey")
            ?: ""

        return WifiConfig(
            ssid = ssid,
            password = psk,
            rawFields = fields,
            loadedAt = System.currentTimeMillis()
        )
    }

    fun parseUrlFilterState(html: String): UrlFilterState {
        val fields = parseHtmlFormFields(html)
        val enableRaw = parseJsVar(html, "enableUrlFilter")
            ?: parseJsVar(html, "enableFilter")
            ?: fields.firstOrNull { it.first.equals("enableFilter", ignoreCase = true) }?.second
            ?: "0"
        val mode = parseJsVar(html, "Mode")
            ?: parseJsVar(html, "FilterMode")
            ?: "0"

        val urlRegex = Regex(
            """new\s+stUrlFilter\s*\(\s*["']([^"']*)["']\s*,\s*["']([^"']*)["']""",
            RegexOption.IGNORE_CASE
        )
        val rules = urlRegex.findAll(html).mapIndexed { index, m ->
            UrlFilterRule(
                index = index,
                domain = m.groupValues[1].trim(),
                url = m.groupValues[2].trim()
            )
        }.toList()

        return UrlFilterState(
            enabled = enableRaw == "1" || enableRaw.equals("on", ignoreCase = true) || enableRaw.equals("Yes", ignoreCase = true),
            mode = mode,
            rules = rules,
            rawFields = fields
        )
    }

    /**
     * Extracts a trailing numeric slot ID from a GS3101 rule domain such as:
     * "InternetGatewayDevice.X_CT-COM_MacFilter.1" -> 1
     * "MacFilter_Entry0" -> 0
     */
    fun extractRuleSlotNumber(domain: String): Int? {
        if (domain.isBlank()) return null
        val match = Regex("""(\d+)$""").find(domain.trim()) ?: return null
        return match.groupValues[1].toIntOrNull()
    }

    /**
     * Parses numeric `curNum` from /cgi-bin/sec-addmacfilter.asp HTML input or JS var if present.
     */
    fun parseAddMacFilterCurNum(html: String): Int? {
        if (html.isBlank()) return null
        val fields = parseHtmlFormFields(html)
        val fromInput = fields.firstOrNull { it.first.equals("curNum", ignoreCase = true) }?.second?.trim()
        fromInput?.toIntOrNull()?.takeIf { it >= 0 }?.let { return it }
        val fromJs = parseJsVar(html, "curNum")?.trim()?.toIntOrNull()
        if (fromJs != null && fromJs >= 0) return fromJs
        val unquotedJs = Regex("""\bcurNum\s*=\s*(\d+)""", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.get(1)?.toIntOrNull()
        return unquotedJs?.takeIf { it >= 0 }
    }

    /**
     * Computes the safest non-overwriting `curNum` for adding a new MAC filter rule.
     * Avoids hardcoded `curNum=0` which overwrites slot 0 on GS3101 firmware.
     */
    fun computeNextMacFilterCurNum(
        currentRules: List<MacFilterRule>,
        addPageHtml: String = "",
        excludeSlots: Set<Int> = emptySet()
    ): Int {
        if (currentRules.isEmpty()) {
            return if (0 !in excludeSlots) 0 else 1
        }

        val pageCurNum = parseAddMacFilterCurNum(addPageHtml)?.takeIf { it > 0 }
        val domainSlots = currentRules.mapNotNull { extractRuleSlotNumber(it.domain) }

        if (domainSlots.isNotEmpty()) {
            val used = domainSlots.toSet() + excludeSlots
            val start = if (domainSlots.contains(0)) 0 else 1
            if (pageCurNum != null && pageCurNum >= start && pageCurNum !in used && pageCurNum < MAX_MAC_RULES + 10) {
                return pageCurNum
            }
            // Prefer appending after the highest used slot first so routers that treat curNum as
            // rule count/append index never touch earlier slots.
            val nextAfterMax = (used.maxOrNull() ?: currentRules.size) + 1
            if (nextAfterMax !in excludeSlots && nextAfterMax < MAX_MAC_RULES + 10) {
                return nextAfterMax
            }
            for (candidate in start until start + MAX_MAC_RULES + 10) {
                if (candidate !in used) return candidate
            }
            return nextAfterMax
        }

        // No numeric slot IDs in domain: use rule count (or larger valid page value)
        var candidate = if (pageCurNum != null && pageCurNum >= currentRules.size) {
            pageCurNum
        } else {
            currentRules.size
        }
        while (candidate in excludeSlots) {
            candidate++
        }
        return candidate
    }

    /**
     * Ensures the sanitized rule name does not collide with any existing rule name on the router
     * (some Econet firmwares overwrite/reject duplicate rule names).
     */
    fun ensureUniqueRuleName(
        rawName: String,
        mac: String,
        existingRules: List<MacFilterRule>
    ): String {
        val base = sanitizeRuleName(rawName, mac)
        val existingNames = existingRules.map { it.name.lowercase() }.toSet()
        if (base.lowercase() !in existingNames) return base

        val macSuffix = "_" + normalizeMac(mac).replace(":", "").takeLast(4)
        val withMac = (base.take(MAX_RULE_NAME_LENGTH - macSuffix.length) + macSuffix).take(MAX_RULE_NAME_LENGTH)
        if (withMac.lowercase() !in existingNames) return withMac

        for (i in 2..99) {
            val suffix = "_$i"
            val candidate = (base.take(MAX_RULE_NAME_LENGTH - suffix.length) + suffix).take(MAX_RULE_NAME_LENGTH)
            if (candidate.lowercase() !in existingNames) return candidate
        }
        return withMac
    }

    fun buildAddMacFilterFields(
        name: String,
        mac: String,
        curNum: Int = 0,
        pageFields: List<Pair<String, String>> = emptyList()
    ): List<Pair<String, String>> {
        val defaults = pageFields.associate { it.first to it.second }
        val cleanName = sanitizeRuleName(name, mac)
        val cleanMac = normalizeMac(mac)
        return listOf(
            "Save_Flag" to "1",
            "EnableMac_Flag" to (defaults["EnableMac_Flag"]?.takeIf { it.isNotBlank() } ?: "Yes"),
            "curNum" to curNum.toString(),
            "RuleType_Flag" to (defaults["RuleType_Flag"]?.takeIf { it.isNotBlank() } ?: "MAC"),
            "Direction_Flag" to (defaults["Direction_Flag"]?.takeIf { it.isNotBlank() } ?: "Incoming"),
            "IpMacType_Flag" to (defaults["IpMacType_Flag"]?.takeIf { it.isNotBlank() } ?: "Mac"),
            "Actionflag" to "Add",
            "Interface_Flag" to (defaults["Interface_Flag"]?.takeIf { it.isNotBlank() } ?: "br0"),
            "Name" to cleanName,
            "SourceMACAddress" to cleanMac,
            "Enable" to "on"
        )
    }

    fun buildDeleteMacFilterFields(
        ruleIndices: List<Int>,
        mode: FilterMode,
        filterEnabled: Boolean,
        totalRuleCount: Int
    ): List<Pair<String, String>> {
        val delNum = ruleIndices.sorted().joinToString("") { "$it," }
        return buildList {
            if (filterEnabled || mode == FilterMode.BLACK) {
                add("isFilter" to "on")
            }
            add("ListType_Flag" to mode.routerValue)
            add("Mac_Flag" to "3")
            add("delnum" to delNum)
            add("EnMacFilter_Flag" to if (filterEnabled) "1" else "0")
            add("mac_num" to totalRuleCount.toString())
            add("Actionflag" to "Del")
            add("IpMacType_Flag" to "Mac")
            add("FilterMode" to mode.filterModeParam)
        }
    }

    fun buildModeChangeFields(
        targetMode: FilterMode,
        enableFilter: Boolean
    ): List<Pair<String, String>> {
        return buildList {
            if (enableFilter) {
                add("isFilter" to "on")
            }
            add("ListType_Flag" to targetMode.routerValue)
            add("Mac_Flag" to "2")
            add("EnMacFilter_Flag" to if (enableFilter) "1" else "0")
            add("Actionflag" to "Mod")
            add("IpMacType_Flag" to "Mac")
            add("FilterMode" to targetMode.filterModeParam)
        }
    }

    fun encodeFormBody(fields: List<Pair<String, String>>): String {
        return fields.joinToString("&") { (k, v) ->
            "${java.net.URLEncoder.encode(k, "UTF-8")}=${java.net.URLEncoder.encode(v, "UTF-8")}"
        }
    }
}
