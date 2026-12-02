package uniffi.concat_mobile

/** Source-coordinate range and identity of the clip at the start of audio cleanup. */
internal data class DenoiseClipSpec(
    val id: String,
    val source: String,
    val offset: Double,
    val span: Double,
    val playbackRate: Double,
) {
    companion object {
        fun fromClip(clip: ClipView) = DenoiseClipSpec(
            clip.id, clip.sourcePath, clip.sourceOffset, EditOps.sourceSpan(clip), clip.playbackRate,
        )
    }
}
