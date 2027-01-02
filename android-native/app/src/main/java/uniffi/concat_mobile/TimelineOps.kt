package uniffi.concat_mobile

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.min

/** Pure maths for the touch timeline. */
internal object TimelineMath {
    const val MIN_ZOOM = 8f
    const val MAX_ZOOM = 240f
    const val DEFAULT_ZOOM = 48f

    fun zoom(current: Float, factor: Float): Float =
        if (!factor.isFinite() || factor <= 0f) current else (current * factor).coerceIn(MIN_ZOOM, MAX_ZOOM)

    /** The nearest candidate within [tolerance], or null. */
    fun snapTarget(value: Double, candidates: Iterable<Double>, tolerance: Double): Double? {
        var best: Double? = null
        for (c in candidates) {
            val d = abs(c - value)
            if (d <= tolerance && (best == null || d < abs(best - value))) best = c
        }
        return best
    }

    /** Every start and end on the timeline except those of the item being dragged. */
    fun snapEdges(project: EditProject, exceptId: String = ""): List<Double> =
        project.clips.filter { it.id != exceptId }.flatMap { listOf(it.start, it.start + it.duration) } +
            project.texts.filter { it.id != exceptId }.flatMap { listOf(it.startSec, it.startSec + it.durationSec) } +
            project.audios.filter { it.id != exceptId }.flatMap { listOf(it.start, it.start + it.duration) } +
            project.markers

    /** Seconds between ruler labels so they stay readable at this zoom. */
    fun rulerStep(dpPerSec: Float): Int =
        listOf(1, 2, 5, 10, 15, 30, 60).firstOrNull { it * dpPerSec >= 44f } ?: 120

    /** Index the dragged square lands on when clips are collapsed to equal squares. */
    fun reorderIndex(from: Int, dragPx: Float, slotPx: Float, count: Int): Int {
        if (count <= 0 || slotPx <= 0f) return from
        return (from + Math.round(dragPx / slotPx)).coerceIn(0, count - 1)
    }

    fun <T> moved(items: List<T>, from: Int, to: Int): List<T> {
        if (from !in items.indices || to !in items.indices || from == to) return items
        val out = items.toMutableList()
        out.add(to, out.removeAt(from))
        return out
    }
}

/** Pure timeline edits on [EditProject] beyond what [EditOps] covers. */
internal object TimelineOps {
    /** Remove the marker at [atSec], or put one there. */
    fun toggleMarker(project: EditProject, atSec: Double): EditProject {
        val near = project.markers.filter { kotlin.math.abs(it - atSec) < 0.15 }
        val next = if (near.isEmpty()) project.markers + atSec.coerceAtLeast(0.0) else project.markers - near.toSet()
        return project.copy(markers = next.sorted())
    }

    /**
     * Put a marker on every beat of the added sound [audioId]. [beats] are seconds into the part
     * of its file that plays; markers already under that sound are replaced.
     */
    fun markBeats(project: EditProject, audioId: String, beats: List<Double>): EditProject {
        val item = project.audios.firstOrNull { it.id == audioId } ?: throw IllegalArgumentException("Audio tidak ada.")
        val end = item.start + item.duration
        val outside = project.markers.filter { it < item.start || it > end }
        val found = beats.map { item.start + it / item.playbackRate }.filter { it >= item.start && it <= end }
        return project.copy(markers = (outside + found).sorted())
    }

    const val MIN_EFFECT_SEC = 0.2

    private const val MIN_CLIP_SEC = 0.1

    /** The main track defines the movie length; overlays past its end are cut. */
    fun duration(clips: List<ClipView>): Double {
        if (clips.isEmpty()) return 0.0
        val main = clips.filter { it.lane == 0u }
        return (main.ifEmpty { clips }).maxOf { it.start + it.duration }
    }

    fun mainClips(clips: List<ClipView>): List<ClipView> = clips.filter { it.lane == 0u }.sortedBy { it.start }

    fun overlayClips(clips: List<ClipView>): List<ClipView> =
        clips.filter { it.lane != 0u }.sortedWith(compareBy<ClipView> { it.lane }.thenBy { it.start })

    fun updateClip(project: EditProject, clipId: String, change: (ClipView) -> ClipView): EditProject =
        project.copy(clips = EditOps.repack(project.clips.map { if (it.id == clipId) change(it.copy()) else it.copy() }))

    fun updateText(project: EditProject, textId: String, change: (TextOverlayItem) -> TextOverlayItem): EditProject =
        project.copy(texts = project.texts.map { if (it.id == textId) change(it.copy()) else it.copy() })

    fun updateAudio(project: EditProject, audioId: String, change: (AudioItem) -> AudioItem): EditProject =
        project.copy(audios = project.audios.map { if (it.id == audioId) change(it) else it })

    /** Move a main-track clip to [toIndex] among the main-track clips. */
    fun reorder(project: EditProject, clipId: String, toIndex: Int): EditProject {
        val main = mainClips(project.clips)
        val from = main.indexOfFirst { it.id == clipId }
        if (from < 0) return project
        val to = toIndex.coerceIn(0, main.lastIndex)
        if (from == to) return project
        val ordered = TimelineMath.moved(main, from, to)
        return project.copy(clips = EditOps.repack(ordered + project.clips.filter { it.lane != 0u }))
    }

    /** Drop a main-track clip after dragging it [offsetSec] along the timeline. */
    fun dragReorder(project: EditProject, clipId: String, offsetSec: Double): EditProject {
        val main = mainClips(project.clips)
        val dragged = main.firstOrNull { it.id == clipId } ?: return project
        val centre = dragged.start + dragged.duration / 2.0 + offsetSec
        val index = main.count { it.id != clipId && it.start + it.duration / 2.0 < centre }
        return reorder(project, clipId, index)
    }

    /**
     * Drag one edge of a clip by [deltaSec] timeline seconds (positive = later).
     * Trimming the left edge of an overlay moves its start; the main track stays magnetic.
     */
    fun trimEdge(project: EditProject, clipId: String, leftEdge: Boolean, deltaSec: Double): EditProject {
        val clip = project.clips.firstOrNull { it.id == clipId } ?: return project
        val trimmed: ClipView = if (MediaKind.isPhoto(clip.sourcePath)) {
            val wanted = if (leftEdge) clip.duration - deltaSec else clip.duration + deltaSec
            clip.copy(duration = wanted.coerceIn(MIN_CLIP_SEC, MediaKind.MAX_PHOTO_SEC))
        } else {
            val rate = clip.playbackRate.takeIf { it > 0.0 } ?: 1.0
            val spanEnd = clip.sourceOffset + EditOps.sourceSpan(clip)
            val minStart = if (clip.sourceDuration > 0.0) 0.0 else clip.sourceOffset
            val maxEnd = if (clip.sourceDuration > 0.0) max(spanEnd, clip.sourceDuration) else spanEnd
            val minSpan = MIN_CLIP_SEC * rate
            var sourceIn = clip.sourceOffset
            var sourceOut = spanEnd
            // A reversed clip plays its source backwards, so its left edge is the source tail.
            val movesSourceIn = leftEdge != clip.reversed
            val sourceDelta = deltaSec * rate * if (clip.reversed) -1.0 else 1.0
            if (movesSourceIn) {
                sourceIn = (sourceIn + sourceDelta).coerceIn(minStart, max(minStart, sourceOut - minSpan))
            } else {
                sourceOut = (sourceOut + sourceDelta).coerceIn(min(maxEnd, sourceIn + minSpan), maxEnd)
            }
            val duration = (sourceOut - sourceIn) / rate
            if (abs(duration - clip.duration) < 1e-6 && abs(sourceIn - clip.sourceOffset) < 1e-6) return project
            clip.copy(sourceOffset = sourceIn, duration = duration, speedCurve = emptyList())
        }
        val moved = if (clip.lane != 0u && leftEdge) {
            trimmed.copy(start = (clip.start + clip.duration - trimmed.duration).coerceAtLeast(0.0))
        } else trimmed
        val cut = if (leftEdge) clip.duration - moved.duration else 0.0
        val kept = EditOps.sliceMotion(moved, cut, cut + moved.duration)
        return project.copy(clips = EditOps.repack(project.clips.map { if (it.id == clipId) kept else it.copy() }))
    }

    fun moveOverlay(project: EditProject, clipId: String, startSec: Double): EditProject =
        updateClip(project, clipId) {
            if (it.lane == 0u) it else it.copy(start = startSec.coerceIn(0.0, max(0.0, duration(project.clips) - MIN_CLIP_SEC)))
        }

    /** Lift a main clip onto the overlay track (picture-in-picture), or drop an overlay back. */
    fun setOverlay(project: EditProject, clipId: String, overlay: Boolean, atSec: Double): EditProject {
        val clip = project.clips.firstOrNull { it.id == clipId } ?: return project
        if ((clip.lane != 0u) == overlay) return project
        val rest = project.clips.filter { it.id != clipId }
        if (overlay) {
            require(mainClips(rest).isNotEmpty()) { "Trek utama butuh minimal satu klip." }
            val lane = (rest.maxOfOrNull { it.lane } ?: 0u) + 1u
            val end = duration(rest)
            // Moved earlier as far as it takes to end with the main track, which is where the
            // video ends; what is longer than the whole of it is trimmed to it.
            val start = min(atSec, end - clip.duration).coerceAtLeast(0.0)
            val lifted = project.copy(clips = EditOps.repack(rest + clip.copy(lane = lane, start = start, zoom = 0.5)))
            if (clip.duration <= end + 0.05) return lifted
            // A split keeps the speed curve and the keyframes of the part that stays.
            val cut = EditOps.split(lifted, clipId, end)
            val before = lifted.clips.mapTo(HashSet()) { it.id }
            val (tail, head) = cut.clips.filter { it.id !in before }.partition { it.start > start + 0.025 }
            return cut.copy(clips = cut.clips - tail.toSet() - head.toSet() + head.single().copy(id = clipId, name = clip.name))
        }
        val main = mainClips(rest)
        val index = main.indexOfFirst { it.start + it.duration / 2.0 > clip.start }.let { if (it < 0) main.size else it }
        val dropped = clip.copy(lane = 0u, zoom = 1.0, posX = 0.0, posY = 0.0, angle = 0.0)
        val ordered = main.toMutableList().apply { add(index, dropped) }
        return project.copy(clips = EditOps.repack(ordered + rest.filter { it.lane != 0u }))
    }

    /** Put [clip] on a new overlay lane at [atSec], half size, never running past the main track. */
    fun addOverlay(project: EditProject, clip: ClipView, atSec: Double): EditProject {
        require(mainClips(project.clips).isNotEmpty()) { "Tambahkan video utama dulu." }
        val lane = project.clips.maxOf { it.lane } + 1u
        val end = duration(project.clips)
        var start = atSec.coerceIn(0.0, max(0.0, end - MIN_CLIP_SEC))
        // With the playhead at the very end, step back so the layer is still visible.
        if (end - start < 0.5) start = max(0.0, end - min(clip.duration, 3.0))
        val length = min(clip.duration, max(MIN_CLIP_SEC, end - start))
        val layer = clip.copy(lane = lane, start = start, duration = length, zoom = 0.5)
        return project.copy(clips = EditOps.repack(project.clips + layer))
    }

    /** A finger drawing the shape of the video, laid over the whole frame from [atSec]. */
    fun addDrawing(project: EditProject, path: String, atSec: Double): EditProject {
        val id = "drawing_${java.util.UUID.randomUUID().toString().take(8)}"
        val clip = ClipView(id, "Gambar", 1u, 0.0, MediaKind.DEFAULT_PHOTO_SEC, path)
        val placed = addOverlay(project, clip, atSec)
        // An overlay comes in at half size; a drawing belongs where its lines were drawn.
        return placed.copy(clips = placed.clips.map { if (it.id == id) it.copy(zoom = 1.0) else it })
    }

    private fun effectKey(tag: String) = EffectStrength.name(tag).replace(" ", "").lowercase()

    /** The stored form of an effect at [percent]. */
    fun effectTag(name: String, percent: Int): String =
        EffectStrength.tag(if (effectKey(name) == "skinsmooth") "SkinSmooth" else name, percent)

    /** Intensity of an active effect in percent, or null when it is off. */
    fun effectPercent(effects: List<String>, name: String): Int? =
        effects.lastOrNull { effectKey(it) == effectKey(name) }?.let { (EffectStrength.of(it) * 100f).roundToInt() }

    fun toggleEffect(project: EditProject, name: String): EditProject =
        if (effectPercent(project.effects, name) == null) project.copy(effects = project.effects + name)
        else project.copy(effects = project.effects.filterNot { effectKey(it) == effectKey(name) })

    /** The part of the timeline an active effect covers, or null when it covers everything. */
    fun effectWindow(effects: List<String>, name: String): ClosedFloatingPointRange<Double>? =
        effects.lastOrNull { effectKey(it) == effectKey(name) }?.let(EffectStrength::window)

    /** Limit an active effect to [start]..[end] seconds; null for either puts it on the whole video. */
    fun setEffectWindow(project: EditProject, name: String, start: Double?, end: Double?): EditProject =
        project.copy(
            effects = project.effects.map {
                when {
                    effectKey(it) != effectKey(name) -> it
                    start == null || end == null -> it.substringBefore('@')
                    else -> {
                        val from = start.coerceAtLeast(0.0)
                        EffectStrength.windowed(it, from, end.coerceAtLeast(from + MIN_EFFECT_SEC))
                    }
                }
            },
        )

    fun setEffectIntensity(project: EditProject, name: String, percent: Int): EditProject {
        if (effectPercent(project.effects, name) == null) return project
        val old = project.effects.last { effectKey(it) == effectKey(name) }
        val window = effectWindow(project.effects, name)
        val plain = EffectStrength.carry(old, effectTag(name, percent))
        val tag = if (window == null) plain else EffectStrength.windowed(plain, window.start, window.endInclusive)
        return project.copy(effects = project.effects.map { if (effectKey(it) == effectKey(name)) tag else it })
    }

    /** The skin retouch's tag, whichever panel switched it on. */
    fun retouchTag(effects: List<String>): String? =
        effects.lastOrNull { effectKey(it) == "skinsmooth" }

    /** Move a retouch slider; the retouch is added with no smoothing when it is off, and leaves
     * again when nothing on it is left. */
    fun setRetouch(project: EditProject, param: EffectStrength.Param, value: Int): EditProject {
        val old = retouchTag(project.effects)
        val tag = EffectStrength.with(old ?: "SkinSmooth:0", param, value)
        val idle = tag.substringBefore('@') == "SkinSmooth:0"
        val others = project.effects.filterNot { effectKey(it) == "skinsmooth" }
        return project.copy(effects = if (idle) others else others + tag)
    }

    /** Move one of an active effect's other sliders. */
    fun setEffectParam(project: EditProject, name: String, param: EffectStrength.Param, value: Int): EditProject =
        project.copy(
            effects = project.effects.map {
                if (effectKey(it) == effectKey(name)) EffectStrength.with(it, param, value) else it
            },
        )

    /** Swap a clip's media, keeping its timing and look. A shorter source shortens the clip. */
    fun replace(project: EditProject, clipId: String, path: String, name: String, sourceDurationSec: Double): EditProject {
        val photo = MediaKind.isPhoto(path)
        return updateClip(project, clipId) {
            val rate = if (photo) 1.0 else it.playbackRate
            val available = if (photo) MediaKind.MAX_PHOTO_SEC else sourceDurationSec / rate
            it.copy(
                sourcePath = path,
                name = name,
                sourceOffset = 0.0,
                sourceDuration = if (photo) 0.0 else sourceDurationSec,
                duration = min(it.duration, max(MIN_CLIP_SEC, available)),
                playbackRate = rate,
                speedCurve = emptyList(),
                reversed = false,
                frozen = false,
                frozenSourceSec = -1.0,
            )
        }
    }

    fun trimText(project: EditProject, textId: String, leftEdge: Boolean, deltaSec: Double): EditProject =
        updateText(project, textId) {
            val end = it.startSec + it.durationSec
            if (leftEdge) {
                val start = (it.startSec + deltaSec).coerceIn(0.0, end - 0.3)
                val moved = start - it.startSec
                it.copy(startSec = start, durationSec = end - start, wordStarts = it.wordStarts.map { word -> word - moved })
            } else {
                it.copy(durationSec = (it.durationSec + deltaSec).coerceAtLeast(0.3))
            }
        }

    /** Cut an audio bar in two at [atSec]; the fades stay at the outer ends. */
    fun splitAudio(project: EditProject, audioId: String, atSec: Double): EditProject {
        val item = project.audios.firstOrNull { it.id == audioId } ?: throw IllegalArgumentException("Audio tidak ada.")
        val local = atSec - item.start
        require(local >= MIN_CLIP_SEC && local <= item.duration - MIN_CLIP_SEC) { "Letakkan playhead di dalam audio." }
        val taken = project.audios.mapTo(HashSet()) { it.id }
        var next = 2
        var id = "${item.id}_$next"
        while (id in taken) id = "${item.id}_${++next}"
        val head = item.copy(
            duration = local,
            fadeIn = min(item.fadeIn, local),
            fadeOut = 0.0,
            volumeKeys = Ducking.slice(item.volumeKeys, 0.0, local),
        )
        val tail = item.copy(
            id = id,
            start = atSec,
            duration = item.duration - local,
            sourceOffset = item.sourceOffset + local * item.playbackRate,
            fadeIn = 0.0,
            fadeOut = min(item.fadeOut, item.duration - local),
            volumeKeys = Ducking.slice(item.volumeKeys, local, item.duration),
        )
        return project.copy(audios = project.audios.flatMap { if (it.id == audioId) listOf(head, tail) else listOf(it) })
    }

    /** Cut the clip at [atSec] and drop what is left (or right) of the cut. */
    fun deleteSide(project: EditProject, clipId: String, atSec: Double, left: Boolean): EditProject {
        val before = project.clips.mapTo(HashSet()) { it.id }
        val cut = EditOps.split(project, clipId, atSec)
        val pieces = cut.clips.filter { it.id == clipId || it.id !in before }.sortedBy { it.start }
        require(pieces.size == 2) { "Klip tidak bisa dibelah." }
        return EditOps.deleteClip(cut, (if (left) pieces.first() else pieces.last()).id)
    }

    /**
     * Remove [ranges] (seconds from the clip's start) from a clip. A clip that would vanish
     * entirely is left alone.
     */
    fun removeRanges(project: EditProject, clipId: String, ranges: List<Pair<Double, Double>>): EditProject {
        val clip = project.clips.firstOrNull { it.id == clipId } ?: throw IllegalArgumentException("Klip tidak ada.")
        val merged = ArrayList<Pair<Double, Double>>()
        for ((from, to) in ranges.sortedBy { it.first }) {
            val start = from.coerceIn(0.0, clip.duration)
            val end = to.coerceIn(0.0, clip.duration)
            if (end - start <= 0.06) continue
            val last = merged.lastOrNull()
            if (last != null && start - last.second < 0.1) {
                merged[merged.lastIndex] = last.first to max(last.second, end)
            } else {
                merged.add(start to end)
            }
        }
        if (merged.sumOf { it.second - it.first } >= clip.duration - 0.1) return project
        var result = project
        var head = clipId
        // From the back, so that the times still to be cut do not move.
        for ((from, to) in merged.asReversed()) {
            fun halves(of: String, local: Double): List<ClipView> {
                val before = result.clips.mapTo(HashSet()) { it.id }
                val at = result.clips.first { it.id == of }.start + local
                result = EditOps.split(result, of, at)
                return result.clips.filter { it.id !in before }.sortedBy { it.start }
            }
            val length = result.clips.first { it.id == head }.duration
            var target = head
            if (to < length - 0.06) target = halves(head, to).first().id
            if (from > 0.06) {
                val (kept, dropped) = halves(target, from)
                result = EditOps.deleteClip(result, dropped.id)
                head = kept.id
            } else {
                result = EditOps.deleteClip(result, target)
            }
        }
        return result
    }

    private fun freshId(project: EditProject, base: String): String {
        val ids = project.clips.mapTo(HashSet()) { it.id }
        var id = base
        var n = 2
        while (!ids.add(id)) id = "$base${n++}"
        return id
    }

    /** Hold [stillPath], the frame under [atSec], for [seconds] as a photo of its own, cutting the clip around it. */
    fun insertFreeze(project: EditProject, clipId: String, atSec: Double, stillPath: String, seconds: Double = 3.0): EditProject {
        val clip = project.clips.firstOrNull { it.id == clipId } ?: throw IllegalArgumentException("Klip tidak ada.")
        require(!MediaKind.isPhoto(clip.sourcePath)) { "Foto sudah diam; panjangkan saja klipnya." }
        require(!clip.frozen) { "Klip ini sudah beku." }
        val local = (atSec - clip.start).coerceIn(0.0, clip.duration)
        // The still keeps the picture as it looked at that moment.
        val still = ClipMotion.posed(EditOps.reframedAt(clip, local), local).copy(
            id = freshId(project, "${clip.id}_beku"),
            name = "${clip.name} (beku)",
            duration = seconds,
            sourcePath = stillPath,
            sourceOffset = 0.0,
            frozen = false,
            reversed = false,
            speedCurve = emptyList(),
            playbackRate = 1.0,
            speedPreset = "Normal",
            volume = 0.0,
            fadeIn = 0.0,
            fadeOut = 0.0,
            animation = "",
            animIn = "",
            animOut = "",
            animCombo = "",
            motionX = emptyList(),
            motionY = emptyList(),
            motionScale = emptyList(),
            motionRotation = emptyList(),
            motionOpacity = emptyList(),
            motionVolume = emptyList(),
        )
        var base = project
        var before = clipId
        var after: String? = null
        if (local > 0.1 && local < clip.duration - 0.1) {
            val known = project.clips.mapTo(HashSet()) { it.id }
            base = EditOps.split(project, clipId, clip.start + local)
            val pieces = base.clips.filter { it.id !in known }
            before = pieces.first().id
            after = pieces.last().id
        }
        val clips = base.clips.toMutableList()
        val index = clips.indexOfFirst { it.id == before }
        val atStart = local <= 0.1
        val start = if (atStart) clip.start else clip.start + local.coerceAtMost(clip.duration)
        clips.add(if (atStart) index else index + 1, still.copy(start = start))
        // An overlay is not repacked, so what follows the still has to move along by hand.
        if (clip.lane != 0u) {
            val pushed = if (atStart) before else after
            clips.indices.filter { clips[it].id == pushed }.forEach {
                clips[it] = clips[it].copy(start = clips[it].start + seconds)
            }
        }
        return base.copy(clips = EditOps.repack(clips))
    }

    /** Put a copied clip after the one playing at [atSec]; a copied overlay lands at [atSec]. */
    fun pasteClip(project: EditProject, copied: ClipView, atSec: Double): EditProject {
        val id = freshId(project, "${copied.id}_tempel")
        val clips = project.clips.toMutableList()
        if (copied.lane != 0u) {
            val lane = (clips.maxOfOrNull { it.lane } ?: 0u) + 1u
            clips.add(copied.copy(id = id, lane = lane, start = atSec.coerceAtLeast(0.0)))
        } else {
            val under = clips.indexOfFirst { it.lane == 0u && atSec >= it.start && atSec < it.start + it.duration }
            clips.add(if (under < 0) clips.size else under + 1, copied.copy(id = id))
        }
        return project.copy(clips = EditOps.repack(clips))
    }

    /** Give [toId] the look, framing and sound settings of [from]; its footage and length stay. */
    fun pasteAttributes(project: EditProject, from: ClipView, toId: String): EditProject =
        project.copy(clips = project.clips.map {
            if (it.id != toId) it else it.copy(
                filterName = from.filterName, filterIntensity = from.filterIntensity, adjust = from.adjust,
                brightness = from.brightness, contrast = from.contrast, saturation = from.saturation,
                exposure = from.exposure, temperature = from.temperature, tint = from.tint,
                highlights = from.highlights, shadows = from.shadows, sharpen = from.sharpen,
                vignette = from.vignette, fade = from.fade, curves = from.curves, hsl = from.hsl,
                mirror = from.mirror, rotationDeg = from.rotationDeg, crop = from.crop,
                background = from.background, mask = from.mask, chroma = from.chroma, blend = from.blend,
                cutout = from.cutout, bodyFx = from.bodyFx,
                posX = from.posX, posY = from.posY, zoom = from.zoom, angle = from.angle, opacity = from.opacity,
                fadeIn = min(from.fadeIn, it.duration), fadeOut = min(from.fadeOut, it.duration),
                animation = from.animation, animIn = from.animIn, animInSec = from.animInSec,
                animOut = from.animOut, animOutSec = from.animOutSec, animCombo = from.animCombo,
                volume = from.volume, denoise = from.denoise, voice = from.voice,
            )
        })

    /** Give every clip the filter and colour sliders of [sourceId]. */
    fun applyGradeToAll(project: EditProject, sourceId: String): EditProject =
        copyGrade(project, sourceId, project.clips.mapTo(HashSet()) { it.id })

    /** Give the clips in [ids] the colour of [sourceId]. */
    fun copyGrade(project: EditProject, sourceId: String, ids: Set<String>): EditProject {
        val from = project.clips.firstOrNull { it.id == sourceId } ?: throw IllegalArgumentException("Klip tidak ada.")
        return updateClips(project, ids) {
            it.copy(
                filterName = from.filterName, filterIntensity = from.filterIntensity, adjust = from.adjust,
                brightness = from.brightness, contrast = from.contrast, saturation = from.saturation,
                exposure = from.exposure, temperature = from.temperature, tint = from.tint,
                highlights = from.highlights, shadows = from.shadows, sharpen = from.sharpen,
                vignette = from.vignette, fade = from.fade, curves = from.curves, hsl = from.hsl,
            )
        }
    }

    fun updateClips(project: EditProject, ids: Set<String>, change: (ClipView) -> ClipView): EditProject =
        project.copy(clips = EditOps.repack(project.clips.map { if (it.id in ids) change(it.copy()) else it.copy() }))

    /** Delete several clips at once; the main track keeps at least one. */
    fun removeClips(project: EditProject, ids: Set<String>): EditProject {
        val rest = project.clips.filter { it.id !in ids }
        require(rest.any { it.lane == 0u }) { "Trek utama butuh minimal satu klip." }
        return project.copy(clips = EditOps.repack(rest))
    }

    fun duplicateClips(project: EditProject, ids: Set<String>): EditProject =
        project.clips.filter { it.id in ids }.fold(project) { next, clip -> EditOps.duplicateClip(next, clip.id) }

    /** The same transition on every cut, shortened where the clips are too short for it. */
    fun setTransitionEverywhere(project: EditProject, style: TransitionStyle, duration: Double): EditProject =
        EditOps.transitionBoundaries(project.clips).fold(project) { done, cut ->
            setTransition(done, cut.outgoing.id, cut.incoming.id, style, duration.coerceIn(0.1, cut.maxDuration))
        }

    /** Give every title, captions included, the look and place of [sourceId]; words and times stay. */
    fun applyTextStyleToAll(project: EditProject, sourceId: String): EditProject {
        val from = project.texts.firstOrNull { it.id == sourceId } ?: throw IllegalArgumentException("Teks tidak ada.")
        return project.copy(texts = project.texts.map {
            if (it.stickerPlacement != null || it.isAdjust) it.copy() else it.copy(
                font = from.font, colorArgb = from.colorArgb, strokeColor = from.strokeColor,
                strokeWidth = from.strokeWidth, shadow = from.shadow, backgroundColor = from.backgroundColor,
                animation = from.animation, x = from.x, y = from.y, scale = from.scale, rotation = from.rotation,
                curve = from.curve, glow = from.glow, glowColor = from.glowColor,
            )
        })
    }

    fun moveText(project: EditProject, textId: String, startSec: Double): EditProject =
        updateText(project, textId) { it.copy(startSec = startSec.coerceAtLeast(0.0)) }

    fun trimAudio(project: EditProject, audioId: String, leftEdge: Boolean, deltaSec: Double): EditProject =
        updateAudio(project, audioId) {
            if (leftEdge) {
                val delta = deltaSec.coerceIn(
                    max(-it.start, -it.sourceOffset / it.playbackRate),
                    it.duration - 0.3,
                )
                it.copy(
                    start = it.start + delta,
                    duration = it.duration - delta,
                    sourceOffset = (it.sourceOffset + delta * it.playbackRate).coerceAtLeast(0.0),
                    volumeKeys = Ducking.slice(it.volumeKeys, delta, it.duration),
                )
            } else {
                // The source length is unknown here, so the right edge can only be restored by undo.
                val kept = (it.duration + min(0.0, deltaSec)).coerceAtLeast(0.3)
                it.copy(duration = kept, volumeKeys = Ducking.slice(it.volumeKeys, 0.0, kept))
            }
        }

    fun moveAudio(project: EditProject, audioId: String, startSec: Double): EditProject =
        updateAudio(project, audioId) { it.copy(start = startSec.coerceAtLeast(0.0)) }

    fun setTransition(
        project: EditProject,
        outgoingId: String,
        incomingId: String,
        style: TransitionStyle,
        duration: Double?,
    ): EditProject {
        val changed = EditOps.setCrossfade(project, outgoingId, incomingId, duration)
        if (duration == null) return changed
        return changed.copy(transitions = changed.transitions.map {
            if (it.outgoingId == outgoingId && it.incomingId == incomingId) it.copy(type = style.key) else it
        })
    }
}
