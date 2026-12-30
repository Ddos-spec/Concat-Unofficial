package uniffi.concat_mobile

/**
 * What the head of a timeline row does: lock it against changes, hide it from the picture, or
 * silence it. The flags are part of the project, so preview and export agree.
 */
internal object Lanes {
    const val MAIN = "main"
    const val OVERLAY = "overlay"
    const val STICKER = "sticker"
    const val TEXT = "text"
    const val AUDIO = "audio"

    const val LOCK = "lock"
    const val HIDE = "hide"
    const val MUTE = "mute"

    /** The rows in the order the timeline shows them, with what each can do. */
    val rows: List<Triple<String, String, List<String>>> = listOf(
        Triple(MAIN, "Trek video", listOf(LOCK, HIDE, MUTE)),
        Triple(OVERLAY, "Trek lapisan", listOf(LOCK, HIDE, MUTE)),
        Triple(STICKER, "Trek stiker", listOf(LOCK, HIDE)),
        Triple(TEXT, "Trek teks", listOf(LOCK, HIDE)),
        Triple(AUDIO, "Trek audio", listOf(LOCK, MUTE)),
    )

    fun has(flags: Set<String>, row: String, action: String): Boolean = "$row:$action" in flags

    fun has(project: EditProject, row: String, action: String): Boolean = has(project.laneFlags, row, action)

    fun toggle(project: EditProject, row: String, action: String): EditProject {
        val flag = "$row:$action"
        val flags = project.laneFlags
        return project.copy(laneFlags = if (flag in flags) flags - flag else flags + flag)
    }

    fun rowOf(clip: ClipView): String = if (clip.lane == 0u) MAIN else OVERLAY

    private fun rowOf(text: TextOverlayItem): String? = when {
        text.isAdjust -> null
        text.stickerPlacement != null -> STICKER
        else -> TEXT
    }

    /** [clip] as its row shows and plays it. */
    fun clip(flags: Set<String>, clip: ClipView): ClipView {
        var seen = clip
        if (has(flags, rowOf(clip), HIDE)) {
            seen = seen.copy(opacity = 0.0, motionOpacity = emptyList(), background = "")
        }
        if (has(flags, rowOf(clip), MUTE)) seen = seen.copy(volume = 0.0, motionVolume = emptyList())
        return seen
    }

    fun audio(flags: Set<String>, item: AudioItem): AudioItem =
        if (has(flags, AUDIO, MUTE)) item.copy(volume = 0.0, volumeKeys = emptyList()) else item

    /** The project as hiding and muting leave it, for the preview and the renderers. */
    fun view(project: EditProject): EditProject {
        if (project.laneFlags.none { it.endsWith(":$HIDE") || it.endsWith(":$MUTE") }) return project
        return project.copy(
            clips = project.clips.map { clip(project.laneFlags, it) },
            texts = project.texts.filterNot { text -> rowOf(text)?.let { has(project, it, HIDE) } == true },
            audios = project.audios.map { audio(project.laneFlags, it) },
        )
    }

    /**
     * Whether going from [before] to [after] changes or removes something on a locked row. Adding
     * to a locked row is allowed, and switching to another timeline is not a change to this one.
     */
    fun breaksLock(before: EditProject, after: EditProject): Boolean {
        if (before.timelineId != after.timelineId) return false
        val locked = rows.map { it.first }.filter { has(before, it, LOCK) }.toSet()
        if (locked.isEmpty()) return false
        val clips = after.clips.associateBy { it.id }
        if (before.clips.any { rowOf(it) in locked && clips[it.id] != it }) return true
        if (MAIN in locked && before.transitions != after.transitions) return true
        val texts = after.texts.associateBy { it.id }
        if (before.texts.any { rowOf(it) in locked && texts[it.id] != it }) return true
        if (AUDIO in locked) {
            val audios = after.audios.associateBy { it.id }
            if (before.audios.any { audios[it.id] != it }) return true
        }
        return false
    }
}
