package org.standalones.concat.spike

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.graphics.SurfaceTexture
import android.view.Surface as AndroidSurface
import android.view.TextureView
import android.widget.Toast
import android.widget.VideoView
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import java.io.File
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.concat_mobile.AudioItem
import uniffi.concat_mobile.CapCutTemplateMeta
import uniffi.concat_mobile.ClipAnimation
import uniffi.concat_mobile.ClipAnimationPreset
import uniffi.concat_mobile.ClipView
import uniffi.concat_mobile.ConcatCatalog
import uniffi.concat_mobile.HardwareExporter
import uniffi.concat_mobile.EditOps
import uniffi.concat_mobile.Engine
import uniffi.concat_mobile.TemplateSlot
import uniffi.concat_mobile.TextOverlayItem
import uniffi.concat_mobile.StickerPlacement
import uniffi.concat_mobile.stickerPlacement

/**
 * 1:1 Replica of CapCut Fullscreen Template Detail Screen (`capcut_03_template_detail.png`).
 */
@Composable
internal fun CapCutTemplateDetailPlayerScreen(
    template: CapCutTemplateMeta,
    analyzing: Boolean = false,
    onBack: () -> Unit,
    onUseTemplate: () -> Unit,
) {
    var previewFailed by remember(template.previewVideoUrl) { mutableStateOf(false) }
    var activeVideoView by remember(template.previewVideoUrl) { mutableStateOf<VideoView?>(null) }
    val lifecycleContext = LocalContext.current

    DisposableEffect(lifecycleContext, activeVideoView) {
        val owner = lifecycleContext as? LifecycleOwner
        val obs = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> runCatching { activeVideoView?.pause() }
                Lifecycle.Event.ON_RESUME -> if (!previewFailed) runCatching { activeVideoView?.start() }
                else -> Unit
            }
        }
        owner?.lifecycle?.addObserver(obs)
        onDispose { owner?.lifecycle?.removeObserver(obs) }
    }

    DisposableEffect(template.previewVideoUrl) {
        onDispose {
            runCatching { activeVideoView?.stopPlayback() }
            activeVideoView = null
        }
    }

    Box(Modifier.fillMaxSize().background(StudioBlack)) {
        // Only play the preview supplied by the resolved template.
        if (!previewFailed && (template.previewVideoUrl.startsWith("https://") || template.previewVideoUrl.startsWith("http://"))) {
            key(template.previewVideoUrl) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { context ->
                        VideoView(context).apply {
                            activeVideoView = this
                            setOnErrorListener { _, _, _ ->
                                previewFailed = true
                                true
                            }
                            setVideoURI(Uri.parse(template.previewVideoUrl))
                            setOnPreparedListener { player -> player.isLooping = true; start() }
                        }
                    },
                )
            }
        } else {
            Text(
                "Pratinjau tidak tersedia",
                color = StudioMuted,
                modifier = Modifier.align(Alignment.Center),
                fontSize = 14.sp,
            )
        }

        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color(0x55000000), Color.Transparent, Color(0xCC000000))
                    )
                )
        )

        // Top Back Chevron
        Box(
            Modifier
                .align(Alignment.TopStart)
                .padding(16.dp)
                .size(40.dp)
                .clickable { onBack() },
            contentAlignment = Alignment.Center,
        ) {
            Text("‹", color = Color.White, fontSize = 32.sp, fontWeight = FontWeight.Light)
        }

        // Bottom Info & "Gunakan template" Teal Button
        Column(
            Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (template.author.isNotBlank()) {
                Text(
                    template.author,
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (template.usageText.isNotBlank()) {
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(Color(0x66000000))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        CapCutIcons.ScissorsNav(size = 11.dp, color = Color.White)
                        Text(template.usageText.replace(" uses", ""), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    }
                }
                if (template.likeCount >= 0) {
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(Color(0x66000000))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        CapCutIcons.HeartOutline(size = 11.dp)
                        Text(formatCount(template.likeCount), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    }
                }
                Row(
                    Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color(0x66000000))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(formatTimecode(template.totalDurationSec), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                }
                Row(
                    Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color(0x66000000))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("${template.segmentCount} Klip", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                }
            }

            Box(
                Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (analyzing) StudioElevated else CapCutActionTeal)
                    .clickable(enabled = !analyzing) { onUseTemplate() },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    if (analyzing) "Menganalisis template…" else "Gunakan template",
                    color = if (analyzing) Color.White else InkBlack,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

/**
 * 1:1 Replica of CapCut Slot Media Picker Screen (`capcut_04_template_clip_slots.png`).
 */
@Composable
internal fun CapCutCleanSlotPickerScreen(
    template: CapCutTemplateMeta,
    slots: List<TemplateSlot>,
    activeSlotCursor: Int,
    applying: Boolean = false,
    onSelectSlotCursor: (Int) -> Unit,
    onClose: () -> Unit,
    onPickVideo: () -> Unit,
    onClearSlot: (Int) -> Unit,
    onNextStep: () -> Unit,
) {
    Column(Modifier.fillMaxSize().background(StudioBlack)) {
        // 1. Header: [✕]   [Pilih Media]
        Row(
            Modifier.fillMaxWidth().height(54.dp).padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "✕",
                color = if (applying) StudioMuted else Color.White,
                fontSize = 20.sp,
                modifier = Modifier.clickable(enabled = !applying) { onClose() }.padding(8.dp),
            )
            Text(
                "Pilih Media",
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.width(28.dp))
        }

        // Android's photo picker supplies actual videos and handles scoped-storage access.
        Column(
            Modifier.weight(1f).fillMaxWidth().padding(horizontal = 24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("Pilih video untuk slot ${activeSlotCursor + 1}", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Text("Video dipilih dari galeri perangkat", color = StudioMuted, fontSize = 13.sp)
            Spacer(Modifier.height(20.dp))
            Box(
                Modifier.clip(RoundedCornerShape(8.dp)).background(if (applying) StudioElevated else CapCutActionTeal)
                    .clickable(enabled = !applying) { onPickVideo() }.padding(horizontal = 24.dp, vertical = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text("Buka galeri", color = if (applying) StudioMuted else InkBlack, fontWeight = FontWeight.Bold)
            }
        }

        // 4. Bottom Slot Tray (`1: 9,2s`, `2: 3,0s`, `3: 2,0s`, `4: 4,0s`, `5: 2,8s` + "Pilih 5 item" + "Berikutnya")
        Column(
            Modifier.fillMaxWidth().background(StudioBlack).padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                for ((idx, slot) in slots.withIndex()) {
                    val isSelected = activeSlotCursor == idx
                    val filled = slot.assignedFile != null
                    Box(
                        Modifier
                            .size(width = 68.dp, height = 68.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(StudioSurface)
                            .border(
                                width = if (isSelected) 2.dp else 0.dp,
                                color = if (isSelected) Color.White else Color.Transparent,
                                shape = RoundedCornerShape(10.dp),
                            )
                            .clickable(enabled = !applying) { onSelectSlotCursor(idx) },
                    ) {
                        if (filled) {
                            Box(Modifier.fillMaxSize().background(StudioElevated))
                            Text(
                                slot.assignedName,
                                modifier = Modifier.align(Alignment.BottomCenter).padding(horizontal = 4.dp, vertical = 5.dp),
                                color = Color.White,
                                fontSize = 9.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Box(
                                Modifier.align(Alignment.TopEnd).padding(4.dp).size(20.dp)
                                    .clip(CircleShape).background(Color(0xAA000000))
                                    .clickable(enabled = !applying) { onClearSlot(idx) },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text("×", color = Color.White, fontSize = 13.sp)
                            }
                        }

                        Box(
                            Modifier
                                .align(Alignment.TopStart)
                                .padding(5.dp)
                                .size(18.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(Color(0x88000000)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("${slot.index}", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }

                        Text(
                            "${"%.1f".format(slot.durationSec).replace('.', ',')}s",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.align(Alignment.Center),
                        )


                    }
                }
            }

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val filledCount = slots.count { it.assignedFile != null }
                Text(
                    if (filledCount == 0) "Pilih ${slots.size} item" else "$filledCount item dipilih",
                    color = StudioMuted,
                    fontSize = 13.sp,
                )

                Box(
                    Modifier
                        .height(42.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (!applying && slots.isNotEmpty() && filledCount == slots.size) CapCutActionTeal else StudioElevated)
                        .clickable(enabled = !applying && slots.isNotEmpty() && filledCount == slots.size) { onNextStep() }
                        .padding(horizontal = 22.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        if (applying) "Menyiapkan…" else "Berikutnya",
                        color = if (!applying && slots.isNotEmpty() && filledCount == slots.size) InkBlack else Color(0xFFBBBBBF),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    }
}

/** 1823550 -> "1.8M", 164300 -> "164.3K", 908 -> "908". */
private fun formatCount(n: Long): String = when {
    n >= 1_000_000 -> String.format(java.util.Locale.US, "%.1fM", n / 1_000_000.0).replace(".0M", "M")
    n >= 1_000 -> String.format(java.util.Locale.US, "%.1fK", n / 1_000.0).replace(".0K", "K")
    else -> n.toString()
}
