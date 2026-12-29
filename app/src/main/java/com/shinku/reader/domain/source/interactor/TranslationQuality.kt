package com.shinku.reader.domain.source.interactor

import com.github.houbb.opencc4j.util.ZhConverterUtil
import kotlinx.coroutines.CancellationException

private val chineseText = Regex("[㐀-䶿一-鿿豈-﫿]")
private val koreanText = Regex("[가-힣ㄱ-ㅣᄀ-ᇿ]")
private val kanaText = Regex("[ぁ-ゟァ-ヿ]")
private val latinPhrase = Regex("[A-Za-z]{2,}\\s+[A-Za-z]{2,}")

internal fun String.inTargetScript(target: String): String {
    val language = target.trim().lowercase()
    if (!chineseText.containsMatchIn(this)) return this
    return when (language) {
        "chinese (simplified)", "zh-cn", "zh-hans", "简体中文", "簡體中文" -> ZhConverterUtil.toSimple(this)
        "chinese (traditional)", "zh-tw", "zh-hk", "zh-hant", "繁体中文", "繁體中文" -> ZhConverterUtil.toTraditional(this)
        else -> this
    }
}

private val latinLanguages = setOf(
    "english", "spanish", "french", "german", "portuguese", "italian", "indonesian", "vietnamese", "tagalog",
)

private fun TranslationGlossary.hasExactEntry(source: String, output: String): Boolean =
    entries.any { it.source.equals(source, ignoreCase = true) && it.preferred == output }

internal fun TranslationGlossary.cleanTranslation(source: String, translation: String): String {
    val output = translation.trim()
    return if (hasExactEntry(source.trim(), output)) output else OcrWatermarkFilter.cleanText(output)
}

internal fun isUsableTranslation(
    source: String,
    translation: String,
    target: String,
    glossary: TranslationGlossary? = null,
    sourceLanguage: String = "Auto-Detect",
): Boolean {
    val output = translation.trim()
    if (output.isBlank() || output.equals("null", ignoreCase = true)) return false
    val original = source.trim()
    if (glossary?.hasExactEntry(original, output) == true) return true
    if (original.any(Char::isLetter) && output.none(Char::isLetterOrDigit)) return false
    val language = target.lowercase().trim()
    val from = sourceLanguage.lowercase().trim()
    if (from in latinLanguages && language in latinLanguages && from != language &&
        original.equals(output, ignoreCase = true) && latinPhrase.containsMatchIn(original)
    ) {
        return false
    }
    val isChinese = language.startsWith("chinese") || language.startsWith("zh") || language.contains("中文")
    if (isChinese) {
        if (koreanText.containsMatchIn(output) || kanaText.containsMatchIn(output)) return false
        if (chineseText.containsMatchIn(output)) {
            return output != original || output.inTargetScript(language) == output
        }
        if (original.any(Char::isLetter) && original.equals(output, ignoreCase = true)) return false
        if (koreanText.containsMatchIn(original) || kanaText.containsMatchIn(original) || latinPhrase.containsMatchIn(output)) return false
        if (output.count(Char::isLetter) >= 3) return false
    }
    if (koreanText.containsMatchIn(output) && language != "ko" && language != "korean" && !chineseText.containsMatchIn(output)) return false
    if (kanaText.containsMatchIn(output) && language != "ja" && language != "japanese" && output == original) return false
    if (language in setOf("english", "en") && output == original && original.any { it.isLetter() && it.code > 0x2af }) return false
    return true
}

internal class TranslationBatchTooLarge : Exception()

internal suspend fun <Input, Output> translateById(
    inputs: List<Input>,
    inputId: (Input) -> Int,
    inputLength: (Input) -> Int,
    outputId: (Output) -> Int,
    valid: (Input, Output) -> Boolean,
    request: suspend (List<Input>) -> List<Output>,
): List<Output> {
    val results = mutableMapOf<Int, Output>()
    val oversized = mutableSetOf<Int>()
    var requestLimit = 24
    var lastSingleRejected = false
    suspend fun collect(entries: List<Input>) {
        var start = 0
        while (start < entries.size) {
            val end = minOf(entries.size, start + requestLimit)
            val batch = entries.subList(start, end)
            val outputs = try {
                request(batch)
            } catch (failure: TranslationBatchTooLarge) {
                if (batch.size > 1) {
                    requestLimit = minOf(6, batch.size / 2)
                    continue
                }
                if (lastSingleRejected) throw failure
                lastSingleRejected = true
                oversized.add(inputId(batch.single()))
                start = end
                continue
            }
            lastSingleRejected = false
            val expected = batch.associateBy(inputId)
            for (output in outputs) {
                val index = outputId(output)
                val input = expected[index] ?: continue
                if (valid(input, output)) results.putIfAbsent(index, output)
            }
            start = end
        }
    }
    var offset = 0
    while (offset < inputs.size) {
        var end = offset
        var characters = 0
        while (end < inputs.size && end - offset < 24) {
            val length = inputLength(inputs[end])
            if (end > offset && characters + length > 3500) break
            characters += length
            end++
        }
        val batch = inputs.subList(offset, end)
        offset = end
        try {
            collect(batch)
            val missing = batch.filterNot { inputId(it) in results || inputId(it) in oversized }
            for (retry in missing.chunked(6)) collect(retry)
        } catch (_: TranslationBatchTooLarge) {
            break
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            if (results.isEmpty()) throw failure
            break
        }
    }
    return inputs.mapNotNull { results[inputId(it)] }
}
