package com.example

import com.example.data.router.Gs3101Protocol
import com.example.data.router.adapter.RouterAdapterRegistry
import com.example.data.router.adapter.RouterFingerprintReport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RouterAdapterRegistryTest {

    @Test
    fun matchesGs3101NativeAdapter() {
        val desc = RouterAdapterRegistry.matchAdapterFromFingerprint(
            title = "GS3101 Login",
            bodySnippet = "function doLogin() { var e = 'ecntToken'; }",
            serverHeader = "boa",
            redirectPath = "/cgi-bin/index2.asp",
            cookieNames = listOf("ecntToken")
        )
        assertEquals("gs3101", desc.id)
        assertTrue(desc.isNativeSupported)
    }

    @Test
    fun matchesEconetOemClonePreLoginWithoutGs3101Text() {
        val exactUserInputs = listOf(
            "Username", "Logoff", "hLoginTimes", "hLoginTimes_Zero",
            "value_one", "Password1", "Password2", "logintype",
            "LoginFailTime", "hLoginFailTime", "Password", "btnSubmit"
        )
        assertTrue(
            Gs3101Protocol.isEconetFamilyLoginPage(
                html = "<html><head><title>Login</title></head><body><script>function doLogin(){}</script></body></html>",
                inputNames = exactUserInputs,
                path = "/cgi-bin/index2.asp"
            )
        )
        val desc = RouterAdapterRegistry.matchAdapterFromFingerprint(
            title = "Login",
            bodySnippet = "<html><head><title>Login</title></head><body><script>function doLogin(){}</script></body></html>",
            serverHeader = "Boa/0.94.14",
            redirectPath = "/cgi-bin/index2.asp",
            cookieNames = emptyList(),
            inputNames = exactUserInputs
        )
        assertEquals("gs3101", desc.id)
        assertTrue(desc.isNativeSupported)
    }

    @Test
    fun parsesStage2EconetPortalSignatureAndExtractsOemModels() {
        val contentHtml = """
            <html>
              <head><title>content</title></head>
              <body>
                <div class="header">Model: GS3101</div>
                <nav>
                  <a href="#">Status</a>
                  <a href="#">Wan</a>
                  <a href="#">Security</a>
                  <a href="#">APP</a>
                  <a href="#">Manage</a>
                  <a href="#">Diagnosis</a>
                </nav>
                <frame src="/cgi-bin/refresh.asp" />
                <frame src="/cgi-bin/sta-device.asp" />
              </body>
            </html>
        """.trimIndent()

        val sig = Gs3101Protocol.parseEconetPortalSignature(contentHtml)
        assertTrue(sig.isCompatible)
        assertEquals("GS3101", sig.detectedModel)
        assertTrue(sig.hasRefreshEndpoint)
        assertTrue(sig.hasDeviceEndpoint)
        assertEquals(listOf("Status", "Wan", "Security", "APP", "Manage", "Diagnosis"), sig.matchedTabs)

        // Sibling OEM router where model only appears in sta-device.asp table
        val siblingContentHtml = """
            <html>
              <head><title>content</title></head>
              <body>
                <ul><li>Status</li><li>Wan</li><li>Security</li><li>APP</li><li>Manage</li></ul>
                <frame src="/cgi-bin/sta-device.asp" />
              </body>
            </html>
        """.trimIndent()
        val siblingDeviceHtml = """
            <table>
              <tr><th>Device Model:</th><td>SYRO-X10</td></tr>
            </table>
        """.trimIndent()
        val siblingSig = Gs3101Protocol.parseEconetPortalSignature(siblingContentHtml, siblingDeviceHtml)
        assertTrue(siblingSig.isCompatible)
        assertEquals("SYRO-X10", siblingSig.detectedModel)
        assertTrue(siblingSig.hasDeviceEndpoint)
        assertFalse(siblingSig.hasRefreshEndpoint)

        val portalDesc = RouterAdapterRegistry.matchAdapterFromFingerprint(
            title = "content",
            bodySnippet = "<a href='/cgi-bin/refresh.asp'>r</a><a href='/cgi-bin/sta-device.asp'>d</a>",
            serverHeader = "boa",
            redirectPath = "/cgi-bin/content.asp",
            cookieNames = emptyList()
        )
        assertEquals("gs3101", portalDesc.id)
        assertTrue(portalDesc.isNativeSupported)
    }

    @Test
    fun nonEconetRoutersDoNotMatchEconetPreLoginSignature() {
        assertFalse(
            Gs3101Protocol.isEconetFamilyLoginPage(
                html = "<html><title>EchoLife HG8145V5</title><script>var x = '/asp/GetRandCount.asp';</script></html>",
                inputNames = listOf("txt_Username", "txt_Password"),
                path = "/"
            )
        )
        assertFalse(
            Gs3101Protocol.isEconetFamilyLoginPage(
                html = "<html><title>ZXHN F670L</title></html>",
                inputNames = listOf("Frm_Username", "Frm_Password"),
                path = "/"
            )
        )
        assertFalse(
            Gs3101Protocol.isEconetFamilyLoginPage(
                html = "<html><title>TL-WR840N</title></html>",
                inputNames = listOf("user", "password"),
                path = "/login.htm"
            )
        )
        assertFalse(
            Gs3101Protocol.isEconetFamilyLoginPage(
                html = "<html><title>Tenda Wireless Router</title></html>",
                inputNames = listOf("password"),
                path = "/goform/loginOut"
            )
        )
        assertFalse(
            Gs3101Protocol.isEconetFamilyLoginPage(
                html = "<html><title>Custom Router</title></html>",
                inputNames = listOf("username", "password"),
                path = "/login"
            )
        )
    }

    @Test
    fun matchesHuaweiEchoLifeAsWebAdminFallback() {
        val desc = RouterAdapterRegistry.matchAdapterFromFingerprint(
            title = "EchoLife HG8145V5",
            bodySnippet = "<script>var x = '/asp/GetRandCount.asp';</script>",
            serverHeader = "mini_httpd",
            redirectPath = "/",
            cookieNames = listOf("Cookie")
        )
        assertEquals("huawei_echolife", desc.id)
        assertFalse(desc.isNativeSupported)
    }

    @Test
    fun matchesZteAndTpLinkAndTenda() {
        val zte = RouterAdapterRegistry.matchAdapterFromFingerprint(
            title = "ZXHN F670L",
            bodySnippet = "",
            serverHeader = "",
            redirectPath = "/",
            cookieNames = emptyList()
        )
        assertEquals("zte_zxhn", zte.id)

        val tplink = RouterAdapterRegistry.matchAdapterFromFingerprint(
            title = "TL-WR840N",
            bodySnippet = "tp-link wireless router",
            serverHeader = "",
            redirectPath = "/",
            cookieNames = emptyList()
        )
        assertEquals("tplink", tplink.id)

        val tenda = RouterAdapterRegistry.matchAdapterFromFingerprint(
            title = "Tenda Wireless Router",
            bodySnippet = "",
            serverHeader = "",
            redirectPath = "/goform/loginOut",
            cookieNames = emptyList()
        )
        assertEquals("tenda", tenda.id)
    }

    @Test
    fun unknownRouterFallsBackToGenericWebAdmin() {
        val desc = RouterAdapterRegistry.matchAdapterFromFingerprint(
            title = "My Custom Gateway",
            bodySnippet = "<html><body>Sign in</body></html>",
            serverHeader = "nginx",
            redirectPath = "/login",
            cookieNames = listOf("sid")
        )
        assertEquals("generic_web", desc.id)
        assertFalse(desc.isNativeSupported)
    }

    @Test
    fun safeHtmlAndCookieExtractionStripsValuesAndSecrets() {
        val html = """
            <html>
              <head><title>  Huawei   HG8245H  </title></head>
              <body>
                <form action="/login.cgi?secret=12345">
                  <input name="Username" value="supersecretuser" />
                  <input name="Password" type="password" value="myRealPassword99!" />
                </form>
              </body>
            </html>
        """.trimIndent()

        val meta = RouterAdapterRegistry.extractSafeHtmlMetadata(html)
        assertEquals("Huawei HG8245H", meta.title)
        assertEquals(listOf("/login.cgi"), meta.formActions)
        assertEquals(listOf("Username", "Password"), meta.inputNames)

        val cookies = RouterAdapterRegistry.extractCookieNamesOnly(
            listOf(
                "SESSIONID=abc123secretvalue; Path=/; HttpOnly",
                "csrf_token=xyz789token; SameSite=Strict"
            )
        )
        assertEquals(listOf("SESSIONID", "csrf_token"), cookies)

        val report = RouterFingerprintReport(
            routerUrl = "http://192.168.1.1",
            httpStatus = 200,
            redirectPath = "/login.cgi",
            pageTitle = meta.title,
            serverHeader = "httpd",
            cookieNames = cookies,
            formActions = meta.formActions,
            inputNames = meta.inputNames,
            detectedAdapter = RouterAdapterRegistry.huaweiDescriptor
        ).toShareableReport()

        assertFalse(report.contains("supersecretuser"))
        assertFalse(report.contains("myRealPassword99"))
        assertFalse(report.contains("abc123secretvalue"))
        assertFalse(report.contains("xyz789token"))
        assertTrue(report.contains("SESSIONID"))
        assertTrue(report.contains("Huawei EchoLife"))
    }
}
