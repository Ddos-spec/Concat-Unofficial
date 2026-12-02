package org.standalones.concat.spike

import java.net.URL
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TemplateCutDetectorUrlTest {
    @Test
    fun acceptsOnlyHttpsOriginsWithinAllowedDomainBoundaries() {
        listOf(
            "https://capcut.com/video",
            "https://cdn.capcut.com/video",
            "https://CDN.CAPCUTSTATIC.COM.:443/video",
            "https://video.tiktokcdn.com/video",
        ).forEach { assertTrue(it, TemplateCutDetector.isAllowedPreviewUrl(URL(it))) }

        listOf(
            "https://evilcapcut.com/video",
            "https://capcut.com.attacker.example/video",
            "https://eviltiktokcdn.com/video",
            "http://capcut.com/video",
            "https://user@capcut.com/video",
            "https://capcut.com:8443/video",
        ).forEach { assertFalse(it, TemplateCutDetector.isAllowedPreviewUrl(URL(it))) }
    }
}
