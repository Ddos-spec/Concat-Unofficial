package org.standalones.concat.spike

import android.net.Uri
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import java.io.File
import kotlin.math.abs
import uniffi.concat_mobile.ClipView
import uniffi.concat_mobile.EditOps
import uniffi.concat_mobile.HardwareExporter

/** Muted second decoder: the existing engine remains the clock and audio authority. */
@OptIn(UnstableApi::class)
@Composable
internal fun ColorEffectPreview(
    clip: ClipView,
    position: Double,
    playing: Boolean,
    onVisible: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val player = remember(context, clip.sourcePath) {
        ExoPlayer.Builder(context).build().apply {
            volume = 0f
            trackSelectionParameters = trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true).build()
        }
    }
    var ready by remember(player) { mutableStateOf(false) }
    var failed by remember(player) { mutableStateOf(false) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onRenderedFirstFrame() { if (!failed) ready = true }
            override fun onPlayerError(error: PlaybackException) { failed = true; ready = false }
        }
        player.addListener(listener)
        onDispose {
            onVisible(false)
            player.removeListener(listener)
            player.release()
        }
    }
    LaunchedEffect(ready, failed) { onVisible(ready && !failed) }
    LaunchedEffect(clip.sourcePath) {
        ready = false
        failed = false
        player.setMediaItem(MediaItem.fromUri(Uri.fromFile(File(clip.sourcePath))))
        player.prepare()
    }
    LaunchedEffect(clip.brightness, clip.contrast, clip.saturation, clip.adjust, clip.filterName, clip.filterIntensity) {
        runCatching { player.setVideoEffects(HardwareExporter.clipColorEffects(clip)) }
            .onFailure { failed = true; ready = false }
        if (!failed && !playing) player.seekTo(player.currentPosition)
    }
    LaunchedEffect(position, playing, clip.id, clip.start, clip.sourceOffset, clip.playbackRate, clip.pitchPreserve, failed) {
        if (!failed) {
            val sourceMs = (EditOps.sampleSourceTime(clip, (position - clip.start).coerceAtLeast(0.0)) * 1000).toLong().coerceAtLeast(0)
            if (abs(player.currentPosition - sourceMs) > if (playing) 250L else 35L) player.seekTo(sourceMs)
            val speed = clip.playbackRate.toFloat().coerceIn(.25f, 4f)
            if (player.playbackParameters.speed != speed) player.playbackParameters = PlaybackParameters(speed)
            player.playWhenReady = playing
        }
    }
    key(player) {
        AndroidView(
            modifier = Modifier.fillMaxSize().alpha(if (ready && !failed) 1f else 0f),
            factory = { ctx -> TextureView(ctx).also { player.setVideoTextureView(it) } },
        )
    }
}
