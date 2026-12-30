package org.standalones.concat.spike

import java.io.File
import kotlin.math.max
import kotlin.math.min
import uniffi.concat_mobile.AudioItem
import uniffi.concat_mobile.Ducking
import uniffi.concat_mobile.EditOps
import uniffi.concat_mobile.EditProject
import uniffi.concat_mobile.MediaKind

private class Spoken(val path: String, val start: Double, val duration: Double, val offset: Double, val rate: Double)

/**
 * Where the clips' own sound and voice recordings speak while [music] plays, in seconds from the
 * start of [music]. Reads audio, so call it off the main thread.
 */
internal fun speechUnder(project: EditProject, music: AudioItem): List<Pair<Double, Double>> {
    val clips = project.clips
        .filter { !it.off && !it.reversed && !it.frozen && !MediaKind.isPhoto(it.sourcePath) && EditOps.peakVolume(it) > 0.001 }
        .map { Spoken(it.sourcePath, it.start, it.duration, it.sourceOffset, it.playbackRate) }
    val recordings = project.audios
        .filter { it.id != music.id && File(it.sourcePath).name.contains("rec_") }
        .map { Spoken(it.sourcePath, it.start, it.duration, it.sourceOffset, it.playbackRate) }
    return (clips + recordings).flatMap { source ->
        val from = max(source.start, music.start)
        val to = min(source.start + source.duration, music.start + music.duration)
        if (to - from < 0.2) return@flatMap emptyList()
        // A source without a sound track fails to decode and simply has no speech.
        val samples = runCatching {
            CaptionAudio.decodeLong(File(source.path), source.offset + (from - source.start) * source.rate, (to - from) * source.rate)
        }.getOrNull() ?: return@flatMap emptyList()
        Ducking.speech(samples, LocalWhisper.SAMPLE_RATE).map { (begin, end) ->
            from + begin / source.rate - music.start to from + end / source.rate - music.start
        }
    }
}
