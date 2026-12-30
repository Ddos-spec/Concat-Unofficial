package org.standalones.concat.spike

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import uniffi.concat_mobile.ClipMotion
import uniffi.concat_mobile.ColorGrade
import uniffi.concat_mobile.EffectStrength
import uniffi.concat_mobile.KineticPreset
import uniffi.concat_mobile.TimelineOps
import uniffi.concat_mobile.TransitionStyle

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OwnTemplatesTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun everyTemplateNamesOnlyThingsTheEditorHas() {
        val motions = (ClipMotion.inPresets + ClipMotion.comboPresets).map { it.key }.toSet() + ""
        for (template in OwnTemplates.all) {
            val project = OwnTemplates.project(template.id)
            for (clip in project.clips) {
                assertTrue(clip.filterName, clip.filterName.isEmpty() || ColorGrade.hasFilter(clip.filterName))
                assertTrue(clip.animIn, clip.animIn in motions && clip.animCombo in motions)
            }
            for (cut in project.transitions) assertTrue(cut.type, TransitionStyle.entries.any { it.key == cut.type })
            for (effect in project.effects) assertTrue(effect, EffectStrength.name(effect) in effectNames)
            for (title in project.texts) {
                assertTrue(title.animation, title.animation.isEmpty() || KineticPreset.entries.any { it.name == title.animation })
            }
        }
    }

    @Test fun mediaFillsATemplateAndKeepsItsTimingTransitionsAndTitles() {
        val photo = File(folder.root, "a.jpg").apply { writeBytes(byteArrayOf(1)) }
        for (template in OwnTemplates.all) {
            val project = TemplateStore.fill(folder.root, template.id, listOf(SlotMedia(photo.absolutePath, "a", 0.0)))
            val main = TimelineOps.mainClips(project.clips)
            assertEquals(template.slots, main.map { it.duration })
            assertEquals(OwnTemplates.project(template.id).texts.map { it.text }, project.texts.map { it.text })
            assertEquals(OwnTemplates.project(template.id).transitions.size, project.transitions.size)
            assertEquals(OwnTemplates.project(template.id).effects, project.effects)
        }
    }
}
