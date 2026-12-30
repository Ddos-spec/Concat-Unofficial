package uniffi.concat_mobile

/** A file the user has brought in, which can be placed again. */
internal data class BinItem(
    val path: String,
    val name: String,
    val kind: Kind,
    val addedAt: Long,
    /** Zero for a photo. */
    val seconds: Double,
) {
    enum class Kind(val label: String) { VIDEO("Video"), PHOTO("Foto"), AUDIO("Audio") }
}

internal object MediaBin {
    enum class Sort(val label: String) { NEWEST("Terbaru"), NAME("Nama"), LENGTH("Durasi") }

    private val audioExtensions = setOf("mp3", "m4a", "aac", "wav", "ogg", "oga", "opus", "flac", "amr", "mid")

    fun kindOf(path: String): BinItem.Kind = when {
        MediaKind.isPhoto(path) -> BinItem.Kind.PHOTO
        path.substringAfterLast('.', "").lowercase() in audioExtensions -> BinItem.Kind.AUDIO
        else -> BinItem.Kind.VIDEO
    }

    /** [items] of one [kind] (all when null), in [sort] order. */
    fun shown(items: List<BinItem>, kind: BinItem.Kind?, sort: Sort): List<BinItem> {
        val kept = if (kind == null) items else items.filter { it.kind == kind }
        return when (sort) {
            Sort.NEWEST -> kept.sortedByDescending { it.addedAt }
            Sort.NAME -> kept.sortedBy { it.name.lowercase() }
            Sort.LENGTH -> kept.sortedByDescending { it.seconds }
        }
    }

    /**
     * [project] with the stretch [from] to [to] seconds of [item] on the timeline at [atSec]: in
     * the main track beside the clip there, as a picture-in-picture layer when [overlay], or as a
     * sound of its own.
     */
    fun place(
        project: EditProject,
        item: BinItem,
        from: Double,
        to: Double,
        atSec: Double,
        overlay: Boolean = false,
    ): EditProject {
        val photo = item.kind == BinItem.Kind.PHOTO
        val start = if (photo) 0.0 else from.coerceIn(0.0, item.seconds)
        val length = if (photo) MediaKind.DEFAULT_PHOTO_SEC else (to.coerceAtMost(item.seconds) - start)
        require(length >= 0.1) { "Potongan terlalu pendek." }
        if (item.kind == BinItem.Kind.AUDIO) {
            val added = EditOps.addAudioTrack(project, item.path, length, atSec)
            val last = added.audios.last()
            return added.copy(audios = added.audios.dropLast(1) + last.copy(duration = length, sourceOffset = start))
        }
        val taken = project.clips.mapTo(HashSet()) { it.id }
        var n = project.clips.size + 1
        while ("bin_$n" in taken) n++
        val clip = ClipView(
            id = "bin_$n",
            name = item.name,
            lane = 0u,
            start = 0.0,
            duration = length,
            sourcePath = item.path,
            sourceOffset = start,
            sourceDuration = if (photo) 0.0 else item.seconds,
        )
        if (overlay) return TimelineOps.addOverlay(project, clip, atSec)
        // The main track plays in list order, so the place in the list is the place in time.
        val after = TimelineOps.mainClips(project.clips).firstOrNull { atSec < it.start + it.duration / 2.0 }
        val index = if (after == null) project.clips.size else project.clips.indexOfFirst { it.id == after.id }
        val clips = project.clips.toMutableList().also { it.add(index, clip) }
        return project.copy(clips = EditOps.repack(clips))
    }
}
