package uniffi.concat_mobile

/**
 * A grade laid over a stretch of the timeline: every picture under it takes it. It lives on the
 * timeline as a text item whose style preset carries the values, so it moves, trims and saves
 * like one, and no renderer draws it.
 */
internal data class AdjustLayer(
    val brightness: Float = 0f,
    val contrast: Float = 0f,
    val saturation: Float = 0f,
    val exposure: Float = 0f,
    val temperature: Float = 0f,
    val tint: Float = 0f,
    val highlights: Float = 0f,
    val shadows: Float = 0f,
    val vignette: Float = 0f,
    val fade: Float = 0f,
    val filter: String = "",
) {
    fun encode(): String = PREFIX +
        listOf(brightness, contrast, saturation, exposure, temperature, tint, highlights, shadows, vignette, fade)
            .joinToString(";") + ";" + filter

    /** [clip] as it looks under this layer. The clip's own filter wins over the layer's. */
    fun over(clip: ClipView): ClipView = clip.copy(
        brightness = (clip.brightness + brightness).coerceIn(-100f, 100f),
        contrast = (clip.contrast + contrast).coerceIn(-100f, 100f),
        saturation = (clip.saturation + saturation).coerceIn(-100f, 100f),
        exposure = (clip.exposure + exposure).coerceIn(-1f, 1f),
        temperature = (clip.temperature + temperature).coerceIn(-1f, 1f),
        tint = (clip.tint + tint).coerceIn(-1f, 1f),
        highlights = (clip.highlights + highlights).coerceIn(-1f, 1f),
        shadows = (clip.shadows + shadows).coerceIn(-1f, 1f),
        vignette = (clip.vignette + vignette).coerceIn(0f, 1f),
        fade = (clip.fade + fade).coerceIn(0f, 1f),
        filterName = if (clip.filterName.isNotBlank() || filter.isEmpty()) clip.filterName else filter,
        filterIntensity = if (clip.filterName.isNotBlank() || filter.isEmpty()) clip.filterIntensity else 1f,
    )

    companion object {
        const val PREFIX = "adjust:"

        /** What the timeline writes on the layer's bar. */
        const val LABEL = "Penyesuaian"

        fun decode(preset: String): AdjustLayer? {
            if (!preset.startsWith(PREFIX)) return null
            val parts = preset.removePrefix(PREFIX).split(';')
            fun at(i: Int) = parts.getOrNull(i)?.toFloatOrNull()?.takeIf { it.isFinite() } ?: 0f
            return AdjustLayer(at(0), at(1), at(2), at(3), at(4), at(5), at(6), at(7), at(8), at(9), parts.getOrElse(10) { "" })
        }

        /** [clip] under every layer that covers [time]. */
        fun applied(project: EditProject, clip: ClipView, time: Double): ClipView = applied(project.texts, clip, time)

        fun applied(texts: List<TextOverlayItem>, clip: ClipView, time: Double): ClipView =
            texts.fold(clip) { graded, item ->
                val layer = if (time >= item.startSec && time < item.startSec + item.durationSec) decode(item.stylePreset) else null
                layer?.over(graded) ?: graded
            }
    }
}

internal val TextOverlayItem.isAdjust: Boolean get() = stylePreset.startsWith(AdjustLayer.PREFIX)
