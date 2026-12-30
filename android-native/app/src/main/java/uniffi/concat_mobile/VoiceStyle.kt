package uniffi.concat_mobile

/** Voice changers: each shifts the pitch of a clip's sound without changing its length. */
internal object VoiceStyle {
    val pitches: Map<String, Float> = linkedMapOf("Dalam" to 0.78f, "Raksasa" to 0.62f, "Tinggi" to 1.28f, "Tupai" to 1.65f)

    fun pitch(voice: String): Float = pitches[voice] ?: 1f
}
