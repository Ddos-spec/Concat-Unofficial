package org.standalones.concat.spike

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import uniffi.concat_mobile.EditOps
import uniffi.concat_mobile.StickerAsset
import uniffi.concat_mobile.StickerAssets
import uniffi.concat_mobile.StickerPlacement
import uniffi.concat_mobile.TextOverlayItem
import uniffi.concat_mobile.stickerPlacement

@Composable
internal fun StickerPreviewLayer(items: List<TextOverlayItem>, position: Double, modifier: Modifier = Modifier) {
    val stickers = remember(items) { items.mapNotNull { item -> item.stickerPlacement?.let { item to it } } }
    if (stickers.isEmpty()) return
    Canvas(modifier.clipToBounds()) {
        for ((item, placement) in stickers) {
            val opacity = EditOps.textOpacity(item, position).toFloat()
            StickerAssets.draw(
                drawContext.canvas.nativeCanvas,
                placement.asset,
                size.width * placement.x,
                size.height * placement.y,
                size.minDimension * placement.scale,
                opacity,
            )
        }
    }
}

@Composable
private fun StickerArtwork(asset: StickerAsset, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        StickerAssets.draw(drawContext.canvas.nativeCanvas, asset, size.width / 2f, size.height / 2f, size.minDimension, 1f)
    }
}

@Composable
internal fun StickerEditorDialog(
    initial: TextOverlayItem?,
    canvasAspect: Float,
    maxDuration: Double,
    onDismiss: () -> Unit,
    onSave: (StickerPlacement, Double) -> Unit,
    onDelete: (() -> Unit)?,
) {
    val initialPlacement = remember(initial?.id) { initial?.stickerPlacement ?: StickerPlacement(StickerAsset.STAR) }
    val limit = maxDuration.toFloat().coerceIn(0.1f, 3600f)
    val minimum = minOf(0.2f, limit)
    var placement by remember(initial?.id) { mutableStateOf(initialPlacement) }
    var duration by remember(initial?.id, limit) {
        mutableFloatStateOf((initial?.durationSec ?: 2.0).toFloat().coerceIn(minimum, limit))
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "Tambahkan stiker" else "Edit stiker") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                for (row in StickerAsset.entries.chunked(3)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (asset in row) {
                            val selected = asset == placement.asset
                            val shape = RoundedCornerShape(10.dp)
                            Column(
                                modifier = Modifier.weight(1f)
                                    .border(1.dp, if (selected) CapCutActionTeal else Color(0xFF536171), shape)
                                    .clickable(role = Role.Button) { placement = placement.copy(asset = asset) }
                                    .padding(vertical = 8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                StickerArtwork(asset, Modifier.size(34.dp))
                                Text(asset.title, fontSize = 12.sp, maxLines = 1)
                            }
                        }
                    }
                }
                Box(
                    Modifier.fillMaxWidth().aspectRatio(canvasAspect.coerceIn(0.85f, 2.2f))
                        .background(Color(0xFF182533), RoundedCornerShape(10.dp)),
                ) {
                    Canvas(Modifier.matchParentSize().clipToBounds().testTag("sticker-position-preview")) {
                        StickerAssets.draw(drawContext.canvas.nativeCanvas, placement.asset,
                            size.width * placement.x, size.height * placement.y, size.minDimension * placement.scale, 1f)
                    }
                }
                Text("Posisi horizontal", fontSize = 12.sp)
                Slider(value = placement.x, onValueChange = { placement = placement.copy(x = it) })
                Text("Posisi vertikal", fontSize = 12.sp)
                Slider(value = placement.y, onValueChange = { placement = placement.copy(y = it) })
                Text("Ukuran", fontSize = 12.sp)
                Slider(value = placement.scale, onValueChange = { placement = placement.copy(scale = it) }, valueRange = 0.1f..0.65f)
                Text("Durasi ${"%.1f".format(duration)} dtk", fontSize = 12.sp)
                if (limit > minimum) Slider(value = duration, onValueChange = { duration = it }, valueRange = minimum..limit)
                if (onDelete != null) TextButton(onClick = onDelete) { Text("Hapus stiker") }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(placement, duration.toDouble()) }) {
                Text(if (initial == null) "Tambahkan" else "Simpan")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Batal") } },
    )
}
