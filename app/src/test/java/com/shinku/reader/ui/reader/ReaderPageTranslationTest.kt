package com.shinku.reader.ui.reader

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ReaderPageTranslationTest {
    private val requests = ReaderPageTranslation()
    private val page = TranslationPageId(32, 0)

    @Test
    fun `concurrent live and batch requests recheck the same cached page`() = runTest {
        var networkCalls = 0
        var cache: String? = null
        val pending = List(5) {
            async {
                requests.onPage(page) {
                    cache ?: run {
                        networkCalls++
                        delay(10)
                        "translated".also { cache = it }
                    }
                }
            }
        }
        assertEquals(List(5) { "translated" }, pending.awaitAll())
        assertEquals(1, networkCalls)
    }

    @Test
    fun `cancellation releases a page without blocking the same index of another chapter`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val owner = async(start = CoroutineStart.UNDISPATCHED) { requests.onPage(page) { gate.await() } }
        val waiter = async(start = CoroutineStart.UNDISPATCHED) { requests.onPage(page) { error("cancelled waiter ran") } }
        waiter.cancelAndJoin()
        assertEquals(7, requests.onPage(page.copy(chapterId = 33)) { 7 })
        owner.cancelAndJoin()
        assertEquals(8, requests.onPage(page) { 8 })
    }

    @Test
    fun `consent applies to automatic network requests but not to reading their cache`() {
        assertEquals(ReaderTranslationRoute.AUTOMATIC, readerTranslationRoute("auto", true, false, false))
        assertEquals(ReaderTranslationRoute.AUTOMATIC, readerTranslationRoute("auto", true, true, true))
        assertEquals(ReaderTranslationRoute.LOCAL, readerTranslationRoute("auto", true, true, false))
        assertEquals(ReaderTranslationRoute.LOCAL, readerTranslationRoute("auto", false, false, true))
        for (engine in listOf("cloud", "gemini_cloud")) {
            assertEquals(ReaderTranslationRoute.CACHE_ONLY, readerTranslationRoute(engine, true, true, false))
            assertEquals(ReaderTranslationRoute.CACHE_ONLY, readerTranslationRoute(engine, false, false, true))
            assertEquals(ReaderTranslationRoute.CLOUD, readerTranslationRoute(engine, true, false, false))
            assertEquals(ReaderTranslationRoute.CLOUD, readerTranslationRoute(engine, true, true, true))
        }
        for (engine in listOf("mlkit", "aicore")) {
            assertEquals(ReaderTranslationRoute.LOCAL, readerTranslationRoute(engine, true, false, true))
        }
    }
}
