package org.standalones.concat.spike

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CapCutShareTest {
    @Test fun acceptsRealDomainAndSharedText() {
        assertEquals("https://www.capcut.com/t/abc", parseCapCutShare("Try https://www.capcut.com/t/abc!"))
        assertEquals("https://capcut.com/template/123", parseCapCutShare("https://capcut.com/template/123"))
    }

    @Test fun refusesUntrustedAuthority() {
        listOf("https://capcut.com.attacker.invalid/t/a",
            "https://capcut.com@attacker.invalid/t/a",
            "https://attacker.invalid@capcut.com/t/a",
            "https://capcut.com:8443/t/a",
            "http://capcut.com/t/a", "file:///tmp/anything").forEach {
            assertNull(parseCapCutShare(it))
        }
    }
}
