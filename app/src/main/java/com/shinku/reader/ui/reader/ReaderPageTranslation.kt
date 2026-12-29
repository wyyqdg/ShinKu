package com.shinku.reader.ui.reader

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal data class TranslationPageId(val chapterId: Long, val pageIndex: Int)

internal data class TranslationPageAttempt(val page: TranslationPageId, val image: String, val profile: String)

internal class ReaderPageTranslation(private val elapsedMillis: () -> Long = { System.nanoTime() / 1_000_000L }) {
    private class Entry {
        val mutex = Mutex()
        var users = 0
    }

    private val entries = mutableMapOf<TranslationPageId, Entry>()
    private val retryAfter = mutableMapOf<TranslationPageAttempt, Long>()

    @Synchronized
    fun isRetryPending(attempt: TranslationPageAttempt): Boolean = retryAfter[attempt]?.let { elapsedMillis() < it } == true

    @Synchronized
    fun recordAttempt(attempt: TranslationPageAttempt, complete: Boolean) {
        val now = elapsedMillis()
        retryAfter.entries.removeAll { it.key.page == attempt.page || it.value <= now }
        if (!complete) retryAfter[attempt] = now + 10_000L
    }

    @Synchronized
    fun clearRetryDelays(chapterId: Long? = null) {
        retryAfter.keys.removeAll { chapterId == null || it.page.chapterId == chapterId }
    }

    suspend fun <Result> onPage(page: TranslationPageId, block: suspend () -> Result): Result {
        val entry = synchronized(entries) {
            entries.getOrPut(page) { Entry() }.also { it.users++ }
        }
        try {
            return entry.mutex.withLock { block() }
        } finally {
            synchronized(entries) {
                if (--entry.users == 0) entries.remove(page)
            }
        }
    }
}

internal enum class ReaderTranslationRoute {
    LOCAL,
    AUTOMATIC,
    CLOUD,
    CACHE_ONLY,
}

internal fun readerTranslationRoute(
    engine: String,
    providerAvailable: Boolean,
    consentRequired: Boolean,
    interactive: Boolean,
): ReaderTranslationRoute {
    if (engine == "mlkit" || engine == "aicore") return ReaderTranslationRoute.LOCAL
    val cloudOnly = engine == "cloud" || engine == "gemini_cloud"
    if (!providerAvailable || (!interactive && consentRequired)) {
        return if (cloudOnly) ReaderTranslationRoute.CACHE_ONLY else ReaderTranslationRoute.LOCAL
    }
    return if (cloudOnly) ReaderTranslationRoute.CLOUD else ReaderTranslationRoute.AUTOMATIC
}
