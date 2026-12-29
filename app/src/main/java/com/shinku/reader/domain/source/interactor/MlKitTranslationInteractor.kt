package com.shinku.reader.domain.source.interactor

import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.languageid.LanguageIdentificationOptions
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
    private val identifier = lazy {
        LanguageIdentification.getClient(LanguageIdentificationOptions.Builder().setConfidenceThreshold(0.5f).build())
    }

    fun close() {
        if (identifier.isInitialized()) identifier.value.close()
        translatorCache.values.forEach { it.close() }
        translatorCache.clear()
    }

    internal suspend fun identifySource(text: String, configuredSource: String?): String {
        val script = detectBlockLanguage(text, configuredSource ?: TranslateLanguage.JAPANESE, configuredSource)
        if (configuredSource != null || script != TranslateLanguage.ENGLISH) return script
        return try {
            identifier.value.identifyLanguage(text).await().takeIf(::isLatinScriptLanguage) ?: script
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            script
        }
    }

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
        val sourceLangCode = identifySource(combinedText, configuredSource)

        val blockSources = blocks.map { block ->
            val source = detectBlockLanguage(block.text, sourceLangCode, configuredSource)
            if (configuredSource == null && source == targetLangCode && isLatinScriptLanguage(source) &&
                block.text != combinedText && block.text.count(Char::isLetter) >= 10
            ) {
                identifySource(block.text, null)
            } else {
                source
            }
        }

        val translators = mutableMapOf<String, Translator>()
        var lastError: Exception? = null
        for (blockSource in blockSources.filter { it != targetLangCode }.distinct()) {
            try {
                val cacheKey = "$blockSource->$targetLangCode"
                val translator = translatorCache.computeIfAbsent(cacheKey) {
                    val options = TranslatorOptions.Builder()
                        .setSourceLanguage(blockSource)
                        .setTargetLanguage(targetLangCode)
                        .build()
                    Translation.getClient(options)
                }
                onModelDownloadStarting()
                translator.downloadModelIfNeeded(DownloadConditions.Builder().build()).await()
                translators[blockSource] = translator
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                lastError = failure
            }
        }
        val outputs = ArrayList<GeminiVibeSearch.TranslationBlockOutput>(blocks.size)
        for ((index, block) in blocks.withIndex()) {
            val blockSource = blockSources[index]
            if (blockSource == targetLangCode) {
                val converted = block.text.inTargetScript(targetLanguageName)
                if (isUsableTranslation(block.text, converted, targetLanguageName, sourceLanguage = sourceLanguageName)) {
                    outputs.add(GeminiVibeSearch.TranslationBlockOutput(block.id, converted))
                }
                continue
            }
            val translator = translators[blockSource] ?: continue
            var translatedText: String? = null
            for (attempt in 0 until 2) {
                try {
                    val translated = translator.translate(block.text).await().inTargetScript(targetLanguageName)
                    if (translated.trim().equals(block.text.trim(), ignoreCase = true) && block.text.count(Char::isLetter) >= 6) continue
                    if (isUsableTranslation(block.text, translated, targetLanguageName)) {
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
            }
        }

        if (outputs.isEmpty() && lastError != null) {
            throw Exception("On-device translation failed", lastError)
        }

        outputs
    }

    internal fun detectBlockLanguage(text: String, pageSource: String, configuredSource: String?): String {
        val scripts = text.asSequence().filter(Char::isLetter).groupingBy { Character.UnicodeScript.of(it.code) }.eachCount()
        val primary = scripts.maxByOrNull { it.value }?.key ?: return pageSource
        return when (primary) {
            Character.UnicodeScript.CYRILLIC -> TranslateLanguage.RUSSIAN
            Character.UnicodeScript.THAI -> TranslateLanguage.THAI
            Character.UnicodeScript.ARABIC -> TranslateLanguage.ARABIC
            Character.UnicodeScript.HANGUL -> TranslateLanguage.KOREAN
            Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA -> TranslateLanguage.JAPANESE
            Character.UnicodeScript.HAN -> when {
                Character.UnicodeScript.HIRAGANA in scripts || Character.UnicodeScript.KATAKANA in scripts -> TranslateLanguage.JAPANESE
                Character.UnicodeScript.HANGUL in scripts -> TranslateLanguage.KOREAN
                configuredSource != null && isCjkLanguage(configuredSource) -> configuredSource
                isCjkLanguage(pageSource) -> pageSource
                else -> TranslateLanguage.CHINESE
            }
            Character.UnicodeScript.LATIN -> configuredSource?.takeIf(::isLatinScriptLanguage)
                ?: pageSource.takeIf(::isLatinScriptLanguage) ?: TranslateLanguage.ENGLISH
            else -> configuredSource ?: pageSource
        }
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
