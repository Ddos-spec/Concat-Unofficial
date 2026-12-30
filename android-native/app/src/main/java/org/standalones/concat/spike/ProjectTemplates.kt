package org.standalones.concat.spike

import java.io.File
import kotlin.math.min
import org.json.JSONObject
import uniffi.concat_mobile.EditOps
import uniffi.concat_mobile.EditProject
import uniffi.concat_mobile.MediaKind
import uniffi.concat_mobile.TimelineOps

/** A template as the home list shows it: its main-track clips are the places new media goes. */
internal data class SavedTemplate(val id: String, val name: String, val slots: List<Double>) {
    val durationSec get() = slots.sum()
}

/** One media file to put into a template; [durationSec] is unused for a photo. */
internal data class SlotMedia(val path: String, val name: String, val durationSec: Double)

/**
 * The user's own templates: a project kept as it is, whose main-track clips take other media while
 * their timing, grading, effects, titles, transitions and music stay.
 */
internal object TemplateStore {
    private const val FOLDER = "templates"
    private val idPattern = Regex("[A-Za-z0-9_-]+")

    private fun fileFor(filesDir: File, id: String): File {
        require(id.matches(idPattern)) { "Nama templat tidak sah." }
        return File(File(filesDir, FOLDER), "$id.json")
    }

    fun save(filesDir: File, name: String, project: EditProject, id: String = ProjectDraftStore.newId()): String {
        require(TimelineOps.mainClips(project.clips).isNotEmpty()) { "Proyek kosong tidak bisa menjadi templat." }
        val file = fileFor(filesDir, id)
        file.parentFile?.mkdirs()
        file.writeText(ProjectDraftStore.toJson(project).put("name", name.trim().take(80).ifEmpty { "Templat" }).toString())
        return id
    }

    private fun read(file: File): JSONObject? = runCatching { JSONObject(file.readText()) }.getOrNull()

    /** The main-track clips of a stored project, in timeline order. */
    private fun mainSlots(doc: JSONObject): List<JSONObject> {
        val clips = doc.optJSONArray("clips") ?: return emptyList()
        return (0 until clips.length()).mapNotNull { clips.optJSONObject(it) }
            .filter { it.optInt("lane", 0) == 0 }
            .sortedBy { it.optDouble("start", 0.0) }
    }

    fun list(filesDir: File): List<SavedTemplate> =
        File(filesDir, FOLDER).listFiles().orEmpty()
            .filter { it.name.endsWith(".json") }
            .sortedByDescending { it.lastModified() }
            .mapNotNull { file ->
                val doc = read(file) ?: return@mapNotNull null
                val slots = mainSlots(doc).map { it.optDouble("duration", 0.0) }
                if (slots.isEmpty()) return@mapNotNull null
                SavedTemplate(file.name.removeSuffix(".json"), doc.optString("name").ifBlank { "Templat" }, slots)
            }

    fun delete(filesDir: File, id: String) {
        fileFor(filesDir, id).delete()
    }

    /**
     * A new project from template [id] with [media] in its slots, used again from the start when
     * there are more slots than files. A video shorter than its slot plays slower, so that the
     * template keeps its timing.
     */
    fun fill(filesDir: File, id: String, media: List<SlotMedia>): EditProject {
        require(media.isNotEmpty()) { "Pilih media untuk templat." }
        val doc = if (OwnTemplates.isOwn(id)) {
            ProjectDraftStore.toJson(OwnTemplates.project(id))
        } else {
            read(fileFor(filesDir, id)) ?: error("Templat tidak bisa dibaca.")
        }
        // Pointed at the new files before decoding, which leaves out clips whose file is gone.
        val chosen = mainSlots(doc).mapIndexed { index, slot ->
            val item = media[index % media.size]
            slot.put("sourcePath", item.path)
            slot.optString("id") to item
        }.toMap()
        var project = ProjectDraftStore.fromJson(doc) ?: error("Templat tidak bisa dibaca.")
        for (slot in TimelineOps.mainClips(project.clips)) {
            val item = chosen[slot.id] ?: continue
            val photo = MediaKind.isPhoto(item.path)
            val curve = slot.speedCurve.takeIf {
                !photo && it.size >= 2 && EditOps.integrateCurve(it, slot.duration) <= item.durationSec + 0.001
            }
            val rate = if (photo) 1.0 else min(slot.playbackRate, item.durationSec / slot.duration)
            require(rate >= 0.1) { "${item.name} terlalu pendek untuk bagian %.1f dtk.".format(slot.duration) }
            project = TimelineOps.updateClip(project, slot.id) {
                it.copy(
                    name = item.name,
                    sourceOffset = 0.0,
                    sourceDuration = if (photo) 0.0 else item.durationSec,
                    playbackRate = if (curve != null) slot.playbackRate else rate,
                    speedCurve = curve.orEmpty(),
                    reversed = false,
                    frozen = false,
                    frozenSourceSec = -1.0,
                    smooth = it.smooth && !photo,
                    // Where the old picture's subject was says nothing about the new one.
                    focusX = emptyList(),
                    focusY = emptyList(),
                    reframeW = 1.0,
                    reframeH = 1.0,
                )
            }
        }
        return project.copy(coverImagePath = "")
    }
}
