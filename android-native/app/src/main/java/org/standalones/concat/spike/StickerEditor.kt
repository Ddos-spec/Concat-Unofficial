package org.standalones.concat.spike

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyHorizontalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import uniffi.concat_mobile.EditOps
import uniffi.concat_mobile.PackArt
import uniffi.concat_mobile.StickerAsset
import uniffi.concat_mobile.StickerAssets
import uniffi.concat_mobile.StickerMotion
import uniffi.concat_mobile.StickerPlacement
import uniffi.concat_mobile.TextOverlayItem
import uniffi.concat_mobile.stickerPlacement
import java.util.Locale

internal enum class StickerShapeKind {
    STICKER,
    CALLOUT,
    ARROW,
    BADGE,
}

internal object SvgStickerGenerator {
    private fun escapeXml(text: String): String = buildString(text.length) {
        for (ch in text) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                else -> append(ch)
            }
        }
    }

    fun generateSvg(
        kind: StickerShapeKind,
        label: String = "",
        fillHex: String = "#14B8A6",
        strokeHex: String = "#FFFFFF",
        width: Int = 256,
        height: Int = 256,
    ): String {
        val safeFill = escapeXml(fillHex)
        val safeStroke = escapeXml(strokeHex)
        val safeLabel = escapeXml(label.trim())
        val body = when (kind) {
            StickerShapeKind.STICKER -> buildString {
                append("""<polygon points="128,18 159,84 232,93 178,143 192,216 128,180 64,216 78,143 24,93 97,84" fill="$safeFill" stroke="$safeStroke" stroke-width="10" stroke-linejoin="round"/>""")
                if (safeLabel.isNotEmpty()) {
                    append("""<text x="128" y="138" text-anchor="middle" font-family="sans-serif" font-size="26" font-weight="700" fill="$safeStroke">$safeLabel</text>""")
                }
            }
            StickerShapeKind.CALLOUT -> buildString {
                append("""<path d="M32,44 H224 A20,20 0 0 1 244,64 V168 A20,20 0 0 1 224,188 H114 L72,226 L82,188 H32 A20,20 0 0 1 12,168 V64 A20,20 0 0 1 32,44 Z" fill="$safeFill" stroke="$safeStroke" stroke-width="8" stroke-linejoin="round"/>""")
                if (safeLabel.isNotEmpty()) {
                    append("""<text x="128" y="124" text-anchor="middle" font-family="sans-serif" font-size="28" font-weight="700" fill="$safeStroke">$safeLabel</text>""")
                }
            }
            StickerShapeKind.ARROW -> buildString {
                append("""<path d="M24,100 H144 V56 L232,128 L144,200 V156 H24 Z" fill="$safeFill" stroke="$safeStroke" stroke-width="8" stroke-linejoin="round"/>""")
                if (safeLabel.isNotEmpty()) {
                    append("""<text x="108" y="136" text-anchor="middle" font-family="sans-serif" font-size="22" font-weight="700" fill="$safeStroke">$safeLabel</text>""")
                }
            }
            StickerShapeKind.BADGE -> buildString {
                val badgeText = safeLabel.ifEmpty { "NEW" }
                append("""<rect x="20" y="68" width="216" height="120" rx="60" ry="60" fill="$safeFill" stroke="$safeStroke" stroke-width="10"/>""")
                append("""<text x="128" y="138" text-anchor="middle" font-family="sans-serif" font-size="36" font-weight="800" fill="$safeStroke">$badgeText</text>""")
            }
        }
        return """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 256 256" width="$width" height="$height">$body</svg>"""
    }

    fun assetToSvg(asset: StickerAsset, label: String = asset.title): String {
        val hex = String.format(Locale.ROOT, "#%06X", asset.fill and 0xFFFFFF)
        val kind = when (asset) {
            StickerAsset.ARROW -> StickerShapeKind.ARROW
            StickerAsset.PIN -> StickerShapeKind.CALLOUT
            StickerAsset.CHECK -> StickerShapeKind.BADGE
            else -> StickerShapeKind.STICKER
        }
        return generateSvg(kind = kind, label = label, fillHex = hex)
    }
}

@Composable
private fun StickerArtwork(asset: StickerAsset, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        StickerAssets.draw(drawContext.canvas.nativeCanvas, asset, size.width / 2f, size.height / 2f, size.minDimension, 1f)
    }
}

@Composable
private fun ShapeChoices(assets: List<StickerAsset>, placement: StickerPlacement, onPick: (StickerPlacement) -> Unit) {
    for (row in assets.chunked(3)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (asset in row) {
                val selected = placement.pack == null && asset == placement.asset
                val shape = RoundedCornerShape(10.dp)
                Column(
                    modifier = Modifier.weight(1f)
                        .border(1.dp, if (selected) CapCutActionTeal else Color(0xFF536171), shape)
                        .clickable(role = Role.Button) { onPick(placement.copy(asset = asset, pack = null)) }
                        .padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    StickerArtwork(asset, Modifier.size(34.dp))
                    Text(asset.title, fontSize = 12.sp, maxLines = 1)
                }
            }
            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

@Composable
internal fun StickerEditorDialog(
    initial: TextOverlayItem?,
    canvasAspect: Float,
    maxDuration: Double,
    onDismiss: () -> Unit,
    onSave: (StickerPlacement, Double, String) -> Unit,
    onDelete: (() -> Unit)?,
) {
    val initialPlacement = remember(initial?.id) { initial?.stickerPlacement ?: StickerPlacement(StickerAsset.STAR) }
    val limit = maxDuration.toFloat().coerceIn(0.1f, 3600f)
    val minimum = minOf(0.2f, limit)
    var placement by remember(initial?.id) { mutableStateOf(initialPlacement) }
    var animation by remember(initial?.id) {
        mutableStateOf(initial?.animation?.takeIf { it in StickerMotion.options }.orEmpty())
    }
    var duration by remember(initial?.id, limit) {
        mutableFloatStateOf((initial?.durationSec ?: 2.0).toFloat().coerceIn(minimum, limit))
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "Tambahkan stiker" else "Edit stiker") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ShapeChoices(StickerAsset.entries.filterNot { it.moving }, placement) { placement = it }
                if (PackArt.stickers.isNotEmpty()) {
                    Text("Emoji 3D (${PackArt.stickers.size})", fontSize = 12.sp)
                    LazyHorizontalGrid(
                        rows = GridCells.Fixed(3),
                        modifier = Modifier.fillMaxWidth().height(150.dp).testTag("pack-stickers"),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        items(PackArt.stickers, key = { it.key }) { sticker ->
                            val picture by produceState<ImageBitmap?>(null, sticker.key) {
                                value = withContext(Dispatchers.IO) { PackArt.picture(sticker.key)?.asImageBitmap() }
                            }
                            Box(
                                Modifier.size(46.dp)
                                    .border(1.dp, if (placement.pack == sticker.key) CapCutActionTeal else Color.Transparent,
                                        RoundedCornerShape(8.dp))
                                    .clickable(role = Role.Button) { placement = placement.copy(pack = sticker.key) }
                                    .semantics { contentDescription = sticker.label }
                                    .padding(4.dp),
                            ) {
                                picture?.let { Image(it, contentDescription = null, Modifier.fillMaxSize()) }
                            }
                        }
                    }
                }
                // Below the emoji, which stay where they are when the dialog opens.
                Text("Stiker bergerak", fontSize = 12.sp)
                ShapeChoices(StickerAsset.entries.filter { it.moving }, placement) { placement = it }
                Box(
                    Modifier.fillMaxWidth().aspectRatio(canvasAspect.coerceIn(0.85f, 2.2f))
                        .background(Color(0xFF182533), RoundedCornerShape(10.dp)),
                ) {
                    Canvas(Modifier.matchParentSize().clipToBounds().testTag("sticker-position-preview")) {
                        StickerAssets.draw(drawContext.canvas.nativeCanvas, placement,
                            size.width * placement.x, size.height * placement.y, size.minDimension * placement.scale, 1f)
                    }
                }
                Text("Posisi horizontal", fontSize = 12.sp)
                Slider(value = placement.x, onValueChange = { placement = placement.copy(x = it) })
                Text("Posisi vertikal", fontSize = 12.sp)
                Slider(value = placement.y, onValueChange = { placement = placement.copy(y = it) })
                Text("Ukuran", fontSize = 12.sp)
                Slider(value = placement.scale, onValueChange = { placement = placement.copy(scale = it) }, valueRange = 0.1f..0.65f)
                Text("Animasi", fontSize = 12.sp)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for ((key, label) in StickerMotion.options) {
                        FilterChip(selected = animation == key, onClick = { animation = key }, label = { Text(label) })
                    }
                }
                Text("Durasi ${"%.1f".format(duration)} dtk", fontSize = 12.sp)
                if (limit > minimum) Slider(value = duration, onValueChange = { duration = it }, valueRange = minimum..limit)
                if (onDelete != null) TextButton(onClick = onDelete) { Text("Hapus stiker") }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(placement, duration.toDouble(), animation) }) {
                Text(if (initial == null) "Tambahkan" else "Simpan")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Batal") } },
    )
}
