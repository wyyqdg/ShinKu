package com.shinku.reader.domain.source.interactor

internal object OcrWatermarkFilter {
    private val domainPattern = Regex(
        """(?i)(?:https?://[^\s]+|www\.[^\s]+|\b(?:[a-z0-9-]+\.)+(?:com|net|org|info|biz|io|co|me|tv|cc|xyz|top|club|site|online|shop|app|gg|to|vip|pro|jp|kr|cn|us|uk|de|fr|es|it|ru|br|mx|in)\b(?:/[^\s]*)?)""",
    )
    private val siteLogo = Regex(
        """(?i)(?<![a-z0-9])(?:(?:new[ \t]*)?x[ \t]*t[o0]{2}n|뉴[ \t]*(?:엑스|액스|x)[ \t]*[툰분문][)）]?|新[ \t]*[xＸｘ][ \t]*漫[画畫]|t[o0]{2}m[i1l]cs)(?:[ \t]*[.．,·]?[ \t]*c[o0]m)?(?![a-z0-9])""",
    )
    private val brandOnly = Regex(
        """(?i)^[^\p{L}\p{N}]*(?:s?t[o0]{2}n|webtoons?|mangadex|lezhin|tapas|naver|kakao(?:page)?|discord|patreon|ko-?fi|buymeacoffee|fanbox|pixiv|twitter|instagram|facebook|t\.me|telegram|reddit)(?:\s*[.,]?\s*(?:com|net|org|io|cc|me))?[^\p{L}\p{N}]*$""",
    )
    private val toonBesideDialogue = Regex("""^S?T[O0]{2}N\s+(?=[가-힣一-鿿])|(?<=[가-힣一-鿿.!?])\s+T[O0]{2}N$""")
    private val domainSuffix = Regex("""(?i)^[.．]\s*(?:com|net|org|io|cc|me|to|kr|cn)$""")
    private val repeatedWhitespace = Regex("""\s{2,}""")

    fun isLikelyWatermark(text: String): Boolean = text.isNotBlank() && cleanText(text).isEmpty()

    fun cleanText(text: String): String = text.lineSequence().mapNotNull { line ->
        val trimmed = line.trim()
        val withoutSites = siteLogo.replace(domainPattern.replace(trimmed, " "), " ").trim()
        val cleaned = toonBesideDialogue.replace(withoutSites, "").replace(repeatedWhitespace, " ").trim()
        cleaned.takeUnless {
            it.isEmpty() || brandOnly.matches(it) || domainSuffix.matches(it) ||
                (withoutSites != trimmed && it.none(Char::isLetterOrDigit))
        }
    }.joinToString(" ")
}
