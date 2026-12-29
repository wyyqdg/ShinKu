package com.shinku.reader.ui.reader.model

import com.shinku.reader.data.cache.CachedTranslationPage
import com.shinku.reader.data.cache.TranslationDiskCache
import com.shinku.reader.data.cache.TranslationRevision
import eu.kanade.tachiyomi.source.model.Page
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.InputStream

open class ReaderPage(
    index: Int,
    url: String = "",
    imageUrl: String? = null,
    // SY -->
    /** Value to check if this page is used to as if it was too wide */
    var shiftedPage: Boolean = false,
    /** Value to check if a page is can be doubled up, but can't because the next page is too wide */
    var isolatedPage: Boolean = false,
    // SY <--
    var stream: (() -> InputStream)? = null,

) : Page(index, url, imageUrl, null), ReaderItem {

    open lateinit var chapter: ReaderChapter

    /** Value to check if a page is too wide to be doubled up */
    var fullPage: Boolean = false
        set(value) {
            field = value
            if (value) shiftedPage = false
        }

    // Translation Overlay Data
    var translationLanguage: String? = null
    var translationCacheKey: String? = null
    var translationSourceIdentity: String? = null
    internal var translationStream: (() -> InputStream)? = null
    var translationBlocks: List<TranslatedBlock>? = null
    var translationComplete: Boolean = false
    var translationStatus: PageTranslationStatus = PageTranslationStatus.IDLE
    var showTranslation: Boolean = false
    var suppressTranslationOverlay: Boolean = false
}

enum class PageTranslationStatus {
    IDLE,
    WORKING,
    CACHED,
    CLOUD,
    LOCAL,
    FALLBACK,
    PARTIAL,
    NO_TEXT,
    NEEDS_CONSENT,
    NOT_CONFIGURED,
    FAILED,
}

data class TranslatedBlock(
    val originalText: String,
    val translatedText: String,
    val boundingBox: android.graphics.Rect?,
    val bubbleRect: android.graphics.Rect? = null,
    val sourceWidth: Int = 0,
    val sourceHeight: Int = 0,
    val bgColor: Int,
    val textColor: Int,
)

val ReaderPage.translationOwner: ReaderPage
    get() = (this as? InsertPage)?.parent ?: this

fun ReaderPage.samePage(other: ReaderPage): Boolean =
    this === other || (index == other.index && (chapter === other.chapter || (chapter.chapter.id != null && chapter.chapter.id == other.chapter.chapter.id)))

object TranslationCache {
    private val memCache = android.util.LruCache<String, CachedTranslationPage>(128)

    fun get(chapterId: Long, pageIndex: Int, targetLanguage: String, sourceIdentity: String? = null): List<TranslatedBlock>? =
        getSnapshot(chapterId, pageIndex, targetLanguage, sourceIdentity)?.blocks

    @Synchronized
    internal fun getSnapshot(chapterId: Long, pageIndex: Int, targetLanguage: String, sourceIdentity: String?): CachedTranslationPage? {
        val key = cacheKey(chapterId, pageIndex, targetLanguage, sourceIdentity)
        return memCache.get(key) ?: TranslationDiskCache.getSnapshot(chapterId, pageIndex, targetLanguage, sourceIdentity)?.also {
            memCache.put(key, it)
        }
    }

    suspend fun put(
        chapterId: Long,
        pageIndex: Int,
        targetLanguage: String,
        blocks: List<TranslatedBlock>,
        sourceIdentity: String? = null,
        complete: Boolean = false,
        preview: List<TranslatedBlock> = emptyList(),
        revision: TranslationRevision = TranslationRevision(),
    ) {
        if (blocks.isEmpty()) return
        val context = currentCoroutineContext()
        synchronized(this) {
            context.ensureActive()
            val key = cacheKey(chapterId, pageIndex, targetLanguage, sourceIdentity)
            memCache.put(key, CachedTranslationPage(blocks, complete, preview, revision))
            TranslationDiskCache.putPage(chapterId, pageIndex, targetLanguage, blocks, sourceIdentity, complete, preview, revision)
        }
    }

    private fun cacheKey(chapterId: Long, pageIndex: Int, language: String, sourceIdentity: String?): String {
        val key = "${chapterId}_${pageIndex}_$language"
        return if (sourceIdentity == null) key else "$key:$sourceIdentity"
    }

    @Synchronized
    fun removePage(chapterId: Long, pageIndex: Int, targetLanguage: String) {
        val key = "${chapterId}_${pageIndex}_$targetLanguage"
        com.shinku.reader.data.cache.TranslationDiskCache.removePage(chapterId, pageIndex, targetLanguage)
        memCache.snapshot().keys.filter { it == key || it.startsWith("$key:") }.forEach(memCache::remove)
    }

    @Synchronized
    fun getChapter(chapterId: Long, targetLanguage: String): Map<Int, List<TranslatedBlock>>? {
        val diskChapter = com.shinku.reader.data.cache.TranslationDiskCache.getChapter(chapterId, targetLanguage)
        diskChapter?.forEach { (index, blocks) ->
            memCache.put("${chapterId}_${index}_$targetLanguage", CachedTranslationPage(blocks, complete = false))
        }
        return diskChapter
    }

    @Synchronized
    fun saveChapter(chapterId: Long, targetLanguage: String, pages: Map<Int, List<TranslatedBlock>>) {
        pages.forEach { (index, blocks) ->
            memCache.put("${chapterId}_${index}_$targetLanguage", CachedTranslationPage(blocks, complete = false))
        }
        com.shinku.reader.data.cache.TranslationDiskCache.saveChapter(chapterId, targetLanguage, pages)
    }

    fun hasChapter(chapterId: Long, targetLanguage: String): Boolean {
        return com.shinku.reader.data.cache.TranslationDiskCache.hasChapterTranslation(chapterId, targetLanguage)
    }

    @Synchronized
    fun clearChapter(chapterId: Long) {
        com.shinku.reader.data.cache.TranslationDiskCache.clearChapter(chapterId)
        memCache.evictAll()
    }

    @Synchronized
    fun clear() {
        memCache.evictAll()
        com.shinku.reader.data.cache.TranslationDiskCache.clearAll()
    }
}
