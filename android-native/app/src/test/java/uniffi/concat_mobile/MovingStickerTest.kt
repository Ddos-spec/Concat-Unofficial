package uniffi.concat_mobile

import android.graphics.Bitmap
import android.graphics.Canvas
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class MovingStickerTest {
    private fun drawn(asset: StickerAsset, seconds: Double): Bitmap =
        Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888).also {
            StickerAssets.draw(Canvas(it), asset, 48f, 48f, 96f, 1f, seconds)
        }

    @Test
    fun everyMovingStickerShowsSomethingAndChangesWithTime() {
        val moving = StickerAsset.entries.filter { it.moving }
        assertEquals(8, moving.size)
        for (asset in moving) {
            val first = drawn(asset, 0.1)
            val later = drawn(asset, 0.75)
            val blank = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
            assertFalse("${asset.key} is empty", first.sameAs(blank))
            assertFalse("${asset.key} stands still", first.sameAs(later))
            assertTrue("${asset.key} is not repeatable", first.sameAs(drawn(asset, 0.1)))
        }
    }

    @Test
    fun aStillStickerIsTheSameAtAnyMoment() {
        assertTrue(drawn(StickerAsset.STAR, 0.0).sameAs(drawn(StickerAsset.STAR, 3.0)))
    }

    @Test
    fun theHeartThumpsTwiceThenRests() {
        assertTrue(MovingSticker.thump(0.1 / 1.2) > 1.1f)
        assertTrue(MovingSticker.thump(0.34 / 1.2) > 1.1f)
        assertEquals(1f, MovingSticker.thump(0.7 / 1.2), 0f)
    }

    @Test
    fun aMovingStickerKeepsItsKeyInTheDraft() {
        val placement = StickerPlacement(StickerAsset.CONFETTI, 0.5f, 0.4f, 0.3f)
        assertEquals(placement, StickerPlacement.decode(placement.encode()))
    }
}
