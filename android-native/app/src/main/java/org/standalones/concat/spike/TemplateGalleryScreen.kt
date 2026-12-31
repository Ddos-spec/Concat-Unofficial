package org.standalones.concat.spike

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlinx.coroutines.delay
import uniffi.concat_mobile.TextOverlayItem
import uniffi.concat_mobile.TransitionCut
import uniffi.concat_mobile.TransitionStyle
import uniffi.concat_mobile.transitionShape

private const val ALL = "Semua"
private const val MINE = "Buatanku"

/** What a card and its preview are drawn from. */
internal data class GalleryTemplate(
    val template: SavedTemplate,
    val cuts: List<TransitionCut> = emptyList(),
    val titles: List<TextOverlayItem> = emptyList(),
    val effects: List<String> = emptyList(),
) {
    val mine get() = !OwnTemplates.isOwn(template.id)
    val category get() = if (mine) MINE else OwnTemplates.category(template.id)
}

/** The user's templates first, then the ones that come with the app. */
internal fun galleryTemplates(saved: List<SavedTemplate>): List<GalleryTemplate> =
    saved.map { GalleryTemplate(it) } + OwnTemplates.all.map {
        val project = OwnTemplates.project(it.id)
        GalleryTemplate(it, project.transitions, project.texts, project.effects)
    }

internal fun galleryCategories(all: List<GalleryTemplate>): List<String> =
    listOf(ALL) + all.map { it.category }.distinct()

internal fun filterTemplates(all: List<GalleryTemplate>, category: String, query: String): List<GalleryTemplate> {
    val needle = query.trim()
    return all.filter { item ->
        (category == ALL || item.category == category) && (needle.isEmpty() ||
            item.template.name.contains(needle, ignoreCase = true) ||
            item.titles.any { it.text.contains(needle, ignoreCase = true) })
    }
}

/** The picture of a template at one moment: [slot] coming in over [before] by [mix]. */
internal data class TemplateFrame(val slot: Int, val before: Int, val mix: Float, val transition: String)

internal fun templateFrame(slots: List<Double>, cuts: List<TransitionCut>, time: Double): TemplateFrame {
    val starts = slots.runningFold(0.0, Double::plus)
    val total = starts.last()
    val at = if (total > 0.0) time.mod(total) else 0.0
    val cut = cuts.firstOrNull { it.duration > 0.0 && at >= it.atSec - it.duration / 2 && at < it.atSec + it.duration / 2 }
    if (cut != null) {
        val next = starts.indexOfFirst { abs(it - cut.atSec) < 1e-6 }
        if (next in 1 until slots.size) {
            val mix = ((at - (cut.atSec - cut.duration / 2)) / cut.duration).toFloat()
            return TemplateFrame(next, next - 1, mix.coerceIn(0f, 1f), cut.type)
        }
    }
    val slot = slots.indices.lastOrNull { starts[it] <= at } ?: 0
    return TemplateFrame(slot, slot, 1f, "")
}

private val slotColors = listOf(
    Color(0xFF3B6EA8) to Color(0xFF1C2E4A), Color(0xFFC4704F) to Color(0xFF5A2A24),
    Color(0xFF4F9B76) to Color(0xFF1E3D31), Color(0xFF8B65B5) to Color(0xFF352451),
    Color(0xFFC9A24B) to Color(0xFF584019), Color(0xFF4E9DA6) to Color(0xFF17393F),
)

/** A stand-in for the user's picture: a colour of its own for every slot, with its number. */
private fun DrawScope.slotPicture(slot: Int, alpha: Float = 1f) {
    val (top, bottom) = slotColors[slot % slotColors.size]
    drawRect(Brush.verticalGradient(listOf(top, bottom)), alpha = alpha)
    drawCircle(Color.White, size.width * 0.2f, Offset(size.width * (0.3f + 0.2f * (slot % 3)), size.height * 0.34f), 0.16f * alpha)
    drawNumber("${slot + 1}", size.height * 0.5f, size.width * 0.2f, alpha * 0.8f)
}

private fun DrawScope.drawNumber(text: String, y: Float, textSize: Float, alpha: Float) {
    drawIntoCanvas { canvas ->
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            this.alpha = (alpha.coerceIn(0f, 1f) * 255).toInt()
            textAlign = android.graphics.Paint.Align.CENTER
            isFakeBoldText = true
            this.textSize = textSize
        }
        // A long title is made smaller until it fits.
        val wide = paint.measureText(text)
        if (wide > size.width * 0.9f) {
            paint.textSize = textSize * size.width * 0.9f / wide
        }
        canvas.nativeCanvas.drawText(text, size.width / 2, y, paint)
    }
}

private fun DrawScope.incoming(frame: TemplateFrame) {
    val mix = frame.mix
    val style = TransitionStyle.entries.firstOrNull { it.key == frame.transition }
    when {
        style == null -> slotPicture(frame.slot)
        style.shaped -> {
            slotPicture(frame.before)
            clipPath(transitionShape(style, mix, size.width, size.height).asComposePath()) { slotPicture(frame.slot) }
        }
        frame.transition.startsWith("fade_") -> {
            val through = if (frame.transition == "fade_white") Color.White else Color.Black
            slotPicture(if (mix < 0.5f) frame.before else frame.slot)
            drawRect(through, alpha = 1f - abs(mix - 0.5f) * 2f)
        }
        frame.transition.startsWith("slide_") -> {
            slotPicture(frame.before)
            val dx = if (frame.transition == "slide_up") 0f else size.width * (1f - mix)
            val dy = if (frame.transition == "slide_left") 0f else size.height * (1f - mix)
            translate(dx, dy) { slotPicture(frame.slot) }
        }
        else -> {
            slotPicture(frame.before)
            if (frame.transition == "zoom") scale(0.6f + 0.4f * mix) { slotPicture(frame.slot, mix) }
            else slotPicture(frame.slot, mix)
        }
    }
}

@Composable
private fun TemplatePicture(item: GalleryTemplate, time: () -> Double, modifier: Modifier) {
    Canvas(modifier.clip(RoundedCornerShape(12.dp))) {
        val now = time()
        clipRect {
            incoming(templateFrame(item.template.slots, item.cuts, now))
            val total = item.template.durationSec
            val at = if (total > 0.0) now.mod(total) else 0.0
            item.titles.firstOrNull { at >= it.startSec && at < it.startSec + it.durationSec }?.let { title ->
                drawNumber(title.text, size.height * title.y.toFloat(), size.width * 0.11f, 1f)
            }
        }
    }
}

internal const val TAB_CAPCUT = "CapCut"
internal const val TAB_OWN = "Templat CipCit"

/** The two halves of the template tab: the search over CapCut's catalogue, and the templates kept here. */
@Composable
internal fun TemplateTabs(selected: String, onSelect: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().background(LightBg).padding(horizontal = 14.dp)) {
        for (name in listOf(TAB_CAPCUT, TAB_OWN)) {
            Box(Modifier.weight(1f).height(40.dp).clickable { onSelect(name) }, contentAlignment = Alignment.Center) {
                Text(
                    name,
                    color = if (name == selected) InkBlack else MutedGray,
                    fontSize = 15.sp,
                    fontWeight = if (name == selected) FontWeight.Bold else FontWeight.Medium,
                )
            }
        }
    }
}

/** The app's templates and the user's, drawn here, nothing fetched. */
@Composable
internal fun TemplateGalleryScreen(
    saved: List<SavedTemplate>,
    onUse: (String) -> Unit,
    onDelete: (String) -> Unit,
    onOpenAutoCut: () -> Unit,
    onTemplateFromVideo: () -> Unit,
    onNavigateTab: (String) -> Unit,
) {
    val all = remember(saved) { galleryTemplates(saved) }
    var category by rememberSaveable { mutableStateOf(ALL) }
    var query by rememberSaveable { mutableStateOf("") }
    var openId by rememberSaveable { mutableStateOf<String?>(null) }
    val categories = galleryCategories(all)
    val open = all.firstOrNull { it.template.id == openId }
    if (open != null) {
        BackHandler { openId = null }
        TemplateDetail(open, onBack = { openId = null }, onUse = { onUse(open.template.id) }, onDelete = {
            openId = null
            onDelete(open.template.id)
        })
        return
    }
    Column(Modifier.fillMaxSize().background(LightBg)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(10.dp)).background(LightCardGray)
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (query.isEmpty()) Text("Cari templat", color = MutedGray, fontSize = 15.sp)
                BasicTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    textStyle = TextStyle(color = InkBlack, fontSize = 15.sp),
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Kotak cari templat" },
                )
            }
            Column(Modifier.clickable { onTemplateFromVideo() }, horizontalAlignment = Alignment.CenterHorizontally) {
                CapCutIcons.TemplateCardsNav(size = 22.dp, color = InkBlack)
                Text("Dari videoku", color = InkBlack, fontSize = 10.sp)
            }
            Column(Modifier.clickable { onOpenAutoCut() }, horizontalAlignment = Alignment.CenterHorizontally) {
                CapCutIcons.AutoCut(size = 22.dp, color = InkBlack)
                Text("AutoCut", color = InkBlack, fontSize = 10.sp)
            }
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (name in categories) {
                val active = name == category
                Box(
                    Modifier.height(36.dp).clip(RoundedCornerShape(8.dp))
                        .background(if (active) InkBlack else LightCardGray)
                        .clickable { category = name }.padding(horizontal = 14.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(name, color = if (active) Color.White else InkBlack, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
        // A category whose last template was deleted falls back to all of them.
        val shown = filterTemplates(all, if (category in categories) category else ALL, query)
        if (shown.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text("Tidak ada templat yang cocok.", color = MutedGray, fontSize = 13.sp)
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                items(shown, key = { it.template.id }) { item ->
                    Column(
                        Modifier.clickable { openId = item.template.id }
                            .semantics { contentDescription = "Lihat templat ${item.template.name}" },
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        // Still in the grid, at a moment inside the first slot.
                        TemplatePicture(item, { item.template.slots.first() / 2 }, Modifier.fillMaxWidth().aspectRatio(9f / 16f))
                        Text(item.template.name, color = InkBlack, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(slotSummary(item.template), color = MutedGray, fontSize = 11.sp)
                    }
                }
            }
        }
        CapCutLightBottomBar(activeTab = "Template", onSelectTab = onNavigateTab)
    }
}

private fun slotSummary(template: SavedTemplate) = "${template.slots.size} media  |  %.1f dtk".format(template.durationSec)

/** One template playing, what goes into it, and the button that asks for the media. */
@Composable
private fun TemplateDetail(item: GalleryTemplate, onBack: () -> Unit, onUse: () -> Unit, onDelete: () -> Unit) {
    var time by remember(item.template.id) { mutableStateOf(0.0) }
    LaunchedEffect(item.template.id) {
        while (true) {
            delay(40)
            time += 0.04
        }
    }
    Column(
        Modifier.fillMaxSize().background(LightBg).verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("Kembali", color = InkBlack) }
            Text(item.template.name, color = InkBlack, fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            if (item.mine) TextButton(onClick = onDelete) { Text("Buang", color = Color(0xFFD64545)) }
        }
        // Read inside the drawing, so that only the picture is drawn again as it plays.
        TemplatePicture(item, { time }, Modifier.fillMaxWidth(0.62f).aspectRatio(9f / 16f))
        Text(slotSummary(item.template), color = MutedGray, fontSize = 12.sp)
        Text(
            item.template.slots.mapIndexed { index, length -> "%d: %.1f dtk".format(index + 1, length) }.joinToString("   "),
            color = InkBlack, fontSize = 12.sp,
        )
        if (item.effects.isNotEmpty()) {
            Text("Efek: " + item.effects.joinToString { it.substringBefore(':') }, color = MutedGray, fontSize = 12.sp)
        }
        Text(
            "Pilih foto atau video sesuai urutan bagiannya. Kalau kurang, dipakai lagi dari awal.",
            color = MutedGray, fontSize = 12.sp,
        )
        Box(
            Modifier.fillMaxWidth().height(48.dp).clip(RoundedCornerShape(12.dp)).background(InkBlack).clickable(onClick = onUse),
            contentAlignment = Alignment.Center,
        ) {
            Text("Pakai templat", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}
