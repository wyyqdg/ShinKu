package com.shinku.reader.domain.source.interactor

import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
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
        if (targetLangCode == TranslateLanguage.ENGLISH &&
            !targetLanguageName.contains("english", ignoreCase = true) &&
            targetLanguageName.lowercase().trim() !in setOf("en", "英语", "英文")
        ) {
            throw Exception("Unsupported on-device translation language: $targetLanguageName")
        }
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

        val blockSources = blocks.map { block ->
            detectBlockLanguage(
                text = block.text,
                pageSource = sourceLangCode,
                configuredSource = configuredSource,
            )
        }

        val translators = mutableMapOf<String, Translator>()
        for (blockSource in blockSources.filter { it != targetLangCode }.distinct()) {
            val cacheKey = "$blockSource->$targetLangCode"
            val translator = translatorCache.computeIfAbsent(cacheKey) {
                val options = TranslatorOptions.Builder()
                    .setSourceLanguage(blockSource)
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
            translators[blockSource] = translator
        }

        var attemptedCount = 0
        var failureCount = 0
        var lastError: Exception? = null
        val outputs = ArrayList<GeminiVibeSearch.TranslationBlockOutput>(blocks.size)
        for ((index, block) in blocks.withIndex()) {
            val blockSource = blockSources[index]
            if (blockSource == targetLangCode) {
                outputs.add(GeminiVibeSearch.TranslationBlockOutput(block.id, block.text))
                continue
            }
            attemptedCount++
            val translator = translators.getValue(blockSource)
            var translatedText: String? = null
            for (attempt in 0 until 2) {
                try {
                    val translated = translator.translate(block.text).await()
                    if (translated.isNotBlank()) {
                        translatedText = translated.trim()
                        break
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    lastError = e
                }
            }
            if (translatedText != null) {
                outputs.add(GeminiVibeSearch.TranslationBlockOutput(block.id, translatedText))
            } else {
                failureCount++
                outputs.add(GeminiVibeSearch.TranslationBlockOutput(block.id, block.text))
            }
        }

        if (attemptedCount > 0 && failureCount == attemptedCount && lastError != null) {
            throw Exception("On-device translation failed: ${lastError?.localizedMessage ?: lastError?.message}")
        }

        outputs
    }

    private fun detectBlockLanguage(
        text: String,
        pageSource: String,
        configuredSource: String?,
    ): String {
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
        val cjk = hangul + kana + han
        if (latin >= 2 && latin > cjk) {
            return if (configuredSource != null && isLatinScriptLanguage(configuredSource)) {
                configuredSource
            } else {
                TranslateLanguage.ENGLISH
            }
        }
        if (hangul > 0 && hangul >= latin) return TranslateLanguage.KOREAN
        if (kana > 0) return TranslateLanguage.JAPANESE
        if (han > 0) {
            if (configuredSource != null && isCjkLanguage(configuredSource)) {
                return configuredSource
            }
            return when (pageSource) {
                TranslateLanguage.JAPANESE,
                TranslateLanguage.CHINESE,
                TranslateLanguage.KOREAN,
                -> pageSource
                else -> TranslateLanguage.CHINESE
            }
        }
        if (latin > 0) {
            return if (configuredSource != null && isLatinScriptLanguage(configuredSource)) {
                configuredSource
            } else {
                TranslateLanguage.ENGLISH
            }
        }
        return pageSource
    }

    private fun isCjkLanguage(code: String): Boolean =
        code == TranslateLanguage.JAPANESE ||
            code == TranslateLanguage.CHINESE ||
            code == TranslateLanguage.KOREAN

    private fun isLatinScriptLanguage(code: String): Boolean = code in setOf(
        TranslateLanguage.ENGLISH,
        TranslateLanguage.SPANISH,
        TranslateLanguage.FRENCH,
        TranslateLanguage.GERMAN,
        TranslateLanguage.PORTUGUESE,
        TranslateLanguage.ITALIAN,
        TranslateLanguage.INDONESIAN,
        TranslateLanguage.VIETNAMESE,
        TranslateLanguage.TAGALOG,
    )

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
        val normalized = name.lowercase().trim()
        return when {
            normalized in setOf("japanese", "ja", "日本語") -> TranslateLanguage.JAPANESE
            normalized in setOf(
                "chinese",
                "chinese (simplified)",
                "chinese (traditional)",
                "zh",
                "zh-cn",
                "zh-hans",
                "zh-tw",
                "zh-hant",
            ) || normalized.contains("chinese") || normalized.contains("中文") -> TranslateLanguage.CHINESE
            normalized in setOf("korean", "ko", "한국어") -> TranslateLanguage.KOREAN
            normalized in setOf("english", "en", "英语", "英文") -> TranslateLanguage.ENGLISH
            normalized in setOf("spanish", "es") -> TranslateLanguage.SPANISH
            normalized in setOf("french", "fr") -> TranslateLanguage.FRENCH
            normalized in setOf("german", "de") -> TranslateLanguage.GERMAN
            normalized in setOf("portuguese", "pt") -> TranslateLanguage.PORTUGUESE
            normalized in setOf("italian", "it") -> TranslateLanguage.ITALIAN
            normalized in setOf("russian", "ru") -> TranslateLanguage.RUSSIAN
            normalized in setOf("indonesian", "id") -> TranslateLanguage.INDONESIAN
            normalized in setOf("vietnamese", "vi") -> TranslateLanguage.VIETNAMESE
            normalized in setOf("thai", "th") -> TranslateLanguage.THAI
            normalized in setOf("tagalog", "tl", "filipino") -> TranslateLanguage.TAGALOG
            normalized in setOf("arabic", "ar") -> TranslateLanguage.ARABIC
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
