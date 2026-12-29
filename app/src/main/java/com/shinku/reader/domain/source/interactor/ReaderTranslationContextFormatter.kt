package com.shinku.reader.domain.source.interactor

import com.shinku.reader.i18n.MR

internal object ReaderTranslationContextFormatter {
    const val MAX_CONTEXT_CHARS = 1500
    private const val MAX_PREVIOUS_PAGE_CHARS = 340
    private const val MAX_NEXT_PAGE_CHARS = 140
    private const val MAX_HINT_CHARS = 200
    private const val PREVIOUS = "Previous page in this chapter (source OCR):"
    private const val NEXT = "Next page in this chapter (source OCR):"
    private const val HINTS = "Translation hints (secondary terminology reference only; prefer the original OCR):"
    private val whitespace = Regex("""\s+""")

    data class SourcePage(
        val pageNumber: Int,
        val text: String,
    )

    fun build(
        previousPage: SourcePage? = null,
        nextPage: SourcePage? = null,
        terminologyHints: List<Pair<String, String>> = emptyList(),
    ): String {
        val sections = mutableListOf<String>()
        previousPage?.let { page ->
            val excerpt = normalize(page.text).takeLast(MAX_PREVIOUS_PAGE_CHARS).trimStart()
            if (excerpt.isNotEmpty()) sections.add("$PREVIOUS\n#${page.pageNumber}: $excerpt")
        }
        nextPage?.let { page ->
            val excerpt = normalize(page.text).take(MAX_NEXT_PAGE_CHARS).trimEnd()
            if (excerpt.isNotEmpty()) sections.add("$NEXT\n#${page.pageNumber}: $excerpt")
        }
        formatTerminologyHints(terminologyHints).takeIf { it.isNotEmpty() }?.let(sections::add)
        return sections.joinToString("\n\n").take(MAX_CONTEXT_CHARS).trim()
    }

    fun preview(context: String): String = context.lineSequence().joinToString("\n") { line ->
        when (line) {
            PREVIOUS -> localizedPreviewString(MR.strings.shinku_ai_preview_previous_page, PREVIOUS)
            NEXT -> localizedPreviewString(MR.strings.shinku_ai_preview_next_page, NEXT)
            HINTS -> localizedPreviewString(MR.strings.shinku_ai_preview_context_hints, HINTS)
            else -> line
        }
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

        val lines = mutableListOf<String>()
        var used = 0
        for ((source, target) in validHints) {
            val line = "${source.take(60)} => ${target.take(60)}"
            if (used + line.length + 1 > MAX_HINT_CHARS) break
            lines.add(line)
            used += line.length + 1
        }
        if (lines.isEmpty()) return ""
        return "$HINTS\n${lines.joinToString("\n")}"
    }

    private fun normalize(text: String): String = whitespace.replace(text, " ").trim()
}
