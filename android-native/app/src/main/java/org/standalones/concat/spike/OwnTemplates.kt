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
        val category: String,
        val slots: List<Double>,
        /** A key of TransitionStyle, "" for hard cuts. */
        val transition: String = "",
        val transitionSec: Double = 0.0,
        /** Titles by the slot they are shown on. */
        val titles: Map<Int, String> = emptyMap(),
        /** Video effects over the whole of it, as the editor writes them. */
        val effects: List<String> = emptyList(),
        /** The KineticPreset the titles come in with, "" for none. */
        val titleMotion: String = "",
        val shape: (Int, ClipView) -> ClipView = { _, clip -> clip },
    )

    private val plans: Map<String, Plan> = linkedMapOf(
        "${PREFIX}vlog" to Plan(
            "Vlog harian", "Cerita", List(5) { 2.0 }, "dissolve", 0.4, mapOf(0 to "Hari ini"),
        ) { _, clip -> clip.copy(filterName = "Cerah", filterIntensity = 0.8f) },
        "${PREFIX}sinema" to Plan(
            "Sinematik", "Cerita", List(4) { 3.0 }, "fade_black", 0.8, mapOf(0 to "Sebuah cerita"),
        ) { index, clip ->
            clip.copy(
                filterName = "Sinematik",
                animCombo = "ken_burns_in",
                fadeIn = if (index == 0) 0.6 else 0.0,
                fadeOut = if (index == 3) 1.0 else 0.0,
            )
        },
        "${PREFIX}ketukan" to Plan(
            "Potongan cepat", "Aksi", List(10) { 0.6 },
        ) { _, clip -> clip.copy(animIn = "zoom_in", animInSec = 0.2) },
        "${PREFIX}promo" to Plan(
            "Promo produk", "Jualan", listOf(2.0, 2.0, 2.0, 2.5), "slide_left", 0.3,
            mapOf(0 to "Nama produk", 1 to "Keunggulan utama", 2 to "Harga spesial", 3 to "Pesan sekarang"),
        ) { _, clip -> clip.copy(animIn = "slide_up", animInSec = 0.3) },
        "${PREFIX}kenangan" to Plan(
            "Album kenangan", "Momen", List(6) { 3.0 }, "wipe", 0.6, mapOf(0 to "Kenangan"),
        ) { index, clip ->
            clip.copy(filterName = "Hangat", filterIntensity = 0.7f, animCombo = if (index % 2 == 0) "ken_burns_in" else "ken_burns_out")
        },
        "${PREFIX}kuliner" to Plan(
            "Kuliner", "Jualan", List(5) { 1.6 }, "hexagon", 0.4, mapOf(0 to "Menu hari ini", 4 to "Yuk mampir"),
            titleMotion = "POP",
        ) { index, clip ->
            clip.copy(filterName = "Hangat", animCombo = if (index % 2 == 0) "ken_burns_in" else "pulse")
        },
        "${PREFIX}wisata" to Plan(
            "Jalan-jalan", "Cerita", List(6) { 2.0 }, "rings", 0.5, mapOf(0 to "Liburan", 5 to "Sampai jumpa"),
            effects = listOf("Bocor Cahaya:50"), titleMotion = "SLIDE",
        ) { _, clip -> clip.copy(filterName = "Cerah", animCombo = "ken_burns_out") },
        "${PREFIX}ulangtahun" to Plan(
            "Ulang tahun", "Momen", List(5) { 2.0 }, "heart", 0.6, mapOf(0 to "Selamat ulang tahun", 4 to "Semoga bahagia"),
            titleMotion = "SPRING",
        ) { _, clip -> clip.copy(filterName = "Pastel", animIn = "bounce", animInSec = 0.5) },
        "${PREFIX}rekaman" to Plan(
            "Rekaman lama", "Momen", List(4) { 2.5 }, "fade_black", 0.5, mapOf(0 to "Waktu itu"),
            effects = listOf("Retro DV", "Bintik:40"), titleMotion = "TYPEWRITER",
        ) { _, clip -> clip.copy(filterName = "Kopi") },
        "${PREFIX}neon" to Plan(
            "Malam neon", "Aksi", List(6) { 1.2 }, "bars", 0.3, mapOf(0 to "Malam ini"),
            effects = listOf("Neon Glow:70"), titleMotion = "NEON",
        ) { _, clip -> clip.copy(filterName = "Neon", animIn = "zoom_out", animInSec = 0.3) },
        "${PREFIX}olahraga" to Plan(
            "Aksi olahraga", "Aksi", List(8) { 0.9 }, "slide_corner", 0.2, mapOf(0 to "Tanpa batas"),
            titleMotion = "ZOOM",
        ) { index, clip ->
            clip.copy(filterName = "Tajam", animCombo = if (index % 3 == 2) "shake" else "")
        },
        "${PREFIX}lookbook" to Plan(
            "Lookbook", "Jualan", List(4) { 2.2 }, "cross", 0.5, mapOf(0 to "Koleksi baru", 3 to "Segera hadir"),
            titleMotion = "FADE",
        ) { _, clip -> clip.copy(filterName = "Pudar", animCombo = "float") },
        "${PREFIX}hujan" to Plan(
            "Sore hujan", "Cerita", List(4) { 3.0 }, "dissolve", 0.8, mapOf(0 to "Rindu"),
            effects = listOf("Hujan:60"), titleMotion = "BLUR",
        ) { index, clip ->
            clip.copy(filterName = "Dingin", animCombo = "ken_burns_in", fadeOut = if (index == 3) 1.0 else 0.0)
        },
        "${PREFIX}kabar" to Plan(
            "Kabar baru", "Cerita", List(4) { 2.5 }, "stairs", 0.4, mapOf(0 to "Kabar baru", 3 to "Ikuti terus"),
            titleMotion = "SLIDE",
        ) { _, clip -> clip.copy(filterName = "Tajam", animCombo = "ken_burns_in") },
        "${PREFIX}diskon" to Plan(
            "Diskon kilat", "Jualan", List(5) { 1.2 }, "squares", 0.25, mapOf(0 to "Diskon hari ini", 4 to "Cek sekarang"),
            titleMotion = "POP",
        ) { _, clip -> clip.copy(filterName = "Cerah", animIn = "zoom_in", animInSec = 0.25) },
        "${PREFIX}layarlebar" to Plan(
            "Layar lebar", "Momen", List(4) { 3.0 }, "frame", 0.6, mapOf(0 to "Kisah kita"),
            effects = listOf("Layar Lebar"), titleMotion = "FADE",
        ) { _, clip -> clip.copy(filterName = "Sinematik") },
        "${PREFIX}pesta" to Plan(
            "Pesta warna", "Aksi", List(6) { 1.0 }, "comb", 0.25, mapOf(0 to "Pesta!"),
            effects = listOf("Pelangi:40"), titleMotion = "ZOOM",
        ) { _, clip -> clip.copy(animIn = "zoom_out", animInSec = 0.25) },
    )

    fun isOwn(id: String): Boolean = id in plans

    fun name(id: String): String = plans.getValue(id).name

    fun category(id: String): String = plans.getValue(id).category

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
                animation = plan.titleMotion,
            )
        }
        return EditProject(clips, titles, plan.effects, VideoInfo(720u, 1280u, 30.0), transitions = cuts)
    }
}
