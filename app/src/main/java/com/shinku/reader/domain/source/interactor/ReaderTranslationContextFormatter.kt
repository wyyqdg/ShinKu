package com.shinku.reader.domain.source.interactor

internal object ReaderTranslationContextFormatter {
    const val MAX_CONTEXT_CHARS = 1500
    const val MAX_METADATA_CHARS = 150
    const val MAX_PREVIOUS_PAGE_CHARS = 340
    const val MAX_PREVIOUS_CHAPTER_PAGE_CHARS = 260
    const val MAX_NEXT_PAGE_CHARS = 140
    const val MAX_HINT_CHARS = 200

    private val whitespace = Regex("""\s+""")

    data class SourcePage(
        val pageNumber: Int,
        val text: String,
    )

    fun build(
        metadata: List<String>,
        previousPages: List<SourcePage> = emptyList(),
        previousChapterPages: List<SourcePage> = emptyList(),
        nextPage: SourcePage? = null,
        terminologyHints: List<Pair<String, String>> = emptyList(),
        maxChars: Int = MAX_CONTEXT_CHARS,
    ): String {
        val sections = mutableListOf<String>()
        val metadataText = metadata
            .map { normalize(it) }
            .filter { it.isNotEmpty() }
            .joinToString("\n")
            .take(MAX_METADATA_CHARS)
        if (metadataText.isNotEmpty()) {
            sections.add(metadataText)
        }

        formatSourcePages(
            title = "Previous chapter ending (source OCR, authoritative; oldest to newest)",
            pages = previousChapterPages,
            perPageLimit = MAX_PREVIOUS_CHAPTER_PAGE_CHARS,
        ).takeIf { it.isNotEmpty() }?.let(sections::add)

        formatSourcePages(
            title = "Previous pages in current chapter (source OCR, authoritative; oldest to newest)",
            pages = previousPages,
            perPageLimit = MAX_PREVIOUS_PAGE_CHARS,
        ).takeIf { it.isNotEmpty() }?.let(sections::add)

        nextPage?.let { page ->
            val text = normalize(page.text).take(MAX_NEXT_PAGE_CHARS)
            if (text.isNotEmpty()) {
                sections.add(
                    "Next page in current chapter (source OCR, optional):\n" +
                        "Page ${page.pageNumber}: $text",
                )
            }
        }

        formatTerminologyHints(terminologyHints)
            .takeIf { it.isNotEmpty() }
            ?.let(sections::add)

        return sections.joinToString("\n\n").take(maxChars).trim()
    }

    private fun formatSourcePages(
        title: String,
        pages: List<SourcePage>,
        perPageLimit: Int,
    ): String {
        val lines = pages.mapNotNull { page ->
            val text = normalize(page.text).take(perPageLimit)
            if (text.isEmpty()) null else "Page ${page.pageNumber}: $text"
        }
        if (lines.isEmpty()) return ""
        return "$title:\n${lines.joinToString("\n")}"
    }

    private fun formatTerminologyHints(hints: List<Pair<String, String>>): String {
        val validHints = hints.mapNotNull { (original, translated) ->
            val source = normalize(original)
            val target = normalize(translated)
            if (source.isEmpty() || target.isEmpty() || source.equals(target, ignoreCase = true)) {
                null
            } else {
                source to target
            }
        }
            .distinctBy { it.first.lowercase() }
            .sortedBy { (source, target) -> source.length + target.length }
        if (validHints.isEmpty()) return ""

        val title = "Translation hints (secondary terminology reference only; may contain errors — always prefer source OCR above)"
        val lines = mutableListOf<String>()
        var used = title.length + 1
        for ((source, target) in validHints) {
            val line = "${source.take(60)} => ${target.take(60)}"
            if (used + line.length + 1 > MAX_HINT_CHARS) break
            lines.add(line)
            used += line.length + 1
        }
        if (lines.isEmpty()) return ""
        return "$title:\n${lines.joinToString("\n")}"
    }

    private fun normalize(text: String): String = whitespace.replace(text, " ").trim()
}
