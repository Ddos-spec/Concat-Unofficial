package uniffi.concat_mobile

import java.util.UUID
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** A timeline kept beside the open one. */
data class SavedTimeline(
    val id: String,
    val name: String,
    /** Its content; never has timelines of its own. */
    val project: EditProject,
    /** For the contents of a compound clip: the video they were rendered to, which the clip plays. */
    val render: String = "",
)

/** One timeline as the switcher lists it. */
internal data class TimelineEntry(val id: String, val name: String, val open: Boolean, val durationSec: Double)

/**
 * Several timelines in one project, and compound clips made of them. The editor, the preview and
 * the export only ever see the open timeline; a compound clip in it is a plain video clip playing
 * the render of another one, so every renderer handles it as it is.
 */
internal object Timelines {
    const val FIRST = "tl_1"
    const val MAX = 12

    fun number(id: String): Int = id.substringAfter('_', "").toIntOrNull() ?: 0

    fun nameOf(id: String, name: String): String = name.ifBlank { "Linimasa ${number(id)}" }

    /** The timelines the user works on. Compound contents are reached through their clip. */
    fun entries(project: EditProject): List<TimelineEntry> {
        val others = project.timelines.filter { it.render.isEmpty() }.map {
            TimelineEntry(it.id, nameOf(it.id, it.name), false, TimelineOps.duration(it.project.clips))
        }
        val open = if (project.openRender.isNotEmpty()) emptyList() else listOf(
            TimelineEntry(
                project.timelineId,
                nameOf(project.timelineId, project.timelineName),
                true,
                TimelineOps.duration(project.clips),
            ),
        )
        return (others + open).sortedBy { number(it.id) }
    }

    /** The open timeline put away, to be listed among the others. */
    private fun kept(project: EditProject) = SavedTimeline(
        project.timelineId,
        project.timelineName,
        project.copy(timelines = emptyList(), timelineId = FIRST, timelineName = "", openRender = ""),
        project.openRender,
    )

    private fun opened(saved: SavedTimeline, others: List<SavedTimeline>): EditProject = saved.project.copy(
        timelineId = saved.id,
        timelineName = saved.name,
        openRender = saved.render,
        timelines = others,
    )

    private fun nextId(project: EditProject): String {
        val used = project.timelines.maxOfOrNull { number(it.id) } ?: 0
        return "tl_${max(number(project.timelineId), used) + 1}"
    }

    fun open(project: EditProject, id: String): EditProject {
        if (id == project.timelineId) return project
        val target = project.timelines.firstOrNull { it.id == id } ?: throw IllegalArgumentException("Linimasa tidak ada.")
        return opened(target, project.timelines.filter { it.id != id } + kept(project))
    }

    private fun checkRoom(project: EditProject) {
        require(project.openRender.isEmpty()) { "Selesaikan isi klip majemuk dulu." }
        require(entries(project).size < MAX) { "Maksimal $MAX linimasa." }
    }

    /** A new empty timeline on the same canvas, opened. */
    fun add(project: EditProject): EditProject {
        checkRoom(project)
        val blank = EditProject(emptyList(), emptyList(), emptyList(), project.video.copy())
        return opened(SavedTimeline(nextId(project), "", blank), project.timelines + kept(project))
    }

    fun duplicate(project: EditProject): EditProject {
        checkRoom(project)
        val name = "${nameOf(project.timelineId, project.timelineName)} (salinan)"
        return opened(SavedTimeline(nextId(project), name, kept(project).project), project.timelines + kept(project))
    }

    /** Puts [contents] away as new timelines, without opening them. */
    fun append(project: EditProject, contents: List<Pair<String, EditProject>>): EditProject {
        require(project.openRender.isEmpty()) { "Selesaikan isi klip majemuk dulu." }
        require(entries(project).size + contents.size <= MAX) { "Maksimal $MAX linimasa. Hapus beberapa dulu." }
        var result = project
        for ((name, content) in contents) {
            result = result.copy(timelines = result.timelines + SavedTimeline(nextId(result), name.take(40), content))
        }
        return result
    }

    fun rename(project: EditProject, name: String): EditProject = project.copy(timelineName = name.trim().take(40))

    /** Deletes the open timeline and shows the one before it. */
    fun removeOpen(project: EditProject): EditProject {
        require(project.openRender.isEmpty()) { "Selesaikan isi klip majemuk dulu." }
        val others = entries(project).filter { !it.open }
        require(others.isNotEmpty()) { "Proyek butuh minimal satu linimasa." }
        val next = others.lastOrNull { number(it.id) < number(project.timelineId) } ?: others.first()
        val target = project.timelines.first { it.id == next.id }
        return opened(target, project.timelines.filter { it.id != next.id })
    }

    /** The contents behind [clip], or null when it is an ordinary clip. */
    fun compoundOf(project: EditProject, clip: ClipView): SavedTimeline? =
        if (clip.sourcePath.isEmpty()) null else project.timelines.firstOrNull { it.render == clip.sourcePath }

    private data class Span(val main: List<ClipView>, val layers: List<ClipView>, val from: Double, val to: Double)

    private fun span(project: EditProject, ids: Set<String>): Span {
        val order = TimelineOps.mainClips(project.clips)
        val main = order.filter { it.id in ids }
        require(main.isNotEmpty()) { "Pilih minimal satu klip di trek utama." }
        val first = order.indexOf(main.first())
        require(order.subList(first, first + main.size) == main) { "Klip yang digabung harus bersebelahan." }
        val from = main.first().start
        val to = main.last().start + main.last().duration
        val layers = project.clips.filter { it.lane != 0u && it.id in ids }
        require(layers.all { it.start >= from - 0.01 && it.start + it.duration <= to + 0.01 }) {
            "Lapisan yang digabung harus berada di dalam rentang klip utamanya."
        }
        return Span(main, layers, from, to)
    }

    private fun TransitionCut.isInside(ids: Set<String>, from: Double, to: Double): Boolean =
        if (outgoingId == null && incomingId == null) atSec > from + 0.01 && atSec < to - 0.01
        else outgoingId in ids && incomingId in ids

    /** What a compound clip of [ids] holds: a project of its own, starting at zero. */
    fun contents(project: EditProject, ids: Set<String>): EditProject {
        val span = span(project, ids)
        val inside = (span.main + span.layers).map { it.copy(start = max(0.0, it.start - span.from)) }
        val cuts = project.transitions.filter { it.isInside(ids, span.from, span.to) }
            .map { it.copy(atSec = it.atSec - span.from) }
        // Titles, sounds and whole-timeline effects stay outside, over the compound clip.
        return EditProject(
            clips = EditOps.repack(inside),
            // Hidden or silent layers stay so inside; the main row's state applies to the clip itself.
            laneFlags = project.laneFlags.filter { it == "${Lanes.OVERLAY}:${Lanes.HIDE}" || it == "${Lanes.OVERLAY}:${Lanes.MUTE}" }.toSet(),
            texts = emptyList(),
            effects = emptyList(),
            video = project.video.copy(),
            transitions = cuts,
        )
    }

    /** Replaces [ids] with one clip playing [render], the rendered [contents] of them. */
    fun compound(project: EditProject, ids: Set<String>, render: String): EditProject {
        val span = span(project, ids)
        val inner = contents(project, ids)
        val name = "Klip majemuk ${project.timelines.count { it.render.isNotEmpty() } + 1}"
        val id = "compound_${UUID.randomUUID().toString().take(8)}"
        val length = span.to - span.from
        val clip = ClipView(id, name, 0u, span.from, length, render, sourceDuration = length)
        val order = TimelineOps.mainClips(project.clips)
        val first = order.indexOf(span.main.first())
        val main = order.subList(0, first) + clip + order.drop(first + span.main.size)
        val layers = project.clips.filter { it.lane != 0u && it.id !in ids }
        val head = span.main.first().id
        val tail = span.main.last().id
        val cuts = project.transitions.filterNot { it.isInside(ids, span.from, span.to) }.map {
            it.copy(
                outgoingId = if (it.outgoingId == tail) id else it.outgoingId,
                incomingId = if (it.incomingId == head) id else it.incomingId,
            )
        }
        return project.copy(
            clips = EditOps.repack(main + layers),
            transitions = cuts,
            timelines = project.timelines + SavedTimeline(nextId(project), name, inner, render),
        )
    }

    /** Puts the clips back where a compound clip stands, as far as that clip still shows them. */
    fun uncompound(project: EditProject, clipId: String): EditProject {
        val clip = project.clips.firstOrNull { it.id == clipId } ?: throw IllegalArgumentException("Klip tidak ada.")
        val saved = requireNotNull(compoundOf(project, clip)) { "Klip ini bukan klip majemuk." }
        require(clip.lane == 0u) { "Turunkan dulu klip majemuk ke trek utama." }
        val inner = saved.project
        val total = TimelineOps.duration(inner.clips)
        val from = clip.sourceOffset.coerceIn(0.0, total)
        val to = (clip.sourceOffset + EditOps.sourceSpan(clip)).coerceIn(from, total)
        fun shows(start: Double, length: Double) = start < to - 0.05 && start + length > from + 0.05

        val kept = inner.clips.filter { shows(it.start, it.duration) }
        require(kept.any { it.lane == 0u }) { "Isi klip majemuk tidak bisa dipulihkan." }
        var trimmed = inner.copy(clips = kept)
        for (part in kept) {
            val head = from - part.start
            val tail = part.start + part.duration - to
            if (head > 0.01) trimmed = TimelineOps.trimEdge(trimmed, part.id, true, head)
            if (tail > 0.01) trimmed = TimelineOps.trimEdge(trimmed, part.id, false, -tail)
        }

        val taken = project.clips.filter { it.id != clipId }.mapTo(HashSet()) { it.id }
        val renamed = HashMap<String, String>()
        fun fresh(id: String): String {
            var candidate = id
            var n = 2
            while (!taken.add(candidate)) candidate = "${id}_${n++}"
            renamed[id] = candidate
            return candidate
        }
        val starts = kept.associate { it.id to it.start }
        val lane = project.clips.maxOf { it.lane }
        val restored = trimmed.clips.sortedBy { starts.getValue(it.id) }.map { part ->
            val original = starts.getValue(part.id)
            part.copy(
                id = fresh(part.id),
                lane = if (part.lane == 0u) 0u else lane + part.lane,
                start = if (part.lane == 0u) part.start else clip.start + max(original, from) - from,
            )
        }
        val restoredMain = restored.filter { it.lane == 0u }
        val order = TimelineOps.mainClips(project.clips)
        val at = order.indexOfFirst { it.id == clipId }
        val main = order.subList(0, at) + restoredMain + order.drop(at + 1)
        val layers = project.clips.filter { it.lane != 0u } + restored.filter { it.lane != 0u }

        val outer = project.transitions.map {
            it.copy(
                outgoingId = if (it.outgoingId == clipId) restoredMain.last().id else it.outgoingId,
                incomingId = if (it.incomingId == clipId) restoredMain.first().id else it.incomingId,
            )
        }
        val own = inner.transitions.mapNotNull { cut ->
            val before = cut.outgoingId?.let { renamed[it] }
            val after = cut.incomingId?.let { renamed[it] }
            if (before == null || after == null) null
            else cut.copy(id = "${cut.id}_${clipId}", atSec = cut.atSec - from + clip.start, outgoingId = before, incomingId = after)
        }

        // Titles and sounds added while the compound clip was open come along.
        val texts = inner.texts.filter { shows(it.startSec, it.durationSec) }.map {
            it.copy(id = "${it.id}_${clipId}", startSec = clip.start + max(it.startSec, from) - from)
        }
        val audios = inner.audios.filter { shows(it.start, it.duration) }.map {
            it.copy(id = "${it.id}_${clipId}", start = clip.start + max(it.start, from) - from)
        }

        val clips = EditOps.repack(main + layers)
        val result = project.copy(
            clips = clips,
            texts = project.texts + texts,
            audios = project.audios + audios,
            transitions = outer + own,
        )
        val stillUsed = (result.clips + result.timelines.filter { it.id != saved.id }.flatMap { it.project.clips })
            .any { it.sourcePath == saved.render }
        return if (stillUsed) result else result.copy(timelines = result.timelines.filter { it.id != saved.id })
    }

    fun openCompound(project: EditProject, clipId: String): EditProject {
        val clip = project.clips.firstOrNull { it.id == clipId } ?: throw IllegalArgumentException("Klip tidak ada.")
        val saved = requireNotNull(compoundOf(project, clip)) { "Klip ini bukan klip majemuk." }
        return open(project, saved.id)
    }

    /** The timeline to go back to from an open compound: one that holds its clip. */
    fun parentOf(project: EditProject): String? {
        if (project.openRender.isEmpty()) return null
        val holding = project.timelines.filter { saved -> saved.project.clips.any { it.sourcePath == project.openRender } }
        return (holding.firstOrNull { it.render.isEmpty() } ?: holding.firstOrNull()
            ?: project.timelines.firstOrNull { it.render.isEmpty() })?.id
    }

    /**
     * Leaves the open compound, whose contents are now rendered to [render]: every clip that
     * played the old render, in any timeline, plays the new one.
     */
    fun closeCompound(project: EditProject, render: String): EditProject {
        val old = project.openRender
        require(old.isNotEmpty()) { "Tidak ada klip majemuk yang dibuka." }
        require(project.clips.isNotEmpty()) { "Klip majemuk tidak boleh kosong." }
        val length = TimelineOps.duration(project.clips)
        val closing = project.timelineId
        val back = open(project, requireNotNull(parentOf(project)) { "Linimasa asal tidak ditemukan." })

        fun swap(clips: List<ClipView>): List<ClipView> {
            if (clips.none { it.sourcePath == old }) return clips
            return EditOps.repack(
                clips.map { clip ->
                    if (clip.sourcePath != old) return@map clip
                    val rate = clip.playbackRate.takeIf { it > 0.0 } ?: 1.0
                    val whole = clip.sourceOffset < 0.05 && abs(clip.duration * rate - clip.sourceDuration) < 0.05
                    val offset = min(clip.sourceOffset, max(0.0, length - 0.1))
                    val duration = if (whole) length / rate else min(clip.duration, max(0.1, length - offset) / rate)
                    clip.copy(sourcePath = render, sourceDuration = length, sourceOffset = offset, duration = duration)
                },
            )
        }

        return back.copy(
            clips = swap(back.clips),
            timelines = back.timelines.map {
                it.copy(
                    project = it.project.copy(clips = swap(it.project.clips)),
                    render = if (it.id == closing) render else it.render,
                )
            },
        )
    }
}
