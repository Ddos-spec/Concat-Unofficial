package org.standalones.concat.spike

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import uniffi.concat_mobile.ClipView

/** A clip's whole colour treatment, kept under a name to put on other clips and projects. */
internal data class GradePreset(
    val name: String,
    val filterName: String,
    val filterIntensity: Float,
    /** The sliders, in the order of [SLIDERS]. */
    val values: List<Float>,
    val adjust: String = "",
) {
    fun applyTo(clip: ClipView): ClipView = clip.copy(
        filterName = filterName, filterIntensity = filterIntensity, adjust = adjust,
        brightness = values[0], contrast = values[1], saturation = values[2], exposure = values[3],
        temperature = values[4], tint = values[5], highlights = values[6], shadows = values[7],
        sharpen = values[8], vignette = values[9], fade = values[10],
    )

    private fun toJson(): JSONObject = JSONObject()
        .put("name", name)
        .put("filter", filterName)
        .put("intensity", filterIntensity.toDouble())
        .put("adjust", adjust)
        .put("values", JSONObject().also { out -> SLIDERS.forEachIndexed { i, key -> out.put(key, values[i].toDouble()) } })

    companion object {
        private val SLIDERS = listOf(
            "brightness", "contrast", "saturation", "exposure", "temperature", "tint",
            "highlights", "shadows", "sharpen", "vignette", "fade",
        )
        private const val PREFS = "grade_presets"
        private const val KEY = "list"
        private const val LIMIT = 30

        fun of(name: String, clip: ClipView) = GradePreset(
            name, clip.filterName, clip.filterIntensity,
            listOf(
                clip.brightness, clip.contrast, clip.saturation, clip.exposure, clip.temperature, clip.tint,
                clip.highlights, clip.shadows, clip.sharpen, clip.vignette, clip.fade,
            ),
            clip.adjust,
        )

        fun load(context: Context): List<GradePreset> = runCatching {
            val text = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null) ?: "[]"
            val list = JSONArray(text)
            (0 until list.length()).map { index ->
                val item = list.getJSONObject(index)
                val values = item.getJSONObject("values")
                GradePreset(
                    item.getString("name"),
                    item.optString("filter", ""),
                    item.optDouble("intensity", 1.0).toFloat(),
                    SLIDERS.map { values.optDouble(it, 0.0).toFloat() },
                    item.optString("adjust", ""),
                )
            }
        }.getOrDefault(emptyList())

        private fun store(context: Context, presets: List<GradePreset>) {
            val list = JSONArray()
            presets.forEach { list.put(it.toJson()) }
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, list.toString()).apply()
        }

        /** Keep [clip]'s colours as the next "Preset n". */
        fun save(context: Context, clip: ClipView): List<GradePreset> {
            val kept = load(context)
            val number = generateSequence(1) { it + 1 }.first { n -> kept.none { it.name == "Preset $n" } }
            val next = (kept + of("Preset $number", clip)).takeLast(LIMIT)
            store(context, next)
            return next
        }

        fun remove(context: Context, name: String): List<GradePreset> {
            val next = load(context).filterNot { it.name == name }
            store(context, next)
            return next
        }
    }
}
