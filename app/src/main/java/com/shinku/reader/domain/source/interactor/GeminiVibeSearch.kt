package com.shinku.reader.domain.source.interactor

import com.shinku.reader.core.common.util.lang.withIOContext
import com.shinku.reader.domain.ai.GeminiApi
import com.shinku.reader.domain.ai.GeminiApiException
import com.shinku.reader.domain.ai.OpenAiCompatibleEngine
import com.shinku.reader.domain.ai.forReaderContext
import com.shinku.reader.exh.source.ShinKuPreferences
import com.shinku.reader.i18n.MR
import eu.kanade.tachiyomi.network.NetworkHelper
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

private const val MAX_STORY_CONTEXT_CHARS = ReaderTranslationContextFormatter.MAX_CONTEXT_CHARS

class GeminiVibeSearch(
    private val networkHelper: NetworkHelper,
    private val shinkuPreferences: ShinKuPreferences = Injekt.get(),
    private val aiEngineRegistry: com.shinku.reader.domain.ai.AiEngineRegistry = Injekt.get(),
) {
    private val translationRequests = Mutex()
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val vibeCache = java.util.Collections.synchronizedMap(object : LinkedHashMap<String, List<String>>(50, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<String>>?): Boolean = size > 50
    })

    private val similarCache = java.util.Collections.synchronizedMap(object : LinkedHashMap<String, List<String>>(50, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<String>>?): Boolean = size > 50
    })

    private val recapCache = java.util.Collections.synchronizedMap(object : LinkedHashMap<String, String>(30, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean = size > 30
    })

    private val readerContextClient by lazy { networkHelper.client.forReaderContext() }

    suspend fun getMangaTitles(query: String, apiKey: String, model: String): List<String> {
        val cacheKey = query.trim().lowercase()
        vibeCache[cacheKey]?.let { return it }

        return withIOContext {
            try {
                val activeEngine = aiEngineRegistry.getActiveEngine()
                val prompt = """
                    You are a manga discovery expert. Based on the following user description, provide a list of up to 10 real manga titles that match the "vibe".
                    User Description: "$query"
                    Return ONLY a JSON array of strings containing the titles. No extra text.
                    Example: ["Title 1", "Title 2"]
                """.trimIndent()
                val result = activeEngine.generateTitles(prompt)
                val titles = result.getOrElse { callGemini(query, apiKey, model) }
                if (titles.isNotEmpty()) {
                    vibeCache[cacheKey] = titles
                }
                titles
            } catch (e: Exception) {
                emptyList()
            }
        }
    }

    suspend fun getLatestUserAgent(apiKey: String, model: String, currentUa: String): String {
        return withIOContext {
            if (!shinkuPreferences.isAiConfigured() && apiKey.isBlank()) return@withIOContext ""
            try {
                val prompt = "Based on this User-Agent string: '$currentUa', provide the latest stable version of it for the same browser and platform. Return ONLY the updated User-Agent string, no extra text."
                val text = callGeminiForText(prompt, apiKey, model)
                if (text.startsWith("Error:")) "" else text.trim().removeSurrounding("\"")
            } catch (e: Exception) {
                ""
            }
        }
    }

    internal suspend fun getSimilarManga(
        title: String,
        description: String,
        apiKey: String,
        model: String,
        authorize: AuthorizeAiContext,
    ): List<String> {
        val cacheKey = "$title::$description".lowercase()
        similarCache[cacheKey]?.let { return it }

        return withIOContext {
            if (!shinkuPreferences.isAiConfigured() && apiKey.isBlank()) return@withIOContext emptyList()
            try {
                val prompt = """
                    Based on the supplied manga details, suggest 5-10 other real manga titles with a similar tone or themes.
                    Return ONLY a JSON array of strings.
                """.trimIndent()
                val preview = localizedPreviewString(
                    MR.strings.shinku_ai_preview_similar_instruction,
                    "Based on the supplied manga details, suggest 5-10 other real manga titles with a similar tone or themes. Return only a JSON array of titles.",
                )
                val text = sendContext(
                    RemoteAiPrompt(
                        prompt,
                        mapOf(RemoteAiContext.SERIES_DETAILS to "Series: $title\nDescription: $description"),
                        display = RemoteAiPrompt.Display(
                            preview,
                            mapOf(RemoteAiContext.SERIES_DETAILS to seriesPreviewDetails(title, description)),
                        ),
                    ),
                    apiKey, model, authorize,
                )
                val start = text.indexOf("[")
                val end = text.lastIndexOf("]") + 1
                if (start != -1 && end > start) {
                    val jsonArray = text.substring(start, end)
                    val titles = json.decodeFromString<List<String>>(jsonArray)
                    if (titles.isNotEmpty()) {
                        similarCache[cacheKey] = titles
                    }
                    titles
                } else {
                    emptyList()
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                emptyList()
            }
        }
    }

    internal suspend fun explainFootnotes(
        text: String,
        apiKey: String,
        model: String,
        authorize: AuthorizeAiContext,
    ): String {
        val instruction = "Explain any cultural references, puns, or nuances in the supplied manga page text. Be concise."
        val preview = localizedPreviewString(MR.strings.shinku_ai_preview_footnotes_instruction, instruction)
        return sendContext(
            RemoteAiPrompt(
                instruction,
                mapOf(RemoteAiContext.PAGE_TEXT to text),
                display = RemoteAiPrompt.Display(preview, mapOf(RemoteAiContext.PAGE_TEXT to text)),
            ),
            apiKey,
            model,
            authorize,
        )
    }

    fun cleanMangaTitle(title: String): String {
        return title
            .replace("\\[.*?]".toRegex(), "")
            .replace("\\(.*?\\)".toRegex(), "")
            .replace("\\{.*?\\}".toRegex(), "")
            .replace("(?i)^(\\s*ch\\.?\\s*\\d+.*?-|chapter\\s*\\d+.*?-)", "")
            .trim()
            .ifBlank { title }
    }

    internal suspend fun explainCharacterAndLoreCodex(
        text: String,
        mangaTitle: String,
        chapterName: String,
        apiKey: String,
        model: String,
        synopsis: String? = null,
        authorize: AuthorizeAiContext,
    ): String {
        val cleanTitle = cleanMangaTitle(mangaTitle)
        val seriesDetails = buildString {
            appendLine("Series: $cleanTitle")
            if (!synopsis.isNullOrBlank()) {
                appendLine("Series Premise / Synopsis: ${synopsis.trim().take(600)}")
            }
        }
        val previewSeriesDetails = buildString {
            appendLine(localizedPreviewString(MR.strings.shinku_ai_preview_series, "Series: %1\$s", cleanTitle))
            if (!synopsis.isNullOrBlank()) {
                appendLine(
                    localizedPreviewString(
                        MR.strings.shinku_ai_preview_synopsis,
                        "Series Premise / Synopsis: %1\$s",
                        synopsis.trim().take(600),
                    ),
                )
            }
        }.trimEnd()
        val previewHistory = chapterName.takeIf(String::isNotBlank)?.let {
            localizedPreviewString(MR.strings.shinku_ai_preview_current_chapter, "Current chapter: %1\$s", it)
        }.orEmpty()
        val instruction = "Explain the characters, factions, and terminology referenced in the supplied page. " +
            "Use only the supplied context. Do not reveal events beyond the page or the specified chapter."
        val prompt = RemoteAiPrompt(
            instruction,
            mapOf(
                RemoteAiContext.PAGE_TEXT to text,
                RemoteAiContext.SERIES_DETAILS to seriesDetails,
                RemoteAiContext.READING_HISTORY to chapterName.takeIf(String::isNotBlank)?.let { "Current chapter: $it" }.orEmpty(),
            ),
            required = setOf(RemoteAiContext.PAGE_TEXT),
            display = RemoteAiPrompt.Display(
                localizedPreviewString(MR.strings.shinku_ai_preview_codex_instruction, instruction),
                mapOf(
                    RemoteAiContext.PAGE_TEXT to text,
                    RemoteAiContext.SERIES_DETAILS to previewSeriesDetails,
                    RemoteAiContext.READING_HISTORY to previewHistory,
                ),
            ),
        )
        return sendContext(prompt, apiKey, model, authorize)
    }

    suspend fun translateText(text: String, apiKey: String, model: String, targetLanguage: String = "English"): String {
        return callGeminiForText(
            "Translate this manga text to $targetLanguage, preserving the tone and style: \"$text\". Return ONLY the translation.",
            apiKey,
            model,
        )
    }

    @kotlinx.serialization.Serializable
    data class TranslationBlockInput(
        val id: Int,
        val text: String,
    )

    @kotlinx.serialization.Serializable
    data class TranslationBlockOutput(
        val id: Int,
        val text: String,
    )

    internal class ReaderTranslationProvider(
        val cacheIdentity: String,
        val destination: String,
        val providerId: String,
        val send: suspend (String) -> String,
    )

    internal fun readerTranslationProvider(apiKey: String, model: String): ReaderTranslationProvider? {
        val compatibleEngine = aiEngineRegistry.getActiveEngine() as? OpenAiCompatibleEngine
        if (compatibleEngine != null) {
            val compatibleConfig = compatibleEngine.resolveConfig().takeIf { it.isAvailable } ?: return null
            val destination = compatibleConfig.readerDestination ?: return null
            return ReaderTranslationProvider(
                cacheIdentity = "${compatibleConfig.provider}|${compatibleConfig.baseUrl}|${compatibleConfig.model}",
                destination = destination,
                providerId = compatibleConfig.provider,
            ) { prompt ->
                compatibleEngine.generateApprovedReaderText(prompt, compatibleConfig)
                    .getOrElse { failure ->
                        if (failure is kotlinx.coroutines.CancellationException) throw failure
                        if (failure is OpenAiCompatibleEngine.InputTooLong) throw TranslationBatchTooLarge()
                        error("Cloud AI request failed")
                    }
            }
        }
        if (apiKey.isBlank()) return null
        return ReaderTranslationProvider(
            cacheIdentity = "gemini|$model",
            destination = "Google Gemini (generativelanguage.googleapis.com)",
            providerId = "gemini",
        ) { prompt ->
            try {
                GeminiApi(readerContextClient).generateText(prompt, apiKey, model).text
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (failure: GeminiApiException) {
                if (failure.statusCode == 413) throw TranslationBatchTooLarge()
                error("Cloud AI request failed")
            } catch (_: Exception) {
                error("Cloud AI request failed")
            }
        }
    }

    private suspend fun sendContext(
        prompt: RemoteAiPrompt,
        apiKey: String,
        model: String,
        authorize: AuthorizeAiContext,
    ): String {
        val provider = readerTranslationProvider(apiKey, model) ?: error("No cloud AI provider is configured")
        return sendApprovedAiContext(provider.destination, prompt, authorize, provider.send)
    }

    internal suspend fun translateBlocks(
        blocks: List<TranslationBlockInput>,
        targetLanguage: String,
        sourceLanguage: String = "Auto-Detect",
        glossary: TranslationGlossary = TranslationGlossary(),
        storyContext: String = "",
        provider: ReaderTranslationProvider,
        ensureCurrent: () -> Unit = {},
        authorize: AuthorizeAiContext,
    ): List<TranslationBlockOutput> {
        if (blocks.isEmpty()) return emptyList()
        val cleanStoryContext = sanitizeReaderTranslationText(storyContext.trim()).take(MAX_STORY_CONTEXT_CHARS)
        fun buildPrompt(batch: List<TranslationBlockInput>): RemoteAiPrompt {
            val blocksJson = json.encodeToString(
                batch.map { it.copy(text = sanitizeReaderTranslationText(it.text)) },
            )
            val targetLangName = sanitizeReaderTranslationText(targetLanguage)
            val translationContext = if (sourceLanguage == "Auto-Detect") {
                "to $targetLangName (auto-detect the source language)"
            } else {
                "from ${sanitizeReaderTranslationText(sourceLanguage)} to $targetLangName"
            }
            val instructions = buildString {
                appendLine(
                    "You are an expert manga/manhwa scanlation translator and typesetter. " +
                        "Translate the following OCR text blocks $translationContext.",
                )
                appendLine("Guidelines:")
                appendLine(
                    "1. The input comes from optical character recognition (OCR) of speech bubbles; " +
                        "silently infer and heal minor OCR character mistakes or broken words using the surrounding dialogue context.",
                )
                appendLine(
                    "2. Keep translations natural, punchy, and concise so they fit comfortably inside comic speech balloons without wordy filler.",
                )
                appendLine("3. Preserve character voice, honorifics/terminology where appropriate for the series, and dramatic tone.")
                appendLine(
                    "4. Return ONLY a valid JSON array of objects with the exact same integer \"id\" and translated \"text\" " +
                        "(no markdown code fences or commentary).",
                )
                appendLine(
                    "5. Return exactly one output object for EVERY input id, even for very short lines, single characters, " +
                        "repeated lines, or ambiguous fragments. Never omit any id.",
                )
                appendLine(
                    "6. Every translated \"text\" value MUST be written in $targetLangName. " +
                        "Never translate into English or leave the source language unchanged unless $targetLangName itself is English.",
                )
                if (cleanStoryContext.isNotEmpty()) {
                    appendLine(
                        "7. The supplied story context contains source-language OCR excerpts (authoritative) and optional " +
                            "translation hints (secondary; may contain errors). Use the source OCR to resolve names, " +
                            "relationships, pronouns, tone, and continuity. Never let translation hints override the source OCR. " +
                            "Do not translate, quote, or repeat the context in the output.",
                    )
                }
            }.trimIndent()

            val previewInstructions = if (sourceLanguage == "Auto-Detect") {
                localizedPreviewString(
                    MR.strings.shinku_ai_preview_translate_to,
                    "Translate the following OCR text blocks to %1\$s.",
                    localizedPreviewLanguage(targetLanguage),
                )
            } else {
                localizedPreviewString(
                    MR.strings.shinku_ai_preview_translate_from_to,
                    "Translate the following OCR text blocks from %1\$s to %2\$s.",
                    localizedPreviewLanguage(sourceLanguage),
                    localizedPreviewLanguage(targetLanguage),
                )
            }
            val previewContext = if (cleanStoryContext.isNotEmpty()) {
                localizedPreviewString(
                    MR.strings.shinku_ai_preview_story_context,
                    "Story context (reference only):\n%1\$s",
                    ReaderTranslationContextFormatter.preview(cleanStoryContext),
                ) + "\n"
            } else {
                ""
            }
            val previewInput = buildString {
                if (previewContext.isNotEmpty()) append(previewContext)
                val matching = glossary.matchingCloudEntries(batch)
                if (matching.isNotEmpty()) {
                    appendLine(
                        localizedPreviewString(
                            MR.strings.shinku_ai_preview_glossary_terms,
                            "Use these preferred translations for matching terms: %1\$s.",
                            json.encodeToString(matching),
                        ),
                    )
                }
                if (glossary.preserveHonorifics) {
                    appendLine(
                        localizedPreviewString(
                            MR.strings.shinku_ai_preview_keep_honorifics,
                            "Preserve honorific suffixes in the translated dialogue.",
                        ),
                    )
                }
                appendLine(localizedPreviewString(MR.strings.shinku_ai_preview_input, "Input:"))
                append(blocksJson)
            }
            val remoteInput = buildString {
                if (cleanStoryContext.isNotEmpty()) {
                    appendLine("Story context (for reference only; do not translate or include in output):")
                    appendLine(cleanStoryContext)
                }
                appendLine(glossary.cloudInstructions(batch))
                appendLine("Input:")
                append(blocksJson)
            }
            return RemoteAiPrompt(
                instructions,
                mapOf(RemoteAiContext.TRANSLATION_INPUT to remoteInput),
                display = RemoteAiPrompt.Display(
                    previewInstructions,
                    mapOf(RemoteAiContext.TRANSLATION_INPUT to previewInput),
                ),
            )
        }

        val wholePage = buildPrompt(blocks)
        val granted = authorize(provider.destination, wholePage)?.takeIf(wholePage::canSend) ?: throw ReaderTranslationDeclined()
        suspend fun requestTranslations(batch: List<TranslationBlockInput>): List<TranslationBlockOutput> {
            val prompt = if (batch.size == blocks.size) wholePage else buildPrompt(batch)
            val resultText = sendApprovedAiContext(provider.destination, prompt, { _, _ -> granted }) { approved ->
                translationRequests.withLock {
                    ensureCurrent()
                    provider.send(approved)
                }
            }
            return try {
                parseTranslationOutputs(resultText).mapNotNull { output ->
                    val input = batch.firstOrNull { it.id == output.id } ?: return@mapNotNull null
                    val dialogue = glossary.cleanTranslation(input.text, output.text)
                    val preferred = glossary.entries.any { it.preferred == dialogue }
                    output.copy(text = if (preferred) dialogue else dialogue.inTargetScript(targetLanguage))
                }
            } catch (_: IllegalStateException) {
                emptyList()
            }
        }

        return translateById(
            inputs = blocks,
            inputId = TranslationBlockInput::id,
            inputLength = { it.text.length },
            outputId = TranslationBlockOutput::id,
            valid = { input, output -> isUsableTranslation(input.text, output.text, targetLanguage, glossary, sourceLanguage) },
            request = ::requestTranslations,
        )
    }

    private fun parseTranslationOutputs(resultText: String): List<TranslationBlockOutput> {
        val cleanResult = resultText
            .replace("```json", "")
            .replace("```", "")
            .trim()

        return try {
            val start = cleanResult.indexOfFirst { it == '[' || it == '{' }
            if (start >= 0) {
                val end = cleanResult.lastIndexOf(if (cleanResult[start] == '[') ']' else '}')
                val root = if (end > start) runCatching { json.parseToJsonElement(cleanResult.substring(start, end + 1)) }.getOrNull() else null
                val items = when (root) {
                    is JsonArray -> root
                    is JsonObject -> listOf("translations", "results", "data", "blocks", "output")
                        .firstNotNullOfOrNull { root[it] as? JsonArray } ?: listOf(root)
                    else -> emptyList()
                }
                val outputs = items.mapNotNull { item ->
                    val obj = item as? JsonObject ?: return@mapNotNull null
                    val id = (obj["id"] as? JsonPrimitive)?.content?.toIntOrNull() ?: return@mapNotNull null
                    val text = listOf("translation", "translatedText", "text").firstNotNullOfOrNull { field ->
                        (obj[field] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.takeIf { it.isNotEmpty() }
                    } ?: return@mapNotNull null
                    TranslationBlockOutput(id, text)
                }
                if (outputs.isNotEmpty()) return outputs
            }

            // Fallback Regex: handle quotes and any property ordering
            val regex = Regex("""\{\s*"id"\s*:\s*"?(\d+)"?\s*,\s*"text"\s*:\s*"((?:[^"\\]|\\.)*)"""")
            val regexReversed = Regex("""\{\s*"text"\s*:\s*"((?:[^"\\]|\\.)*)"\s*,\s*"id"\s*:\s*"?(\d+)"?""")
            var parsed = regex.findAll(cleanResult).map { match ->
                val id = match.groupValues[1].toInt()
                val text = match.groupValues[2]
                    .replace("\\\"", "\"")
                    .replace("\\n", "\n")
                    .replace("\\\\", "\\")
                TranslationBlockOutput(id, text.trim())
            }.filter { it.text.isNotBlank() }.toList()

            if (parsed.isEmpty()) {
                parsed = regexReversed.findAll(cleanResult).map { match ->
                    val text = match.groupValues[1]
                        .replace("\\\"", "\"")
                        .replace("\\n", "\n")
                        .replace("\\\\", "\\")
                    val id = match.groupValues[2].toInt()
                    TranslationBlockOutput(id, text.trim())
                }.filter { it.text.isNotBlank() }.toList()
            }

            if (parsed.isNotEmpty()) {
                parsed
            } else {
                error("Invalid translation response")
            }
        } catch (_: Exception) {
            error("Invalid translation response")
        }
    }

    internal suspend fun enrichMetadata(
        title: String,
        currentDescription: String,
        apiKey: String,
        model: String,
        authorize: AuthorizeAiContext,
    ): EnrichedMetadata? {
        return withIOContext {
            if (!shinkuPreferences.isAiConfigured() && apiKey.isBlank()) return@withIOContext null
            try {
                val prompt = """
                    You are a manga librarian. Enrich the metadata based on the supplied title and description.

                    Return ONLY a JSON object with:
                    1. "description": A high-quality, professional, and engaging summary in English.
                    2. "genres": A list of relevant genre tags (e.g., ["Action", "Psychological"]).
                    3. "tags": A list of specific content tags (e.g., ["Time Travel", "Gore", "Romance"]).

                    JSON format:
                    {"description": "...", "genres": ["...", "..."], "tags": ["...", "..."]}
                """.trimIndent()

                val text = sendContext(
                    RemoteAiPrompt(
                        prompt,
                        mapOf(RemoteAiContext.SERIES_DETAILS to "Series: $title\nDescription: $currentDescription"),
                        required = setOf(RemoteAiContext.SERIES_DETAILS),
                        display = RemoteAiPrompt.Display(
                            localizedPreviewString(
                                MR.strings.shinku_ai_preview_metadata_instruction,
                                "You are a manga librarian. Enrich the metadata based on the supplied title and description. Return only a JSON object containing description, genres, and tags.",
                            ),
                            mapOf(
                                RemoteAiContext.SERIES_DETAILS to seriesPreviewDetails(title, currentDescription),
                            ),
                        ),
                    ),
                    apiKey, model, authorize,
                )
                val start = text.indexOf("{")
                val end = text.lastIndexOf("}") + 1
                if (start != -1 && end > start) {
                    val jsonStr = text.substring(start, end)
                    json.decodeFromString<EnrichedMetadata>(jsonStr)
                } else {
                    null
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
        }
    }

    internal suspend fun getForYouRecommendations(
        historyTitles: List<String>,
        topGenres: List<String>,
        apiKey: String,
        model: String,
        authorize: AuthorizeAiContext,
    ): List<String> {
        val sections = buildMap {
            if (historyTitles.isNotEmpty()) put(RemoteAiContext.READING_HISTORY, "Recent titles: ${historyTitles.joinToString(", ")}")
            if (topGenres.isNotEmpty()) put(RemoteAiContext.GENRE_PREFERENCES, "Favorite genres: ${topGenres.joinToString(", ")}")
        }
        val previewSections = buildMap {
            if (historyTitles.isNotEmpty()) {
                put(
                    RemoteAiContext.READING_HISTORY,
                    localizedPreviewString(
                        MR.strings.shinku_ai_preview_recent_titles,
                        "Recent titles: %1\$s",
                        historyTitles.joinToString(", "),
                    ),
                )
            }
            if (topGenres.isNotEmpty()) {
                put(
                    RemoteAiContext.GENRE_PREFERENCES,
                    localizedPreviewString(
                        MR.strings.shinku_ai_preview_favorite_genres,
                        "Favorite genres: %1\$s",
                        topGenres.joinToString(", "),
                    ),
                )
            }
        }
        val instruction = "Suggest up to 10 real manga titles using the supplied preferences. Return only a JSON array of titles."
        val prompt = RemoteAiPrompt(
            instruction,
            sections,
            display = RemoteAiPrompt.Display(
                localizedPreviewString(MR.strings.shinku_ai_preview_recommend_instruction, instruction),
                previewSections,
            ),
        )

        return withIOContext { parseTitles(sendContext(prompt, apiKey, model, authorize)) }
    }

    internal suspend fun getChapterRecap(
        title: String,
        chapterNames: List<String>,
        apiKey: String,
        model: String,
        synopsis: String? = null,
        author: String? = null,
        genres: List<String>? = null,
        originalTitle: String? = null,
        authorize: AuthorizeAiContext,
    ): String {
        val cleanTitle = cleanMangaTitle(title)
        val cacheKey = "${cleanTitle.trim()}::${chapterNames.joinToString(",")}::${author.orEmpty()}::${synopsis?.hashCode() ?: 0}"
        recapCache[cacheKey]?.let { return it }

        val seriesDetails = buildString {
            appendLine("Series Title: \"$cleanTitle\"")
            if (!originalTitle.isNullOrBlank() && originalTitle != cleanTitle && originalTitle != title) {
                appendLine("Alternative / Original Title: \"$originalTitle\"")
            }
            if (!author.isNullOrBlank()) {
                appendLine("Author / Creator: $author")
            }
            if (!genres.isNullOrEmpty()) {
                appendLine("Genres: ${genres.joinToString(", ")}")
            }
            if (!synopsis.isNullOrBlank()) {
                appendLine("Official Synopsis / Premise: ${synopsis.trim().take(1000)}")
            }
        }
        val sections = mapOf(
            RemoteAiContext.SERIES_DETAILS to seriesDetails,
            RemoteAiContext.READING_HISTORY to "Read chapters: ${chapterNames.joinToString(", ")}",
        )
        val previewSeriesDetails = buildString {
            appendLine(
                localizedPreviewString(MR.strings.shinku_ai_preview_series_title, "Series Title: \"%1\$s\"", cleanTitle),
            )
            if (!originalTitle.isNullOrBlank() && originalTitle != cleanTitle && originalTitle != title) {
                appendLine(
                    localizedPreviewString(
                        MR.strings.shinku_ai_preview_original_title,
                        "Alternative / Original Title: \"%1\$s\"",
                        originalTitle,
                    ),
                )
            }
            if (!author.isNullOrBlank()) {
                appendLine(localizedPreviewString(MR.strings.shinku_ai_preview_author, "Author / Creator: %1\$s", author))
            }
            if (!genres.isNullOrEmpty()) {
                appendLine(
                    localizedPreviewString(MR.strings.shinku_ai_preview_genres, "Genres: %1\$s", genres.joinToString(", ")),
                )
            }
            if (!synopsis.isNullOrBlank()) {
                appendLine(
                    localizedPreviewString(
                        MR.strings.shinku_ai_preview_official_synopsis,
                        "Official Synopsis / Premise: %1\$s",
                        synopsis.trim().take(1000),
                    ),
                )
            }
        }.trimEnd()
        val previewSections = mapOf(
            RemoteAiContext.SERIES_DETAILS to previewSeriesDetails,
            RemoteAiContext.READING_HISTORY to localizedPreviewString(
                MR.strings.shinku_ai_preview_read_chapters,
                "Read chapters: %1\$s",
                chapterNames.joinToString(", "),
            ),
        )
        val instruction = "Summarize the specified series up to the supplied read chapters in under three English paragraphs. " +
            "Avoid later spoilers. If you cannot identify the series or the chapters, say so."
        val prompt = RemoteAiPrompt(
            instruction,
            sections,
            required = sections.keys,
            display = RemoteAiPrompt.Display(
                localizedPreviewString(MR.strings.shinku_ai_preview_recap_instruction, instruction),
                previewSections,
            ),
        )
        val result = sendContext(prompt, apiKey, model, authorize)
        if (!result.startsWith("Error:")) {
            recapCache[cacheKey] = result
        }
        return result
    }

    @kotlinx.serialization.Serializable
    data class EnrichedMetadata(
        val description: String,
        val genres: List<String>,
        val tags: List<String> = emptyList(),
    )

    suspend fun searchByImage(base64Image: String, apiKey: String, model: String): List<String> = withIOContext {
        try {
            val response = com.shinku.reader.domain.ai.GeminiApi(networkHelper.client).generateImageText(
                "Identify the manga in this image. Return ONLY a JSON array of up to 5 real manga titles that match this image or its style.",
                base64Image, apiKey, model,
            )
            parseTitles(response.text)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
    }

    private suspend fun callGeminiForText(prompt: String, apiKey: String, model: String): String = withIOContext {
        val activeEngine = aiEngineRegistry.getActiveEngine()
        if (activeEngine.id == "openai_compatible" && activeEngine.isAvailable) {
            val result = activeEngine.generateText(prompt)
            if (result.isSuccess) return@withIOContext result.getOrThrow()
            if (apiKey.isBlank()) return@withIOContext "Error: ${result.exceptionOrNull()?.message ?: "Unknown error"}"
        }
        try {
            com.shinku.reader.domain.ai.GeminiApi(networkHelper.client).generateText(prompt, apiKey, model).text
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            "Error: ${e.message ?: "Gemini request failed"}"
        }
    }

    private fun callGemini(query: String, apiKey: String, model: String): List<String> {
        val prompt = """
            You are a manga discovery expert. Based on the following user description, provide a list of up to 10 real manga titles that match the "vibe".
            User Description: "$query"
            Return ONLY a JSON array of strings containing the titles. No extra text.
            Example: ["Title 1", "Title 2"]
        """.trimIndent()
        val activeEngine = aiEngineRegistry.getActiveEngine()
        if (activeEngine.id == "openai_compatible" && activeEngine.isAvailable) {
            val result = kotlinx.coroutines.runBlocking { activeEngine.generateTitles(prompt) }
            if (result.isSuccess && result.getOrThrow().isNotEmpty()) return result.getOrThrow()
        }
        return try {
            parseTitles(com.shinku.reader.domain.ai.GeminiApi(networkHelper.client).generateText(prompt, apiKey, model).text)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun parseTitles(text: String): List<String> {
        val start = text.indexOf('[')
        val end = text.lastIndexOf(']') + 1
        return if (start >= 0 && end > start) json.decodeFromString<List<String>>(text.substring(start, end)) else emptyList()
    }

    private fun seriesPreviewDetails(title: String, description: String): String = buildString {
        appendLine(localizedPreviewString(MR.strings.shinku_ai_preview_series, "Series: %1\$s", title))
        if (description.isNotBlank()) {
            appendLine(
                localizedPreviewString(MR.strings.shinku_ai_preview_description, "Description: %1\$s", description),
            )
        }
    }.trimEnd()
}
