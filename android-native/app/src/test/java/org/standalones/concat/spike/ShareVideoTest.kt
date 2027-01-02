// SPDX-License-Identifier: AGPL-3.0-or-later

package org.standalones.concat.spike

import android.content.Intent
import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ShareVideoTest {
    @Test fun theVideoGoesAlongWithPermissionToReadIt() {
        val video = Uri.parse("content://media/external/video/media/7")
        val intent = ShareVideo.intent(video)
        assertEquals(Intent.ACTION_SEND, intent.action)
        assertEquals("video/mp4", intent.type)
        assertEquals(video, intent.clipData?.getItemAt(0)?.uri)
        assertTrue(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
    }

    @Test fun sharingOpensTheSystemsListOfApps() {
        val screen = Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        val video = Uri.parse("content://media/external/video/media/7")
        ShareVideo.toApps(screen, video)
        val started = shadowOf(screen).nextStartedActivity
        assertEquals(Intent.ACTION_CHOOSER, started.action)
        @Suppress("DEPRECATION")
        val sent = started.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertEquals(Intent.ACTION_SEND, sent.action)
        assertEquals("video/mp4", sent.type)
    }
}
