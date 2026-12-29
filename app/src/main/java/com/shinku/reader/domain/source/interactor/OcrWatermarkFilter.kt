package com.shinku.reader.domain.source.interactor

internal object OcrWatermarkFilter {
    private const val URL_CHAR = """[^\s가-힣一-鿿ぁ-ヿ,()\[\]【】「」『』“”\"<>]"""
    private val domainPattern = Regex(
        """(?i)(?:https?://|www\.)$URL_CHAR+""",
    )
    private const val TOOMICS = """t\s*[o0]\s*[o0]\s*m\s*[i1l]\s*c\s*[s5]"""
    private const val DOT_COM = """\s*[.。,·•]\s*c\s*[o0]\s*m"""
    private val siteLogo = Regex(
        """(?i)(?:$TOOMICS$DOT_COM(?![a-z0-9])|(?<![a-z0-9])(?:(?:new\s*)?x\s*t\s*[o0]\s*[o0]\s*n|(?:s?t\s*[o0]\s*[o0]\s*n\s*)?뉴\s*(?:[엑액]\s*스|x)\s*[툰분문][)）]?|新\s*x\s*漫\s*[画畫]|$TOOMICS(?!$DOT_COM[a-z0-9]))(?:$DOT_COM|\s+c[o0]m)?(?![a-z0-9]))""",
    )
    private val explicitDomain = Regex(
        """(?i)(?<![a-z0-9-])(?:[a-z0-9-]+\.)+(?:com|net|org|io|cc|tv|xyz|jp|kr|cn|uk|de|fr|es|ru|br|mx)(?![a-z0-9])(?:/$URL_CHAR*)?""",
    )
    private val brandOnly = Regex(
        """(?i)^[^\p{L}\p{N}]*(?:s?t[o0]{2}n|webtoons?|mangadex|lezhin|tapas|naver|kakao(?:page)?|discord|patreon|ko-?fi|buymeacoffee|fanbox|pixiv|twitter|instagram|facebook|t\.me|telegram|reddit)(?:\s*[.,]?\s*(?:com|net|org|io|cc|me))?[^\p{L}\p{N}]*$""",
    )
    private val toonBesideDialogue = Regex("""(?i)^s?t\s*[o0]\s*[o0]\s*n\s*(?=[가-힣一-鿿]|$)|(?<=[가-힣一-鿿.!?])\s*s?t\s*[o0]\s*[o0]\s*n$""")
    private val domainSuffix = Regex("""(?i)^[.．]\s*(?:com|net|org|io|cc|me|to|kr|cn)$""")
    private val repeatedWhitespace = Regex("""\s{2,}""")

    fun isLikelyWatermark(text: String): Boolean = text.isNotBlank() && cleanText(text).isEmpty()

    fun cleanText(text: String): String = cleanLines(text).filter(String::isNotEmpty).joinToString(" ")

    fun cleanLines(text: String): List<String> {
        val raw = text.replace("\r\n", "\n").replace('\r', '\n')
        val folded = buildString(raw.length) {
            for (char in raw) {
                append(
                    when (char) {
                        in '！'..'～' -> char - 0xfee0
                        '　', '\u200B', '\u00A0' -> ' '
                        else -> char
                    },
                )
            }
        }
        val kept = raw.toCharArray()
        val masked = folded.toCharArray()
        fun remove(range: IntRange) {
            for (index in range) {
                if (kept[index] != '\n' && kept[index] != '\r') {
                    kept[index] = ' '
                    masked[index] = ' '
                }
            }
        }
        fun removeLogo(range: IntRange) {
            var start = range.first
            var end = range.last
            val bracket = "([【".indexOf(folded.getOrNull(start - 1) ?: ' ')
            if (bracket >= 0 && folded.getOrNull(end + 1) == ")]】"[bracket]) {
                start--
                end++
            }
            remove(start..end)
        }
        for (match in domainPattern.findAll(folded)) removeLogo(match.range)
        for (match in siteLogo.findAll(folded)) removeLogo(match.range)
        for (match in explicitDomain.findAll(masked.concatToString())) removeLogo(match.range)

        val result = mutableListOf<String>()
        var start = 0
        for (end in 0..masked.size) {
            if (end < masked.size && masked[end] != '\n' && masked[end] != '\r') continue
            val line = masked.concatToString(start, end)
            val label = line.trim()
            if (label.isEmpty() || brandOnly.matches(label) || domainSuffix.matches(label)) {
                result.add("")
            } else {
                val offset = start + line.indexOf(label)
                for (match in toonBesideDialogue.findAll(label)) {
                    remove(offset + match.range.first..offset + match.range.last)
                }
                val cleaned = kept.concatToString(start, end).trim()
                val dialogue = when {
                    cleaned == raw.substring(start, end).trim() -> cleaned
                    cleaned.none(Char::isLetterOrDigit) -> ""
                    else -> cleaned.trim('|', '｜', '·', '•', ' ').trim()
                }
                result.add(dialogue.replace(repeatedWhitespace, " "))
            }
            start = end + 1
        }
        return result
    }

    fun dialogueRange(raw: String, cleaned: String): IntRange? {
        val compact = raw.filterNot(Char::isWhitespace)
        val dialogue = cleaned.filterNot(Char::isWhitespace)
        if (dialogue.isEmpty() || compact == dialogue) return null
        val start = compact.indexOf(dialogue)
        return if (start < 0) null else start until start + dialogue.length
    }
}
