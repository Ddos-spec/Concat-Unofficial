package org.standalones.concat.spike

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import uniffi.concat_mobile.ClipView
import uniffi.concat_mobile.VoiceStyle

/** Change how a clip's voice sounds. */
@Composable
internal fun VoicePanel(clip: ClipView?, onVoice: (String) -> Unit, onDone: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().background(StudioSurface).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        EditorPanelHeader("Pengubah suara", onDone = onDone)
        if (clip == null) {
            Text("Pilih klip di timeline.", color = StudioMuted, fontSize = 12.sp)
            return@Column
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            StudioActionPill("Asli", VoiceStyle.pitches[clip.voice] == null) { onVoice("") }
            for (name in VoiceStyle.pitches.keys) {
                StudioActionPill(name, clip.voice == name) { onVoice(name) }
            }
        }
    }
}
