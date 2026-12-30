package org.standalones.concat.spike

import java.io.File
import kotlin.math.min
import uniffi.concat_mobile.ClipView
import uniffi.concat_mobile.SoundSync

/** The most of one recording that is listened to, and the furthest apart two may have started. */
private const val LISTEN = 300.0

/** Where [moving] was heard against [reference]. Reads audio, so call it off the main thread. */
internal fun soundLag(reference: ClipView, moving: ClipView): SoundSync.Lag? {
    fun heard(clip: ClipView) =
        CaptionAudio.decodeLong(File(clip.sourcePath), clip.sourceOffset, min(clip.duration, LISTEN))
    return SoundSync.lag(heard(reference), heard(moving), LocalWhisper.SAMPLE_RATE, LISTEN)
}
