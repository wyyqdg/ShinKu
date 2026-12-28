package com.shinku.reader.domain.source.interactor

import kotlinx.coroutines.CancellationException

private val chineseText = Regex("[㐀-䶿一-鿿豈-﫿]")
private val koreanText = Regex("[가-힣ㄱ-ㅣᄀ-ᇿ]")
private val kanaText = Regex("[ぁ-ゟァ-ヿ]")
private val latinPhrase = Regex("[A-Za-z]{2,}\\s+[A-Za-z]{2,}")

private val latinLanguages = setOf(
    "english", "spanish", "french", "german", "portuguese", "italian", "indonesian", "vietnamese", "tagalog",
)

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
    if (glossary?.entries?.any { it.source.equals(original, ignoreCase = true) && it.preferred == output } == true) return true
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
        if (chineseText.containsMatchIn(output)) return true
        if (original.any(Char::isLetter) && original.equals(output, ignoreCase = true)) return false
        if (koreanText.containsMatchIn(original) || kanaText.containsMatchIn(original) || latinPhrase.containsMatchIn(output)) return false
        if (output.count(Char::isLetter) >= 3 && output.any(Char::isLowerCase)) return false
    }
    if (koreanText.containsMatchIn(output) && language != "ko" && language != "korean" && !chineseText.containsMatchIn(output)) return false
    if (kanaText.containsMatchIn(output) && language != "ja" && language != "japanese" && output == original) return false
    if (language in setOf("english", "en") && output == original && original.any { it.isLetter() && it.code > 0x2af }) return false
    return true
}

internal suspend fun <Input, Output> translateById(
    inputs: List<Input>,
    inputId: (Input) -> Int,
    outputId: (Output) -> Int,
    valid: (Input, Output) -> Boolean,
    request: suspend (List<Input>) -> List<Output>,
): List<Output> {
    val results = mutableMapOf<Int, Output>()
    suspend fun collect(batch: List<Input>) {
        val expected = batch.associateBy(inputId)
        for (output in request(batch)) {
            val index = outputId(output)
            val input = expected[index] ?: continue
            if (valid(input, output)) results.putIfAbsent(index, output)
        }
    }
    if (inputs.isEmpty()) return emptyList()
    collect(inputs)
    val missing = inputs.filterNot { results.containsKey(inputId(it)) }
    for (batch in missing.chunked(6)) {
        try {
            collect(batch)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            break
        }
    }
    return inputs.mapNotNull { results[inputId(it)] }
}
