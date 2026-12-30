package org.standalones.concat.spike

import android.media.MediaMetadataRetriever
import android.net.Uri
import android.widget.Toast
import android.widget.VideoView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.io.File
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.concat_mobile.BinItem
import uniffi.concat_mobile.EditProject
import uniffi.concat_mobile.FrameCache
import uniffi.concat_mobile.MediaBin

internal fun mediaSeconds(file: File): Double {
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(file.absolutePath)
        (retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L) / 1000.0
    } catch (_: Exception) {
        0.0
    } finally {
        runCatching { retriever.release() }
    }
}

/** Everything imported so far; files without a readable length are left out. */
private fun binItems(folder: File): List<BinItem> = folder.listFiles().orEmpty().filter { it.isFile }.mapNotNull { file ->
    val kind = MediaBin.kindOf(file.name)
    val seconds = if (kind == BinItem.Kind.PHOTO) 0.0 else mediaSeconds(file)
    if (kind != BinItem.Kind.PHOTO && seconds <= 0.0) null
    else BinItem(file.absolutePath, file.name.substringAfter('_'), kind, file.lastModified(), seconds)
}

private fun clock(seconds: Double) = "%d:%04.1f".format(Locale.US, (seconds / 60).toInt(), seconds % 60)

/** The media bin: imported files, sorted and filtered, each previewed and marked before placing. */
@Composable
internal fun MediaBinDialog(
    project: EditProject,
    position: Double,
    onCopyIn: (Uri) -> File,
    onEdit: (Boolean, (EditProject) -> EditProject) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var revision by remember { mutableIntStateOf(0) }
    var kind by remember { mutableStateOf<BinItem.Kind?>(null) }
    var sort by remember { mutableStateOf(MediaBin.Sort.NEWEST) }
    var opened by remember { mutableStateOf<BinItem?>(null) }
    val library by produceState(emptyList<BinItem>(), revision) {
        value = withContext(Dispatchers.IO) { binItems(File(context.filesDir, "media")) }
    }
    val used = remember(project) { (project.clips.map { it.sourcePath } + project.audios.map { it.sourcePath }).toSet() }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris ->
        scope.launch {
            val failed = withContext(Dispatchers.IO) { uris.count { runCatching { onCopyIn(it) }.isFailure } }
            if (failed > 0) Toast.makeText(context, "$failed media gagal diimpor.", Toast.LENGTH_LONG).show()
            revision++
        }
    }

    Dialog(onDismissRequest = { if (opened != null) opened = null else onDismiss() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(StudioSurface).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Bin media", color = Color.White, fontSize = 16.sp)
                Text("✕", color = Color.White, fontSize = 18.sp, modifier = Modifier.clickable { onDismiss() }.padding(8.dp))
            }
            val item = opened
            if (item != null) {
                BinPreview(item, position, onEdit, onBack = { opened = null }, onPlaced = onDismiss)
            } else {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StudioActionPill("Impor media", false) {
                        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                    }
                    StudioActionPill("Semua", kind == null) { kind = null }
                    BinItem.Kind.entries.forEach { one -> StudioActionPill(one.label, kind == one) { kind = one } }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MediaBin.Sort.entries.forEach { one -> StudioActionPill(one.label, sort == one) { sort = one } }
                }
                val shown = MediaBin.shown(library, kind, sort)
                if (shown.isEmpty()) Text("Belum ada media di sini.", color = StudioMuted, fontSize = 12.sp)
                LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(shown, key = { it.path }) { one ->
                        Column(Modifier.clickable { opened = one }) {
                            Box(Modifier.fillMaxWidth().aspectRatio(1f).background(StudioElevated), contentAlignment = Alignment.Center) {
                                BinPicture(one)
                                if (one.path in used) {
                                    Text("Dipakai", color = Color.White, fontSize = 9.sp, modifier = Modifier.align(Alignment.TopStart).background(Color.Black).padding(2.dp))
                                }
                            }
                            Text(one.name, color = Color.White, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (one.seconds > 0) Text(clock(one.seconds), color = StudioMuted, fontSize = 10.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BinPicture(item: BinItem) {
    if (item.kind == BinItem.Kind.AUDIO) {
        Text("♪", color = StudioMuted, fontSize = 28.sp)
        return
    }
    val picture by produceState<android.graphics.Bitmap?>(null, item.path) {
        value = withContext(Dispatchers.IO) {
            val cache = FrameCache(1)
            try {
                cache.frame(item.path, item.seconds / 3.0, 240)
            } finally {
                cache.close()
            }
        }
    }
    picture?.let { Image(it.asImageBitmap(), contentDescription = item.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
}

/** One file up close: play it, mark where it starts and ends, and put that stretch down. */
@Composable
private fun BinPreview(
    item: BinItem,
    position: Double,
    onEdit: (Boolean, (EditProject) -> EditProject) -> Unit,
    onBack: () -> Unit,
    onPlaced: () -> Unit,
) {
    var from by remember(item.path) { mutableStateOf(0f) }
    var to by remember(item.path) { mutableStateOf(item.seconds.toFloat()) }
    var playing by remember(item.path) { mutableStateOf(false) }
    var player by remember(item.path) { mutableStateOf<VideoView?>(null) }
    val timed = item.kind != BinItem.Kind.PHOTO

    LaunchedEffect(playing) {
        val view = player ?: return@LaunchedEffect
        if (!playing) {
            view.pause()
            return@LaunchedEffect
        }
        view.seekTo((from * 1000).toInt())
        view.start()
        do {
            delay(50)
        } while (view.currentPosition < to * 1000 && view.isPlaying)
        view.pause()
        playing = false
    }

    Box(Modifier.fillMaxWidth().height(260.dp).background(Color.Black), contentAlignment = Alignment.Center) {
        if (timed) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { context ->
                    VideoView(context).apply {
                        setVideoPath(item.path)
                        setOnPreparedListener { seekTo(1) }
                        player = this
                    }
                },
            )
        } else {
            BinPicture(item)
        }
    }
    Text(item.name, color = Color.White, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    if (timed) {
        val end = item.seconds.toFloat()
        EditorSliderRow("Masuk", clock(from.toDouble()), from, 0f..end, onChange = {
            from = it.coerceAtMost(to - 0.1f).coerceAtLeast(0f)
            playing = false
            player?.seekTo((from * 1000).toInt())
        })
        EditorSliderRow("Keluar", clock(to.toDouble()), to, 0f..end, onChange = {
            to = it.coerceAtLeast(from + 0.1f).coerceAtMost(end)
            playing = false
            player?.seekTo((to * 1000).toInt())
        })
        StudioActionPill(if (playing) "Jeda" else "Putar bagian", playing) { playing = !playing }
    }
    Spacer(Modifier.height(4.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        fun place(overlay: Boolean) {
            val start = from.toDouble()
            val end = to.toDouble()
            onEdit(true) { MediaBin.place(it, item, start, end, position, overlay) }
            onPlaced()
        }
        StudioActionPill("Tambah ke timeline", false) { place(false) }
        if (item.kind != BinItem.Kind.AUDIO) StudioActionPill("Jadikan overlay", false) { place(true) }
        StudioActionPill("Kembali", false) { onBack() }
    }
}
