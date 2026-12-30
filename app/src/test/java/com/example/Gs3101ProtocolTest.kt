package com.example

import com.example.data.model.FilterMode
import com.example.data.router.Gs3101Protocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Gs3101ProtocolTest {

    @Test
    fun parseLoginRand_extractsChallenge() {
        val html = """<script>var rand = "4829";</script>"""
        assertEquals("4829", Gs3101Protocol.parseLoginRand(html))
    }

    @Test
    fun md5Lowercase_matchesExpectedDigest() {
        assertEquals(
            "5d41402abc4b2a76b9719d911017c592",
            Gs3101Protocol.md5Lowercase("hello")
        )
    }

    @Test
    fun computeEbooValue_isUnpaddedHexCrc32() {
        val fields = listOf("a" to "1", "b" to "2")
        val crc = java.util.zip.CRC32()
        crc.update("a1b2".toByteArray(Charsets.UTF_8))
        assertEquals(java.lang.Long.toHexString(crc.value), Gs3101Protocol.computeEbooValue(fields))
    }

    @Test
    fun parseConnectedDevices_readsAryInfoTempArrays() {
        val html = """
            var aryInfoTemp = "192.168.100.2,192.168.100.5,";
            var PortIp = aryInfoTemp.split(',');
            var aryInfoTemp = "aa-bb-cc-dd-ee-01,11:22:33:44:55:66,";
            var PortMac = aryInfoTemp.split(',');
            var aryInfoTemp = "MyPhone,LivingTV,";
            var PortHostName = aryInfoTemp.split(',');
        """.trimIndent()

        val devices = Gs3101Protocol.parseConnectedDevices(html)
        assertEquals(2, devices.size)
        assertEquals("192.168.100.2", devices[0].ip)
        assertEquals("AA:BB:CC:DD:EE:01", devices[0].mac)
        assertEquals("MyPhone", devices[0].hostName)
        assertEquals("192.168.100.5", devices[1].ip)
        assertEquals("11:22:33:44:55:66", devices[1].mac)
    }

    @Test
    fun parseMacFilterState_andRules() {
        val page = """
            var enableFilter = "1";
            var Mode = "Black";
        """.trimIndent()
        val state = Gs3101Protocol.parseMacFilterState(page)
        assertTrue(state.enabled)
        assertEquals(FilterMode.BLACK, state.mode)

        val rulesJs = """
            new stMacFilter("InternetGatewayDevice.X_CT-COM_MacFilter.1", "GuestPhone", "AA:BB:CC:DD:EE:FF", "Enabled");
            new stMacFilter("InternetGatewayDevice.X_CT-COM_MacFilter.2", "OldPC", "11:22:33:44:55:66", "Disabled");
        """.trimIndent()
        val rules = Gs3101Protocol.parseMacFilterRules(rulesJs)
        assertEquals(2, rules.size)
        assertEquals(0, rules[0].index)
        assertEquals("GuestPhone", rules[0].name)
        assertTrue(rules[0].enabled)
        assertEquals(1, rules[1].index)
        assertFalse(rules[1].enabled)
    }

    @Test
    fun buildModeChangeFields_whiteOffOmitsIsFilter() {
        val fields = Gs3101Protocol.buildModeChangeFields(FilterMode.WHITE, enableFilter = false)
        assertFalse(fields.any { it.first == "isFilter" })
        assertTrue(fields.contains("ListType_Flag" to "White"))
        assertTrue(fields.contains("EnMacFilter_Flag" to "0"))
        assertTrue(fields.contains("Mac_Flag" to "2"))
        assertTrue(fields.contains("Actionflag" to "Mod"))
    }

    @Test
    fun isGs3101LoginPage_recognizesSignature() {
        assertTrue(Gs3101Protocol.isGs3101LoginPage("""<script>var rand = "1234";</script>"""))
        assertTrue(Gs3101Protocol.isGs3101LoginPage("""function doLogin() { fetch('/cgi-bin/check_auth.json'); }"""))
        assertFalse(Gs3101Protocol.isGs3101LoginPage("""<html><body>Hello World</body></html>"""))
    }

    @Test
    fun buildCandidateUrls_prioritizesGatewayAndDeduplicates() {
        val candidates = Gs3101Protocol.buildCandidateUrls(
            gatewayIp = "192.168.1.1",
            localIp = "192.168.1.45",
            savedUrl = "http://192.168.100.1"
        )
        assertEquals("http://192.168.1.1", candidates[0])
        assertEquals("http://192.168.100.1", candidates[1])
        assertEquals(candidates.size, candidates.toSet().size)
    }

    @Test
    fun parseLoginRand_ignoresCommentsAndSupportsUnquoted() {
        val html = """
            <script>
            // var rand = "0000";
            /* var rand = "1111"; */
            var rand = 7891;
            </script>
        """.trimIndent()
        assertEquals("7891", Gs3101Protocol.parseLoginRand(html))
    }

    @Test
    fun parseSetCookiePair_extractsNameAndValue() {
        val pair = Gs3101Protocol.parseSetCookiePair("SESSIONID=abc123; Path=/; HttpOnly")
        assertEquals("SESSIONID" to "abc123", pair)
    }

    @Test
    fun buildLoginFields_preservesPageDefaults() {
        val pageFields = listOf("logintype" to "admin", "hLoginTimes" to "1")
        val fields = Gs3101Protocol.buildLoginFields("admin", "deadbeef", pageFields)
        assertTrue(fields.contains("Username" to "admin"))
        assertTrue(fields.contains("logintype" to "admin"))
        assertTrue(fields.contains("hLoginTimes" to "1"))
        assertTrue(fields.contains("Password" to "deadbeef"))
    }

    @Test
    fun isValidEcntToken_rejectsAllZeroPlaceholder() {
        assertFalse(Gs3101Protocol.isValidEcntToken(""))
        assertFalse(Gs3101Protocol.isValidEcntToken("00000000000000000000000000000000"))
        assertTrue(Gs3101Protocol.isValidEcntToken("a1b2c3d4e5f60000"))
    }

    @Test
    fun parseLoginRand_prefersExactVarRandOverOtherSuffixes() {
        val html = """
            <script>
            var rand = "54321";
            var otherrand = "291c0d63";
            </script>
        """.trimIndent()
        assertEquals("54321", Gs3101Protocol.parseLoginRand(html))
    }

    @Test
    fun parseCookieHeaderString_parsesMultipleCookies() {
        val map = Gs3101Protocol.parseCookieHeaderString("SESSIONID=xyz; ecntToken=abc123")
        assertEquals("xyz", map["SESSIONID"])
        assertEquals("abc123", map["ecntToken"])
    }

    @Test
    fun isUnauthenticatedPage_detectsLoginRedirect() {
        assertTrue(Gs3101Protocol.isUnauthenticatedPage("""<script>top.location.href="/cgi-bin/index2.asp";</script>"""))
        assertTrue(Gs3101Protocol.isUnauthenticatedPage(""))
        assertFalse(Gs3101Protocol.isUnauthenticatedPage("""var aryInfoTemp = "192.168.1.2,"; var PortIp = aryInfoTemp.split(',');"""))
    }

    @Test
    fun parseConnectedDevices_mergesMultipleBlocksAndHandlesHtmlTable() {
        val multi = """
            var aryInfoTemp = "192.168.1.2,";
            // comment between lines
            var PortIp = aryInfoTemp.split(',');
            var aryInfoTemp = "AA:BB:CC:DD:EE:01,";
            var PortMac = aryInfoTemp.split(',');
            var aryInfoTemp = "Phone1,";
            var PortHostName = aryInfoTemp.split(',');
            var aryInfoTemp = "192.168.1.3,";
            var PortIp = aryInfoTemp.split(',');
            var aryInfoTemp = "AA:BB:CC:DD:EE:02,";
            var PortMac = aryInfoTemp.split(',');
            var aryInfoTemp = "Phone2,";
            var PortHostName = aryInfoTemp.split(',');
        """.trimIndent()
        val parsedMulti = Gs3101Protocol.parseConnectedDevices(multi)
        assertEquals(2, parsedMulti.size)

        val tableHtml = """
            <table>
              <tr><td>Laptop</td><td>192.168.1.25</td><td>11:22:33:44:55:AA</td><td>Active</td></tr>
              <tr><td>Tablet</td><td>192.168.1.26</td><td>11-22-33-44-55-BB</td><td>DHCP</td></tr>
            </table>
        """.trimIndent()
        val parsedTable = Gs3101Protocol.parseConnectedDevices(tableHtml)
        assertEquals(2, parsedTable.size)
        assertEquals("11:22:33:44:55:AA", parsedTable[0].mac)
        assertEquals("192.168.1.25", parsedTable[0].ip)
    }

    @Test
    fun computeNextMacFilterCurNum_avoidsOverwritingExistingSlots() {
        assertEquals(0, Gs3101Protocol.computeNextMacFilterCurNum(emptyList()))

        val oneBased = listOf(
            com.example.data.model.MacFilterRule(0, "InternetGatewayDevice.X_CT-COM_MacFilter.1", "PhoneA", "AA:BB:CC:DD:EE:01", true)
        )
        // Even if HTML hardcodes curNum="0", slot 0/1 must not collide with existing rule .1 -> picks 2
        val htmlZero = """<input type="hidden" name="curNum" value="0">"""
        assertEquals(0, Gs3101Protocol.parseAddMacFilterCurNum(htmlZero))
        assertEquals(2, Gs3101Protocol.computeNextMacFilterCurNum(oneBased, htmlZero))

        val zeroBased = listOf(
            com.example.data.model.MacFilterRule(0, "MacFilter_Entry0", "PhoneA", "AA:BB:CC:DD:EE:01", true),
            com.example.data.model.MacFilterRule(1, "MacFilter_Entry1", "PhoneB", "AA:BB:CC:DD:EE:02", true)
        )
        assertEquals(2, Gs3101Protocol.computeNextMacFilterCurNum(zeroBased, htmlZero))

        val noDomain = listOf(
            com.example.data.model.MacFilterRule(0, "", "PhoneA", "AA:BB:CC:DD:EE:01", true),
            com.example.data.model.MacFilterRule(1, "", "PhoneB", "AA:BB:CC:DD:EE:02", true)
        )
        assertEquals(2, Gs3101Protocol.computeNextMacFilterCurNum(noDomain, htmlZero))
    }

    @Test
    fun ensureUniqueRuleName_appendsMacSuffixOnDuplicate() {
        val existing = listOf(
            com.example.data.model.MacFilterRule(0, "Entry0", "Android", "AA:BB:CC:DD:EE:01", true)
        )
        val unique = Gs3101Protocol.ensureUniqueRuleName("Android", "11:22:33:44:55:FF", existing)
        assertEquals("Android_55FF", unique)
        assertTrue(unique.length <= Gs3101Protocol.MAX_RULE_NAME_LENGTH)
    }
}
