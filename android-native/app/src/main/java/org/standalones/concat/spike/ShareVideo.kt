// SPDX-License-Identifier: AGPL-3.0-or-later

package org.standalones.concat.spike

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri

/** Hands a finished export to the CapCut app, where the user's own CapCut
 * account and its library apply. Nothing is taken out of CapCut. */
internal object ShareVideo {
    const val CAPCUT = "com.lemon.lvoverseas"

    fun intent(video: Uri): Intent = Intent(Intent.ACTION_SEND).apply {
        type = "video/mp4"
        putExtra(Intent.EXTRA_STREAM, video)
        clipData = ClipData.newRawUri("video", video)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    /** The system's list of apps that take a video: the social apps installed on this phone. */
    fun toApps(context: Context, video: Uri) {
        context.startActivity(Intent.createChooser(intent(video), "Bagikan video"))
    }

    /** CapCut when it is installed, otherwise the system's list of apps. */
    fun toCapCut(context: Context, video: Uri) {
        try {
            context.startActivity(intent(video).setPackage(CAPCUT))
        } catch (_: ActivityNotFoundException) {
            context.startActivity(Intent.createChooser(intent(video), "Bagikan video"))
        }
    }
}
