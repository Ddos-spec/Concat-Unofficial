package org.standalones.concat.spike

import android.graphics.Color
import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import uniffi.concat_mobile.ClipView
import uniffi.concat_mobile.EditProject
import uniffi.concat_mobile.TimelineOps
import uniffi.concat_mobile.VideoInfo

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class DrawingTest {
    private val line = DrawnStroke(listOf(Offset(0.1f, 0.5f), Offset(0.9f, 0.5f)), Color.RED, 0.1f, false)

    @Test fun theLinesAreDrawnOnASeeThroughPictureTheShapeOfTheVideo() {
        val bitmap = renderDrawing(listOf(line), 200, 100)
        assertEquals(200, bitmap.width)
        assertEquals(100, bitmap.height)
        assertEquals(Color.RED, bitmap.getPixel(100, 50))
        assertEquals(0, Color.alpha(bitmap.getPixel(5, 5)))
    }

    @Test fun theEraserTakesLinesAway() {
        val rub = DrawnStroke(listOf(Offset(0.5f, 0.5f)), Color.BLACK, 0.3f, true)
        val bitmap = renderDrawing(listOf(line, rub), 200, 100)
        assertEquals(0, Color.alpha(bitmap.getPixel(100, 50)))
        assertEquals(Color.RED, bitmap.getPixel(40, 50))
    }

    @Test fun aDrawingCoversTheWholeFrame() {
        val project = EditProject(
            listOf(ClipView("a", "a", 0u, 0.0, 5.0, "a.mp4")), emptyList(), emptyList(), VideoInfo(720u, 1280u, 30.0),
        )
        val drawn = TimelineOps.addDrawing(project, "d.png", 1.0).clips.single { it.lane != 0u }
        assertEquals(1.0, drawn.zoom, 1e-9)
        assertEquals(1.0, drawn.start, 1e-9)
    }
}
