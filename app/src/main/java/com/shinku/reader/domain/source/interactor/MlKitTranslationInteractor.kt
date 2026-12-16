package com.shinku.reader.domain.source.interactor

import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

class MlKitTranslationInteractor {

    private val translatorCache = ConcurrentHashMap<String, Translator>()

    suspend fun translateBlocks(
        blocks: List<GeminiVibeSearch.TranslationBlockInput>,
        targetLanguageName: String,
        sourceLanguageName: String = "Auto-Detect",
        languageDetectionText: String? = null,
        onModelDownloadStarting: suspend () -> Unit = {},
    ): List<GeminiVibeSearch.TranslationBlockOutput> = withContext(Dispatchers.IO) {
        if (blocks.isEmpty()) return@withContext emptyList()

        val targetLangCode = languageNameToCode(targetLanguageName)
        val combinedText = languageDetectionText ?: blocks.joinToString(" ") { it.text }
        val configuredSource = if (sourceLanguageName.equals("Auto-Detect", ignoreCase = true)) {
            null
        } else {
            languageNameToCode(sourceLanguageName)
        }
        val detectedSource = detectLanguageFromText(
            combinedText,
            fallback = configuredSource ?: TranslateLanguage.JAPANESE,
        )
        val sourceLangCode = when {
            configuredSource == null -> detectedSource
            isScriptMismatch(configuredSource, combinedText) -> detectedSource
            else -> configuredSource
        }

        if (sourceLangCode == targetLangCode) {
            // Already in target language: return blocks without error
            return@withContext blocks.map { GeminiVibeSearch.TranslationBlockOutput(it.id, it.text) }
        }

        val cacheKey = "$sourceLangCode->$targetLangCode"
        val translator = translatorCache.computeIfAbsent(cacheKey) {
            val options = TranslatorOptions.Builder()
                .setSourceLanguage(sourceLangCode)
                .setTargetLanguage(targetLangCode)
                .build()
            Translation.getClient(options)
        }

        try {
            onModelDownloadStarting()
            val conditions = DownloadConditions.Builder().build()
            translator.downloadModelIfNeeded(conditions).await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw Exception("Failed to download on-device translation model: ${e.localizedMessage ?: e.message}")
        }

        var failureCount = 0
        var lastError: Exception? = null

        val outputs = coroutineScope {
            blocks.map { block ->
                async {
                    try {
                        val translated = translator.translate(block.text).await()
                        if (translated.isNotBlank()) {
                            GeminiVibeSearch.TranslationBlockOutput(block.id, translated.trim())
                        } else {
                            GeminiVibeSearch.TranslationBlockOutput(block.id, block.text)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        failureCount++
                        lastError = e
                        GeminiVibeSearch.TranslationBlockOutput(block.id, block.text)
                    }
                }
            }.awaitAll()
        }

        if (failureCount == blocks.size && lastError != null) {
            throw Exception("On-device translation failed: ${lastError?.localizedMessage ?: lastError?.message}")
        }

        outputs
    }

    private fun detectLanguageFromText(text: String, fallback: String): String {
        var hangul = 0
        var kana = 0
        var han = 0
        var latin = 0
        for (char in text) {
            val code = char.code
            when {
                code in 0xAC00..0xD7AF || code in 0x1100..0x11FF || code in 0x3130..0x318F -> hangul++
                code in 0x3040..0x30FF -> kana++
                code in 0x4E00..0x9FFF || code in 0x3400..0x4DBF -> han++
                char.isLetter() -> latin++
            }
        }
        return when {
            latin >= 2 && latin >= hangul + kana + han -> TranslateLanguage.ENGLISH
            hangul > 0 && hangul >= han && hangul >= latin -> TranslateLanguage.KOREAN
            kana > 0 && kana + han >= latin -> TranslateLanguage.JAPANESE
            han > 0 && han >= latin -> TranslateLanguage.CHINESE
            latin > 0 -> TranslateLanguage.ENGLISH
            hangul > 0 -> TranslateLanguage.KOREAN
            kana > 0 -> TranslateLanguage.JAPANESE
            han > 0 -> TranslateLanguage.CHINESE
            else -> fallback
        }
    }

    private fun isScriptMismatch(configured: String, text: String): Boolean {
        var cjk = 0
        var latin = 0
        for (char in text) {
            val code = char.code
            when {
                code in 0xAC00..0xD7AF || code in 0x1100..0x11FF || code in 0x3130..0x318F -> cjk++
                code in 0x3040..0x30FF -> cjk++
                code in 0x4E00..0x9FFF || code in 0x3400..0x4DBF -> cjk++
                char.isLetter() -> latin++
            }
        }
        val configuredCjk = configured == TranslateLanguage.JAPANESE ||
            configured == TranslateLanguage.CHINESE ||
            configured == TranslateLanguage.KOREAN
        return when {
            latin >= 2 && cjk == 0 -> configuredCjk
            cjk >= 2 && latin == 0 -> !configuredCjk
            else -> false
        }
    }

    private fun languageNameToCode(name: String): String {
        return when (name.lowercase().trim()) {
            "japanese", "ja" -> TranslateLanguage.JAPANESE
            "chinese", "chinese (simplified)", "chinese (traditional)", "zh" -> TranslateLanguage.CHINESE
            "korean", "ko" -> TranslateLanguage.KOREAN
            "english", "en" -> TranslateLanguage.ENGLISH
            "spanish", "es" -> TranslateLanguage.SPANISH
            "french", "fr" -> TranslateLanguage.FRENCH
            "german", "de" -> TranslateLanguage.GERMAN
            "portuguese", "pt" -> TranslateLanguage.PORTUGUESE
            "italian", "it" -> TranslateLanguage.ITALIAN
            "russian", "ru" -> TranslateLanguage.RUSSIAN
            "indonesian", "id" -> TranslateLanguage.INDONESIAN
            "vietnamese", "vi" -> TranslateLanguage.VIETNAMESE
            "thai", "th" -> TranslateLanguage.THAI
            "tagalog", "tl", "filipino" -> TranslateLanguage.TAGALOG
            "arabic", "ar" -> TranslateLanguage.ARABIC
            else -> TranslateLanguage.ENGLISH
        }
    }

    private fun languageCodeToName(code: String): String {
        return when (code) {
            TranslateLanguage.ENGLISH -> "English"
            TranslateLanguage.JAPANESE -> "Japanese"
            TranslateLanguage.CHINESE -> "Chinese"
            TranslateLanguage.KOREAN -> "Korean"
            TranslateLanguage.SPANISH -> "Spanish"
            TranslateLanguage.FRENCH -> "French"
            TranslateLanguage.GERMAN -> "German"
            TranslateLanguage.PORTUGUESE -> "Portuguese"
            TranslateLanguage.ITALIAN -> "Italian"
            TranslateLanguage.RUSSIAN -> "Russian"
            TranslateLanguage.INDONESIAN -> "Indonesian"
            TranslateLanguage.TAGALOG -> "Tagalog"
            TranslateLanguage.ARABIC -> "Arabic"
            else -> code
        }
    }
}
