package uniffi.concat_mobile

import org.junit.Assert.assertEquals
import org.junit.Test

class KeyframeEaseTest {
    private val keys = listOf(0.0 to 0.0, 2.0 to 1.0)

    @Test
    fun eachEasingBendsTheMiddleAndKeepsTheEnds() {
        assertEquals(0.25, EditOps.keyed(keys, 0.5, 9.0), 1e-9)
        assertEquals(0.15625, EditOps.keyed(keys, 0.5, 9.0, "both"), 1e-9)
        assertEquals(0.0625, EditOps.keyed(keys, 0.5, 9.0, "in"), 1e-9)
        assertEquals(0.4375, EditOps.keyed(keys, 0.5, 9.0, "out"), 1e-9)
        for (ease in EditOps.easings.keys) {
            assertEquals(0.0, EditOps.keyed(keys, 0.0, 9.0, ease), 1e-9)
            assertEquals(1.0, EditOps.keyed(keys, 2.0, 9.0, ease), 1e-9)
        }
    }
}
