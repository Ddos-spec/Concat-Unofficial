package uniffi.concat_mobile

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.standalones.concat.spike.RustBridge

class RustBridgeTest {
    @Test
    fun rustBridgeFailsClosedWithoutNativeLibraryOnJvm() {
        assertFalse(RustBridge.available)
        var threw = false
        try {
            RustBridge.validateDocument("{}")
        } catch (e: IllegalStateException) {
            threw = e.message?.contains("unavailable") == true
        }
        assertTrue("Expected IllegalStateException when Rust library is unavailable", threw)
    }
}
