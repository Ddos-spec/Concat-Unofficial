package uniffi.concat_mobile

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EaseCurveTest {
    private val keys = listOf(0.0 to 0.0, 1.0 to 10.0)
    private fun at(time: Double, ease: String) = EditOps.keyed(keys, time, 0.0, ease)

    @Test fun aStraightCurveIsEvenAndTheEndsStayPut() {
        val straight = EditOps.curveEase(0.33f, 0.33f, 0.67f, 0.67f)
        assertEquals(2.5, at(0.25, straight), 0.01)
        val wild = EditOps.curveEase(0.2f, -0.5f, 0.8f, 1.5f)
        assertEquals(0.0, at(0.0, wild), 1e-6)
        assertEquals(10.0, at(1.0, wild), 1e-6)
        assertTrue("it dips before it rises", at(0.1, wild) < 0.0)
    }

    @Test fun aSlowStartStaysBehindAndTextIsChecked() {
        val slow = EditOps.curveEase(0.9f, 0f, 1f, 1f)
        assertTrue(at(0.5, slow) < 3.0)
        assertArrayEquals(floatArrayOf(0.9f, 0f, 1f, 1f), EditOps.easeHandles(slow), 0f)
        assertTrue(EditOps.isEase(slow) && EditOps.isEase("both"))
        assertNull(EditOps.easeHandles("bez:2,0,0,0"))
        assertFalse(EditOps.isEase("bez:a,b,c,d"))
    }
}
