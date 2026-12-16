package com.shinku.reader.domain.source.interactor

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

enum class RemoteAiContext {
    PAGE_TEXT,
    TRANSLATION_INPUT,
    SERIES_DETAILS,
    READING_HISTORY,
    GENRE_PREFERENCES,
}

class RemoteAiPrompt(
    private val instructions: String,
    sections: Map<RemoteAiContext, String>,
    private val required: Set<RemoteAiContext> = emptySet(),
    display: Display? = null,
) {
    class Display(
        val instructions: String,
        sections: Map<RemoteAiContext, String>,
    ) {
        internal val context = sections.filterValues { it.isNotBlank() }.mapValues { sanitizeReaderTranslationText(it.value) }
    }

    private val context = sections.filterValues { it.isNotBlank() }.mapValues { sanitizeReaderTranslationText(it.value) }
    private val displayContext = display?.context ?: context
    private val displayInstructions = display?.instructions ?: instructions
    val categories: Set<RemoteAiContext> get() = context.keys

    fun canSend(selected: Set<RemoteAiContext>): Boolean =
        selected.isNotEmpty() && selected.all { it in categories } && selected.containsAll(required)

    fun render(selected: Set<RemoteAiContext>): String =
        (listOf(instructions) + context.filterKeys { it in selected }.values).joinToString("\n\n")

    fun renderPreview(selected: Set<RemoteAiContext>): String =
        (listOf(displayInstructions) + displayContext.filterKeys { it in selected }.values).joinToString("\n\n")
}

internal typealias AuthorizeAiContext = suspend (String, RemoteAiPrompt) -> Set<RemoteAiContext>?

internal suspend fun sendApprovedAiContext(
    destination: String,
    prompt: RemoteAiPrompt,
    authorize: AuthorizeAiContext,
    send: suspend (String) -> String,
): String {
    val selected = authorize(destination, prompt)?.takeIf(prompt::canSend) ?: throw ReaderTranslationDeclined()
    currentCoroutineContext().ensureActive()
    return send(prompt.render(selected))
}
