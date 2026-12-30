package uniffi.concat_mobile

/** A caption to add: times in seconds from the clip's start, [wordStarts] from the caption's own. */
internal data class CaptionLine(
    val start: Double,
    val end: Double,
    val text: String,
    val wordStarts: List<Double> = emptyList(),
)
