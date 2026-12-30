package uniffi.concat_mobile

import com.google.android.gms.tasks.Tasks
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import java.util.concurrent.TimeUnit

/** Captions in two languages: the words as written, with their translation on the line below. */
internal object Bilingual {
    val languages: List<Pair<String, String>> = listOf(
        TranslateLanguage.INDONESIAN to "Indonesia",
        TranslateLanguage.ENGLISH to "Inggris",
        TranslateLanguage.CHINESE to "Mandarin",
        TranslateLanguage.JAPANESE to "Jepang",
        TranslateLanguage.KOREAN to "Korea",
        TranslateLanguage.ARABIC to "Arab",
        TranslateLanguage.SPANISH to "Spanyol",
    )

    /** The titles and captions that carry words, each with what it says before any translation. */
    fun sources(project: EditProject): Map<String, String> = project.texts
        .filter { it.stickerPlacement == null && !it.isAdjust && it.text.isNotBlank() }
        .associate { it.id to it.original.ifEmpty { it.text } }

    /** [project] with each of [translated], by text id, under the original words. */
    fun added(project: EditProject, translated: Map<String, String>): EditProject = project.copy(
        texts = project.texts.map { item ->
            val line = translated[item.id]?.trim()
            val base = item.original.ifEmpty { item.text }
            if (line.isNullOrEmpty()) item.copy() else item.copy(text = "$base\n$line", original = base)
        },
    )

    fun removed(project: EditProject): EditProject = project.copy(
        texts = project.texts.map { if (it.original.isEmpty()) it.copy() else it.copy(text = it.original, original = "") },
    )

    /**
     * Translates on the device, fetching the language models on first use. Blocks, so call it off
     * the main thread.
     */
    fun translate(texts: Map<String, String>, from: String, to: String): Map<String, String> {
        val translator = Translation.getClient(
            TranslatorOptions.Builder().setSourceLanguage(from).setTargetLanguage(to).build(),
        )
        try {
            Tasks.await(translator.downloadModelIfNeeded(DownloadConditions.Builder().build()), 3, TimeUnit.MINUTES)
            return texts.mapValues { (_, text) ->
                Tasks.await(translator.translate(text.replace('\n', ' ')), 30, TimeUnit.SECONDS)
            }
        } finally {
            translator.close()
        }
    }
}
