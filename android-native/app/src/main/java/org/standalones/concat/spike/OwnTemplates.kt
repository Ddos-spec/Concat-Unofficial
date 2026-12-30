package org.standalones.concat.spike

import uniffi.concat_mobile.ClipView
import uniffi.concat_mobile.EditProject
import uniffi.concat_mobile.TextOverlayItem
import uniffi.concat_mobile.TransitionCut
import uniffi.concat_mobile.VideoInfo

/**
 * The templates that come with the app: timing, motion, grades, transitions and titles of our own,
 * built here so that there is nothing to download. New media goes in as with the user's templates.
 */
internal object OwnTemplates {
    private const val PREFIX = "bawaan-"

    private class Plan(
        val name: String,
        val slots: List<Double>,
        /** A key of TransitionStyle, "" for hard cuts. */
        val transition: String = "",
        val transitionSec: Double = 0.0,
        /** Titles by the slot they are shown on. */
        val titles: Map<Int, String> = emptyMap(),
        val shape: (Int, ClipView) -> ClipView = { _, clip -> clip },
    )

    private val plans: Map<String, Plan> = linkedMapOf(
        "${PREFIX}vlog" to Plan(
            "Vlog harian", List(5) { 2.0 }, "dissolve", 0.4, mapOf(0 to "Hari ini"),
        ) { _, clip -> clip.copy(filterName = "Cerah", filterIntensity = 0.8f) },
        "${PREFIX}sinema" to Plan(
            "Sinematik", List(4) { 3.0 }, "fade_black", 0.8, mapOf(0 to "Sebuah cerita"),
        ) { index, clip ->
            clip.copy(
                filterName = "Sinematik",
                animCombo = "ken_burns_in",
                fadeIn = if (index == 0) 0.6 else 0.0,
                fadeOut = if (index == 3) 1.0 else 0.0,
            )
        },
        "${PREFIX}ketukan" to Plan(
            "Potongan cepat", List(10) { 0.6 },
        ) { _, clip -> clip.copy(animIn = "zoom_in", animInSec = 0.2) },
        "${PREFIX}promo" to Plan(
            "Promo produk", listOf(2.0, 2.0, 2.0, 2.5), "slide_left", 0.3,
            mapOf(0 to "Nama produk", 1 to "Keunggulan utama", 2 to "Harga spesial", 3 to "Pesan sekarang"),
        ) { _, clip -> clip.copy(animIn = "slide_up", animInSec = 0.3) },
        "${PREFIX}kenangan" to Plan(
            "Album kenangan", List(6) { 3.0 }, "wipe", 0.6, mapOf(0 to "Kenangan"),
        ) { index, clip ->
            clip.copy(filterName = "Hangat", filterIntensity = 0.7f, animCombo = if (index % 2 == 0) "ken_burns_in" else "ken_burns_out")
        },
    )

    fun isOwn(id: String): Boolean = id in plans

    fun name(id: String): String = plans.getValue(id).name

    val all: List<SavedTemplate> = plans.map { (id, plan) -> SavedTemplate(id, plan.name, plan.slots) }

    /** The project of template [id], its clips still without media. */
    fun project(id: String): EditProject {
        val plan = plans.getValue(id)
        val starts = plan.slots.runningFold(0.0, Double::plus)
        val clips = plan.slots.mapIndexed { index, length ->
            plan.shape(index, ClipView("slot_$index", "Bagian ${index + 1}", 0u, starts[index], length))
        }
        val cuts = if (plan.transition.isEmpty()) emptyList() else (1 until clips.size).map { index ->
            TransitionCut("tr_$index", starts[index], plan.transitionSec, "slot_${index - 1}", "slot_$index", plan.transition)
        }
        val titles = plan.titles.map { (slot, text) ->
            TextOverlayItem(
                id = "judul_$slot",
                text = text,
                stylePreset = "Bold",
                startSec = starts[slot],
                durationSec = plan.slots[slot],
                y = 0.72,
            )
        }
        return EditProject(clips, titles, emptyList(), VideoInfo(720u, 1280u, 30.0), transitions = cuts)
    }
}
