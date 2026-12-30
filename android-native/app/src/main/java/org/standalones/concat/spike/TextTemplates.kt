// SPDX-License-Identifier: AGPL-3.0-or-later

package org.standalones.concat.spike

import uniffi.concat_mobile.TextOverlayItem

/** A ready-made title look: everything about a title except its words, time and place. */
internal data class TextTemplate(
    val name: String,
    val font: String,
    val color: Long,
    val stroke: Long = 0xFF000000,
    val strokeWidth: Float = 0f,
    val shadow: Float = 0f,
    val background: Long = 0,
    val animation: String = "",
    val glow: Float = 0f,
) {
    fun styled(item: TextOverlayItem): TextOverlayItem = item.copy(
        font = font,
        colorArgb = color.toInt(),
        strokeColor = stroke.toInt(),
        strokeWidth = strokeWidth,
        shadow = shadow,
        backgroundColor = background.toInt(),
        animation = animation,
        glow = glow,
        glowColor = if (glow > 0f) color.toInt() else item.glowColor,
    )
}

/** `font:` keys name fonts of the asset pack; a build without it draws the default font. */
internal object TextTemplates {
    val all = listOf(
        TextTemplate("Polos", "sans", 0xFFFFFFFF),
        TextTemplate("Subtitle", "font:poppins", 0xFFFFFFFF, strokeWidth = 0.45f),
        TextTemplate("Kuning tebal", "font:luckiest-guy", 0xFFFFE600, strokeWidth = 0.6f, shadow = 0.4f, animation = "POP"),
        TextTemplate("Kotak hitam", "font:poppins", 0xFFFFFFFF, background = 0xCC000000),
        TextTemplate("Kotak putih", "font:poppins", 0xFF111111, background = 0xF2FFFFFF),
        TextTemplate("Judul film", "font:cinzel-decorative", 0xFFF3E3B0, shadow = 0.7f, animation = "FADE"),
        TextTemplate("Neon pink", "font:monoton", 0xFFFF4FD8, shadow = 0.9f, animation = "NEON", glow = 0.7f),
        TextTemplate("Neon biru", "font:audiowide", 0xFF53E6FF, shadow = 0.9f, animation = "NEON", glow = 0.7f),
        TextTemplate("Komik", "font:titan-one", 0xFFFFFFFF, stroke = 0xFF1A1A6E, strokeWidth = 0.8f, animation = "SPRING"),
        TextTemplate("Horor", "font:creepster", 0xFFB6FF3B, strokeWidth = 0.4f, shadow = 0.8f),
        TextTemplate("Glitch", "font:rubik-glitch", 0xFFFFFFFF, stroke = 0xFFFF2A6D, strokeWidth = 0.3f, animation = "GLITCH"),
        TextTemplate("Mesin tik", "font:vt323", 0xFF7CFF7C, background = 0xE0101010, animation = "TYPEWRITER"),
        TextTemplate("Pixel", "font:press-start-2p", 0xFFFFD447, strokeWidth = 0.5f, animation = "TYPEWRITER"),
        TextTemplate("Karaoke", "font:paytone-one", 0xFFFFFFFF, strokeWidth = 0.6f, animation = "KARAOKE"),
        TextTemplate("Sorot kata", "font:russo-one", 0xFFFFFFFF, strokeWidth = 0.4f, animation = "HIGHLIGHT"),
        TextTemplate("Tulisan tangan", "font:kalam", 0xFFFFF4D6, shadow = 0.5f),
        TextTemplate("Romantis", "font:great-vibes", 0xFFFFC2D4, shadow = 0.6f, animation = "FADE"),
        TextTemplate("Retro", "font:shrikhand", 0xFFFF8A3D, stroke = 0xFF3B1E54, strokeWidth = 0.7f, animation = "SLIDE"),
        TextTemplate("Poster", "font:alfa-slab-one", 0xFFF5F5F5, stroke = 0xFFD7263D, strokeWidth = 0.7f, animation = "ZOOM"),
        TextTemplate("Ombak", "font:bubblegum-sans", 0xFF8EF6E4, strokeWidth = 0.5f, animation = "WAVE"),
        TextTemplate("Spidol", "font:rock-salt", 0xFFFFFFFF, shadow = 0.6f),
        TextTemplate("Sinema", "font:limelight", 0xFFFFD700, shadow = 0.8f, animation = "BLUR"),
        TextTemplate("Stiker label", "font:lilita-one", 0xFF222222, background = 0xFFFFE600, animation = "POP"),
        TextTemplate("Berita", "font:russo-one", 0xFFFFFFFF, background = 0xF2C1121F, animation = "SLIDE"),
    )
}
