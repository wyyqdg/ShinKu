package com.shinku.reader.domain.source.interactor

internal object OcrWatermarkFilter {
    private val domainPattern = Regex(
        """(?i)(?:https?://[^\s]+|www\.[^\s]+|\b(?:[a-z0-9-]+\.)+(?:com|net|org|info|biz|io|co|me|tv|cc|xyz|top|club|site|online|shop|app|gg|to|vip|pro|jp|kr|cn|us|uk|de|fr|es|it|ru|br|mx|in)\b(?:/[^\s]*)?)""",
    )
    private val brandOnlyPattern = Regex(
        """(?i)^\W*(?:toomics|webtoons?|mangadex|lezhin|tapas|naver|kakao(?:page)?|discord|patreon|ko-?fi|buymeacoffee|fanbox|pixiv|twitter|instagram|facebook|t\.me|telegram|reddit)(?:\s*[.,]?\s*(?:com|net|org|io|cc|me))?\W*$""",
    )
    private val tldOnlyPattern = Regex(
        """(?i)^\W*(?:com|net|org|info|biz|io|co|me|tv|cc|xyz|top|club|site|online|shop|app|gg|to|vip|pro|jp|kr|cn|us|uk|de|fr|es|it|ru|br|mx|in)\W*$""",
    )
    private val repeatedWhitespace = Regex("""\s{2,}""")

    fun isLikelyWatermark(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return false
        if (brandOnlyPattern.matches(trimmed) || tldOnlyPattern.matches(trimmed)) return true
        if (domainPattern.matches(trimmed)) return true
        if (!domainPattern.containsMatchIn(trimmed)) return false
        val withoutDomains = domainPattern.replace(trimmed, " ").trim { !it.isLetterOrDigit() }
        return withoutDomains.isEmpty() || brandOnlyPattern.matches(withoutDomains)
    }

    fun cleanText(text: String): String {
        if (isLikelyWatermark(text)) return ""
        return domainPattern.replace(text, " ")
            .replace(repeatedWhitespace, " ")
            .trim()
    }
}
