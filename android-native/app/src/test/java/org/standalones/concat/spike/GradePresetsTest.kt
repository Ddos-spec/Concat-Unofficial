package org.standalones.concat.spike

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import uniffi.concat_mobile.ClipView

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class GradePresetsTest {
    private val context get() = RuntimeEnvironment.getApplication()

    private fun plainClip() = ClipView("c", "c.mp4", 0u, 0.0, 1.0, "c.mp4")

    @Test
    fun aSavedGradeComesBackAndCanBeRemoved() {
        val graded = GradePreset("x", "mono", 0.5f, List(11) { it * 0.1f })
        val clip = graded.applyTo(plainClip())
        val saved = GradePreset.save(context, clip)
        assertEquals(listOf("Preset 1"), saved.map { it.name })
        val loaded = GradePreset.load(context).single()
        assertEquals(GradePreset.of("Preset 1", clip), loaded)
        assertEquals(clip, loaded.applyTo(plainClip()))
        assertTrue(GradePreset.remove(context, "Preset 1").isEmpty())
    }
}
