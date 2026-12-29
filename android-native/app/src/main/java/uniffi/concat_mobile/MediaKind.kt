package uniffi.concat_mobile

/** Photo clips are recognised by extension; MainActivity.copyIn keeps (or synthesises) it. */
object MediaKind {
    const val DEFAULT_PHOTO_SEC = 3.0
    const val MAX_PHOTO_SEC = 600.0
    private val photoExtensions = setOf("jpg", "jpeg", "png", "webp", "bmp", "heic", "heif", "gif", "avif")

    fun isPhoto(path: String): Boolean = path.substringAfterLast('.', "").lowercase() in photoExtensions
}
