package com.shinku.reader.ui.reader

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal data class TranslationPageId(val chapterId: Long, val pageIndex: Int)

internal class ReaderPageTranslation {
    private class Entry {
        val mutex = Mutex()
        var users = 0
    }

    private val entries = mutableMapOf<TranslationPageId, Entry>()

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
