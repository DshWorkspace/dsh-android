package dev.dsh.mobile

import org.junit.Assert.*
import org.junit.Test

class EndpointTest {
    @Test fun keepsFirstLoginAndDropsSecretsOnRestart() {
        val full = "http://192.168.0.1:3080/dsh/?key=secret&mode=acp%3Afixture#token=secret"
        val target = Endpoint.fromInput(" $full ")!!
        assertEquals(full, target.url)
        assertEquals("http://192.168.0.1:3080/dsh/?mode=acp%3Afixture", target.home)
        assertTrue(target.cleartext)
        assertEquals("http://192.168.0.1:3080/", Endpoint.fromInput("192.168.0.1:3080")?.home)
        assertEquals("https://example.com/", Endpoint.fromInput("example.com")?.home)
        assertEquals("http://[::1]:3080/", Endpoint.fromInput("[::1]:3080")?.home)
    }

    @Test fun sameOriginChecksSchemeHostAndEffectivePort() {
        val target = Endpoint.parse("https://EXAMPLE.org:443/?mode=codex")!!
        assertTrue(target.owns("https://example.org/session/123"))
        for (url in listOf("http://example.org", "https://example.org.evil.test", "https://example.org:8443",
            "https://example.org@evil.test", "https://other.test@example.org", "https://example.org\\@invalid",
            "example.org", "javascript:alert(1)", "file:///sdcard/log", "intent://foo", "data:text/html,hi")) {
            assertFalse(url, target.owns(url))
        }
    }

    @Test fun rejectsMalformedOrNonWebInput() {
        for (text in listOf("", "http://", "//example.org", "ftp://example.org", "javascript:alert(1)",
            "127.0.0.1:99999", "http://a:0", "http://a:", "bad address", "https://a/%xy")) {
            assertNull(text, Endpoint.fromInput(text))
        }
    }
}
