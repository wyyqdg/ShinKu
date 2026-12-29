package com.shinku.reader.ui.reader

import android.graphics.Rect
import com.shinku.reader.data.cache.TranslationRevision
import com.shinku.reader.domain.source.interactor.OcrWatermarkFilter
import com.shinku.reader.domain.source.interactor.TranslationGlossary
import com.shinku.reader.domain.source.interactor.cleanTranslation
import com.shinku.reader.domain.source.interactor.isUsableTranslation
import com.shinku.reader.ui.reader.model.TranslatedBlock
import com.shinku.reader.ui.reader.model.TranslationCache
import com.shinku.reader.ui.reader.viewer.OverlayBox

private const val RECOGNITION_VERSION = 1

internal fun TranslatedBlock.cleanedForDisplay(glossary: TranslationGlossary): TranslatedBlock? {
    val original = OcrWatermarkFilter.cleanText(originalText)
    val translation = glossary.cleanTranslation(original, translatedText)
    if (original.isEmpty() || translation.isEmpty()) return null
    if (original == originalText && translation == translatedText) return this
    return copy(originalText = original, translatedText = translation, bubbleRect = boundingBox ?: bubbleRect)
}

private fun Rect.normalized(width: Int, height: Int): OverlayBox? {
    if (width <= 0 || height <= 0 || isEmpty) return null
    return OverlayBox(left.toFloat() / width, top.toFloat() / height, right.toFloat() / width, bottom.toFloat() / height)
}

private fun TranslatedBlock.normalizedTextBox() = (boundingBox ?: bubbleRect)?.normalized(sourceWidth, sourceHeight)

private fun String.sameDialogue(other: String): Boolean = this == other ||
    filterNot(Char::isWhitespace).equals(other.filterNot(Char::isWhitespace), ignoreCase = true)

internal fun mergeTranslationAreas(pageBlocks: List<TranslatedBlock>, areas: List<TranslatedBlock>): List<TranslatedBlock> {
    if (areas.isEmpty()) return pageBlocks
    val merged = pageBlocks.toMutableList()
    for (area in areas) {
        val region = area.normalizedTextBox() ?: continue
        merged.removeAll { block ->
            val existing = block.normalizedTextBox() ?: return@removeAll false
            val sameDialogue = block.originalText.sameDialogue(area.originalText)
            existing.replacedBy(region, sameDialogue)
        }
        merged.add(area)
    }
    return merged
}

internal data class SavedReaderTranslation(
    val key: String,
    val blocks: List<TranslatedBlock>,
    val areas: List<TranslatedBlock>,
    val complete: Boolean,
    val preview: List<TranslatedBlock> = emptyList(),
    val revision: TranslationRevision = TranslationRevision(),
) {
    private val reusable = mergeTranslationAreas(blocks, areas)
    val display = if (preview.isEmpty()) reusable else mergeTranslationAreas(preview, reusable)

    fun find(text: String, rect: Rect?, width: Int, height: Int): TranslatedBlock? {
        val region = rect?.normalized(width, height) ?: return null
        return reusable.firstOrNull { block ->
            block.originalText.sameDialogue(text) && (block.normalizedTextBox()?.overlap(region) ?: 0f) >= 0.75f
        }
    }
}

internal class ReaderTranslationCache(
    private val chapterId: Long,
    private val pageIndex: Int,
    private val identity: String,
    private val keys: List<String>,
    private val target: String,
    private val glossary: TranslationGlossary,
    private val localAlternative: String? = null,
    private val mixedKey: String? = null,
    private val sourceLanguage: String = "Auto-Detect",
) {
    private fun usable(block: TranslatedBlock): TranslatedBlock? = block.cleanedForDisplay(glossary)?.takeIf {
        (it.boundingBox ?: it.bubbleRect)?.isEmpty == false && isUsableTranslation(it.originalText, it.translatedText, target, glossary, sourceLanguage)
    }

    fun read(): SavedReaderTranslation? {
        val pages = keys.mapNotNull { key ->
            val snapshot = TranslationCache.getSnapshot(chapterId, pageIndex, key, identity) ?: return@mapNotNull null
            val blocks = snapshot.blocks.mapNotNull(::usable)
            val preview = snapshot.preview.mapNotNull(::usable)
            if (blocks.isEmpty() && preview.isEmpty()) return@mapNotNull null
            val complete = snapshot.complete && blocks.isNotEmpty() && blocks == snapshot.blocks &&
                snapshot.revision.recognitionVersion == RECOGNITION_VERSION
            SavedReaderTranslation(key, blocks, emptyList(), complete, preview, snapshot.revision)
        }
        val selected = pages.filterNot { it.key == localAlternative }.maxByOrNull { it.revision.number } ?: pages.firstOrNull()
        val cutoff = selected?.revision?.supersededAreas ?: -1L
        val areas = keys.asReversed().mapNotNull { key ->
            val snapshot = TranslationCache.getSnapshot(chapterId, pageIndex, key + "areas", identity) ?: return@mapNotNull null
            if (snapshot.revision.number <= cutoff) return@mapNotNull null
            val blocks = snapshot.blocks.mapNotNull(::usable)
            if (blocks.isEmpty()) return@mapNotNull null
            Triple(key, blocks, snapshot.revision.number)
        }.sortedBy { it.third }
        val latest = maxOf(selected?.revision?.number ?: 0L, areas.lastOrNull()?.third ?: 0L)
        val key = selected?.key ?: areas.lastOrNull()?.first ?: return null
        val displayKey = mixedKey?.takeIf { areas.any { area -> area.first != key } } ?: key
        return SavedReaderTranslation(
            displayKey, selected?.blocks.orEmpty(), areas.flatMap { it.second }, selected?.complete == true,
            selected?.preview.orEmpty(), TranslationRevision(latest, cutoff, selected?.revision?.recognitionVersion ?: 0),
        )
    }

    private fun nextRevision(saved: SavedReaderTranslation?, refresh: Boolean = false): TranslationRevision {
        val previous = saved?.revision ?: TranslationRevision()
        val number = maxOf(System.currentTimeMillis(), previous.number + 1)
        return TranslationRevision(number, if (refresh) number else previous.supersededAreas, RECOGNITION_VERSION)
    }

    suspend fun writePage(
        key: String,
        blocks: List<TranslatedBlock>,
        complete: Boolean,
        saved: SavedReaderTranslation?,
        refresh: Boolean = false,
    ): SavedReaderTranslation {
        require(blocks.isNotEmpty() && key in keys)
        val retained = if (refresh || saved == null) {
            blocks
        } else {
            saved.blocks.filterNot { old ->
                val box = old.normalizedTextBox() ?: return@filterNot true
                blocks.any { fresh ->
                    val region = fresh.normalizedTextBox() ?: return@any false
                    box.replacedBy(region, old.originalText.sameDialogue(fresh.originalText))
                }
            } + blocks
        }
        val preview = if (complete || saved == null) {
            emptyList()
        } else {
            mergeTranslationAreas(saved.display, retained).filterNot { it in retained }
        }
        val revision = nextRevision(saved, refresh)
        TranslationCache.put(chapterId, pageIndex, key, retained, identity, complete, preview, revision)
        val areas = if (refresh) emptyList() else saved?.areas.orEmpty()
        return SavedReaderTranslation(key, retained, areas, complete, preview, revision)
    }

    suspend fun writeAreas(key: String, blocks: List<TranslatedBlock>) {
        require(key in keys)
        val areaKey = key + "areas"
        val saved = read()
        val previous = TranslationCache.getSnapshot(chapterId, pageIndex, areaKey, identity)
        val revision = nextRevision(saved)
        val existing = previous?.takeIf { it.revision.number > revision.supersededAreas }?.blocks.orEmpty()
        TranslationCache.put(chapterId, pageIndex, areaKey, mergeTranslationAreas(existing, blocks), identity, revision = revision)
    }
}
