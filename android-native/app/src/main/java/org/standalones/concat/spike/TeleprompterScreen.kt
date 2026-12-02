package org.standalones.concat.spike

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.selection.toggleable
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private const val MAX_SCRIPT_LENGTH = 30_000

@Composable
internal fun TeleprompterIcon(color: Color = InkBlack) {
    Canvas(Modifier.size(24.dp)) {
        val edge = size.minDimension
        val stroke = edge * 0.08f
        drawRoundRect(
            color = color,
            topLeft = Offset(edge * 0.1f, edge * 0.18f),
            size = Size(edge * 0.8f, edge * 0.57f),
            cornerRadius = CornerRadius(edge * 0.08f),
            style = Stroke(stroke),
        )
        for (lineY in listOf(0.34f, 0.51f)) {
            drawLine(color, Offset(edge * 0.3f, edge * lineY), Offset(edge * 0.7f, edge * lineY), stroke, StrokeCap.Round)
        }
        drawLine(color, Offset(edge * 0.35f, edge * 0.87f), Offset(edge * 0.65f, edge * 0.87f), stroke, StrokeCap.Round)
    }
}

/** Standalone script reader. Script and reading preferences stay on the device. */
@Composable
internal fun TeleprompterScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val preferences = remember(context) { context.getSharedPreferences("teleprompter", Context.MODE_PRIVATE) }
    var script by rememberSaveable { mutableStateOf(preferences.getString("script", "").orEmpty()) }
    var draft by rememberSaveable { mutableStateOf(script) }
    var editing by rememberSaveable { mutableStateOf(script.isBlank()) }
    var playing by remember { mutableStateOf(false) }
    var mirrored by rememberSaveable { mutableStateOf(preferences.getBoolean("mirrored", false)) }
    var speed by rememberSaveable { mutableFloatStateOf(preferences.getFloat("speed", 45f).coerceIn(12f, 150f)) }
    var fontSize by rememberSaveable { mutableFloatStateOf(preferences.getFloat("fontSize", 34f).coerceIn(20f, 56f)) }
    val readingScroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val speedPx = with(LocalDensity.current) { speed.dp.toPx() }
    val maxPosition = readingScroll.maxValue.takeUnless { it == Int.MAX_VALUE } ?: 0
    val reachedEnd = maxPosition > 0 && readingScroll.value >= maxPosition
    val progress = if (maxPosition > 0) readingScroll.value.toFloat() / maxPosition else 0f

    fun leaveEditor() {
        if (script.isBlank()) onBack()
        else {
            draft = script
            editing = false
        }
    }

    BackHandler {
        if (editing) leaveEditor() else onBack()
    }

    val view = LocalView.current
    DisposableEffect(view, editing) {
        val previous = view.keepScreenOn
        if (!editing) view.keepScreenOn = true
        onDispose { view.keepScreenOn = previous }
    }

    LaunchedEffect(playing, speedPx, editing) {
        if (!playing || editing) return@LaunchedEffect
        var lastFrame = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            val elapsed = ((now - lastFrame) / 1_000_000_000f).coerceIn(0f, 0.05f)
            lastFrame = now
            val end = readingScroll.maxValue
            if (end != Int.MAX_VALUE && readingScroll.value >= end) {
                playing = false
                break
            }
            if (!readingScroll.isScrollInProgress) {
                // Scroll at the screen's refresh rate without competing with a manual drag.
                readingScroll.dispatchRawDelta(elapsed * speedPx)
            }
        }
    }

    Column(
        Modifier.fillMaxSize().background(StudioBlack).imePadding().padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            TextButton(onClick = { if (editing) leaveEditor() else onBack() }) { Text(if (editing && script.isNotBlank()) "Batal" else "Kembali") }
            Text("Teleprompter", Modifier.weight(1f), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 20.sp)
            if (!editing) {
                TextButton(onClick = {
                    playing = false
                    draft = script
                    editing = true
                }) { Text("Edit naskah") }
            }
        }
        if (editing) {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it.take(MAX_SCRIPT_LENGTH) },
                modifier = Modifier.fillMaxWidth().weight(1f),
                label = { Text("Naskah") },
                placeholder = { Text("Ketik atau tempel naskah di sini") },
            )
            Button(
                onClick = {
                    script = draft.trim()
                    preferences.edit().putString("script", script).apply()
                    editing = false
                    scope.launch { readingScroll.scrollTo(0) }
                },
                enabled = draft.isNotBlank(),
                modifier = Modifier.align(Alignment.End),
            ) { Text("Buka pembaca") }
        } else {
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f).background(Color.Black)) {
                val edgePadding = maxHeight * 0.28f
                Column(
                    Modifier.fillMaxSize().verticalScroll(readingScroll)
                        .padding(horizontal = 24.dp, vertical = edgePadding),
                ) {
                    Text(
                        script,
                        modifier = Modifier.fillMaxWidth().graphicsLayer { scaleX = if (mirrored) -1f else 1f },
                        color = Color.White,
                        fontSize = fontSize.sp,
                        lineHeight = (fontSize * 1.4f).sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Posisi ${(progress * 100).roundToInt()}%", Modifier.weight(1f), color = Color.White, fontSize = 13.sp)
                Slider(
                    value = progress.coerceIn(0f, 1f),
                    onValueChange = { fraction ->
                        playing = false
                        scope.launch { readingScroll.scrollTo((fraction * maxPosition).roundToInt()) }
                    },
                    enabled = maxPosition > 0,
                    modifier = Modifier.weight(2f).semantics { contentDescription = "Posisi baca" },
                )
            }
            TeleprompterSetting("Laju ${speed.roundToInt()} dp/dtk", "Kecepatan gulir", speed, 12f..150f) {
                speed = it
                preferences.edit().putFloat("speed", speed).apply()
            }
            TeleprompterSetting("Ukuran ${fontSize.roundToInt()}", "Ukuran huruf naskah", fontSize, 20f..56f) {
                fontSize = it
                preferences.edit().putFloat("fontSize", fontSize).apply()
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    Modifier.weight(1f).toggleable(value = mirrored, role = Role.Switch, onValueChange = {
                        mirrored = it
                        preferences.edit().putBoolean("mirrored", mirrored).apply()
                    }),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("Cermin", color = Color.White, fontSize = 13.sp)
                    Switch(checked = mirrored, onCheckedChange = null)
                }
                TextButton(onClick = { playing = false; scope.launch { readingScroll.scrollTo(0) } }) { Text("Ke awal") }
                Button(
                    enabled = maxPosition > 0,
                    onClick = {
                        if (playing) playing = false
                        else scope.launch {
                            if (reachedEnd) readingScroll.scrollTo(0)
                            playing = true
                        }
                    },
                ) { Text(if (playing) "Jeda" else if (reachedEnd) "Ulangi" else "Mulai") }
            }
        }
    }
}

@Composable
private fun TeleprompterSetting(
    label: String,
    description: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), color = Color.White, fontSize = 13.sp)
        Slider(
            value = value,
            onValueChange = onChange,
            valueRange = range,
            modifier = Modifier.weight(2f).semantics { contentDescription = description },
        )
    }
}
