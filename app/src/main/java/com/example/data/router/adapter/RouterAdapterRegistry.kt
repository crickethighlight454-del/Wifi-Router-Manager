package com.example.data.router.adapter

/**
 * Central catalog of supported native router adapters and planned brand fingerprints.
 * Unsupported routers automatically fall back to the built-in Smart Web Admin View
 * and offer a one-tap privacy-safe support report.
 */
object RouterAdapterRegistry {

    val gs3101Descriptor = RouterAdapterDescriptor(
        id = "gs3101",
        brand = "GS3101 / Econet",
        displayName = "Econet / GS3101 Family",
        modelsHint = "GS3101 & compatible /cgi-bin/ XPON OEM routers",
        defaultUrl = "http://192.168.100.1",
        supportLevel = AdapterSupportLevel.NATIVE,
        badgeText = "Native Ready",
        notes = "Auto-detects GS3101 and compatible OEM routers via 2-step firmware signature (/cgi-bin/index2.asp + Status/Wan/Security/APP/Manage tabs)."
    )

    val huaweiDescriptor = RouterAdapterDescriptor(
        id = "huawei_echolife",
        brand = "Huawei",
        displayName = "Huawei EchoLife",
        modelsHint = "HG8245H, HG8145V5, EG8145V5",
        defaultUrl = "http://192.168.100.1",
        supportLevel = AdapterSupportLevel.WEB_ADMIN_FALLBACK,
        badgeText = "Web Admin",
        notes = "Fingerprint detected. Use built-in Smart Web Admin now, or share a safe report to add native controls."
    )

    val zteDescriptor = RouterAdapterDescriptor(
        id = "zte_zxhn",
        brand = "ZTE",
        displayName = "ZTE ZXHN",
        modelsHint = "F660, F670, F609, F680",
        defaultUrl = "http://192.168.1.1",
        supportLevel = AdapterSupportLevel.WEB_ADMIN_FALLBACK,
        badgeText = "Web Admin",
        notes = "Fingerprint detected. Use built-in Smart Web Admin now, or share a safe report to add native controls."
    )

    val fiberhomeDescriptor = RouterAdapterDescriptor(
        id = "fiberhome_gpon",
        brand = "FiberHome",
        displayName = "FiberHome GPON",
        modelsHint = "HG6145, AN5506",
        defaultUrl = "http://192.168.1.1",
        supportLevel = AdapterSupportLevel.WEB_ADMIN_FALLBACK,
        badgeText = "Web Admin",
        notes = "Fingerprint detected. Use built-in Smart Web Admin now, or share a safe report to add native controls."
    )

    val tplinkDescriptor = RouterAdapterDescriptor(
        id = "tplink",
        brand = "TP-Link",
        displayName = "TP-Link",
        modelsHint = "WR840N, WR841N, Archer Series",
        defaultUrl = "http://192.168.0.1",
        supportLevel = AdapterSupportLevel.WEB_ADMIN_FALLBACK,
        badgeText = "Web Admin",
        notes = "Fingerprint detected. Use built-in Smart Web Admin now, or share a safe report to add native controls."
    )

    val tendaDescriptor = RouterAdapterDescriptor(
        id = "tenda",
        brand = "Tenda",
        displayName = "Tenda",
        modelsHint = "F3, N301, AC6, AC10",
        defaultUrl = "http://192.168.0.1",
        supportLevel = AdapterSupportLevel.WEB_ADMIN_FALLBACK,
        badgeText = "Web Admin",
        notes = "Fingerprint detected. Use built-in Smart Web Admin now, or share a safe report to add native controls."
    )

    val genericWebDescriptor = RouterAdapterDescriptor(
        id = "generic_web",
        brand = "Other",
        displayName = "Smart Web Admin",
        modelsHint = "Any local router with a web admin page",
        defaultUrl = "http://192.168.1.1",
        supportLevel = AdapterSupportLevel.WEB_ADMIN_FALLBACK,
        badgeText = "Fallback",
        notes = "Works with any local router admin portal right inside the app. Request native support using the safe scanner."
    )

    val allDescriptors: List<RouterAdapterDescriptor> = listOf(
        gs3101Descriptor,
        huaweiDescriptor,
        zteDescriptor,
        fiberhomeDescriptor,
        tplinkDescriptor,
        tendaDescriptor,
        genericWebDescriptor
    )

    fun createDefaultNativeAdapter(): RouterAdapter = Gs3101RouterAdapter()

    fun findById(id: String): RouterAdapterDescriptor {
        return allDescriptors.firstOrNull { it.id == id } ?: gs3101Descriptor
    }

    /**
     * Pure fingerprint matcher used both live and in JVM unit tests.
     * Matches the GS3101 / Econet XPON OEM family even without "GS3101" text by checking
     * real pre-login (/cgi-bin/index2.asp, doLogin, hLoginTimes, hLoginFailTime, value_one)
     * and post-login (/cgi-bin/content.asp, /cgi-bin/sta-device.asp) signatures.
     */
    fun matchAdapterFromFingerprint(
        title: String,
        bodySnippet: String,
        serverHeader: String,
        redirectPath: String,
        cookieNames: List<String>,
        inputNames: List<String> = emptyList()
    ): RouterAdapterDescriptor {
        val haystack = buildString {
            append(title.lowercase()).append(' ')
            append(serverHeader.lowercase()).append(' ')
            append(redirectPath.lowercase()).append(' ')
            append(cookieNames.joinToString(" ").lowercase()).append(' ')
            append(inputNames.joinToString(" ").lowercase()).append(' ')
            append(bodySnippet.lowercase())
        }

        val isEconetPreLogin = com.example.data.router.Gs3101Protocol.isEconetFamilyLoginPage(
            html = bodySnippet,
            inputNames = inputNames,
            path = redirectPath
        )
        val isEconetPortal = haystack.contains("/cgi-bin/content.asp") &&
            (haystack.contains("/cgi-bin/sta-device.asp") || haystack.contains("/cgi-bin/refresh.asp"))

        return when {
            isEconetPreLogin ||
                isEconetPortal ||
                haystack.contains("gs3101") ||
                haystack.contains("ecnttoken") ||
                haystack.contains("eboovalue") ||
                haystack.contains("econet") -> gs3101Descriptor

            haystack.contains("huawei") ||
                haystack.contains("hg8245") ||
                haystack.contains("hg8145") ||
                haystack.contains("eg8145") ||
                haystack.contains("echolife") ||
                haystack.contains("asp/getrandcount.asp") -> huaweiDescriptor

            haystack.contains("zte") ||
                haystack.contains("zxhn") ||
                haystack.contains("f660") ||
                haystack.contains("f670") ||
                haystack.contains("f609") ||
                haystack.contains("f680") -> zteDescriptor

            haystack.contains("fiberhome") ||
                haystack.contains("hg6145") ||
                haystack.contains("an5506") -> fiberhomeDescriptor

            haystack.contains("tp-link") ||
                haystack.contains("tplink") ||
                haystack.contains("archer") ||
                haystack.contains("wr840") ||
                haystack.contains("wr841") -> tplinkDescriptor

            haystack.contains("tenda") ||
                haystack.contains("goform/loginout") ||
                haystack.contains("tendawifi") -> tendaDescriptor

            else -> genericWebDescriptor
        }
    }

    /**
     * Extracts ONLY safe public structural metadata from HTML (title, form action paths,
     * input field names). Never extracts input values, hidden tokens, or passwords.
     */
    fun extractSafeHtmlMetadata(html: String): SafeHtmlMetadata {
        val title = Regex("""<title[^>]*>(.*?)</title>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(html)
            ?.groupValues
            ?.getOrNull(1)
            ?.replace(Regex("""\s+"""), " ")
            ?.trim()
            ?.take(80)
            .orEmpty()

        val formActions = Regex("""<form\b[^>]*\baction\s*=\s*["']?([^"'\s>]+)""", RegexOption.IGNORE_CASE)
            .findAll(html)
            .mapNotNull { m -> m.groupValues.getOrNull(1)?.substringBefore('?')?.trim()?.take(80) }
            .filter { it.isNotBlank() }
            .distinct()
            .take(10)
            .toList()

        val inputNames = Regex("""<input\b[^>]*\bname\s*=\s*["']?([^"'\s>]+)""", RegexOption.IGNORE_CASE)
            .findAll(html)
            .mapNotNull { m -> m.groupValues.getOrNull(1)?.trim()?.take(48) }
            .filter { it.isNotBlank() && it.matches(Regex("""[A-Za-z0-9_.\-\[\]]+""")) }
            .distinct()
            .take(20)
            .toList()

        return SafeHtmlMetadata(
            title = title,
            formActions = formActions,
            inputNames = inputNames
        )
    }

    /**
     * Extracts ONLY cookie names from Set-Cookie headers — never cookie values.
     */
    fun extractCookieNamesOnly(setCookieHeaders: List<String>): List<String> {
        return setCookieHeaders
            .mapNotNull { header -> header.substringBefore(';').substringBefore('=').trim().takeIf { it.isNotBlank() } }
            .distinct()
            .take(12)
    }
}

data class SafeHtmlMetadata(
    val title: String,
    val formActions: List<String>,
    val inputNames: List<String>
)
