package com.shinku.reader.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.shinku.reader.core.common.preference.Preference
import com.shinku.reader.data.cache.TranslationDiskCache
import com.shinku.reader.data.database.models.ChapterImpl
import com.shinku.reader.domain.ai.CustomAiProvider
import com.shinku.reader.domain.source.interactor.TranslationGlossary
import com.shinku.reader.exh.source.ShinKuPreferences
import com.shinku.reader.ui.reader.ReaderTranslationCache
import com.shinku.reader.ui.reader.ReaderViewModel
import com.shinku.reader.ui.reader.model.ReaderChapter
import com.shinku.reader.ui.reader.model.ReaderPage
import com.shinku.reader.ui.reader.model.TranslatedBlock
import com.shinku.reader.ui.reader.model.TranslationCache
import com.shinku.reader.ui.reader.model.ViewerChapters
import eu.kanade.tachiyomi.source.model.Page
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext
import org.koin.core.parameter.parametersOf
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

@RunWith(AndroidJUnit4::class)
class ReaderTranslationFlowTest {
    @Test
    fun partialAndAreaCacheShareOnlyMatchingDialogueAndKeepFailedRefreshesRetryable() = runBlocking {
        val chapterId = System.nanoTime()
        val keys = listOf("cloud", "fallback", "local")
        fun cache(identity: String) = ReaderTranslationCache(
            chapterId, 0, identity, keys, "Chinese", TranslationGlossary(),
            localAlternative = "local",
            mixedKey = "fallback",
        )
        val current = cache("image")
        val first = TranslatedBlock("Hello!", "你好！", Rect(10, 10, 40, 30), null, 100, 100, Color.WHITE, Color.BLACK)
        val second = first.copy(originalText = "Bye!", translatedText = "再见！", boundingBox = Rect(50, 60, 80, 80))
        try {
            current.writeAreas("cloud", listOf(first))
            val area = checkNotNull(current.read())
            assertFalse(area.complete)
            assertEquals(first, area.find("HELLO!", Rect(20, 20, 80, 60), 200, 200))
            assertNull(area.find("Hello!", second.boundingBox, 100, 100))
            assertNull(area.find("Bye!", first.boundingBox, 100, 100))
            assertNull(cache("changed").read())
            current.writePage("local", listOf(second), complete = false, saved = area)
            val partial = checkNotNull(current.read())
            assertFalse(partial.complete)
            assertEquals("fallback", partial.key)
            assertEquals(2, partial.display.size)
            assertEquals(second, partial.find("Bye!", second.boundingBox, 100, 100))
            current.writePage("cloud", listOf(first, second), complete = true, saved = partial)
            val full = checkNotNull(current.read())
            assertTrue(full.complete)
            assertEquals("cloud", full.key)
            assertEquals(2, full.display.size)
            current.writePage("fallback", listOf(first), complete = false, saved = full, refresh = true)
            val retry = checkNotNull(current.read())
            assertEquals("fallback", retry.key)
            assertFalse(retry.complete)
            assertEquals(2, retry.display.size)
            assertNull(retry.find("Bye!", second.boundingBox, 100, 100))
            assertEquals(2, TranslationCache.get(chapterId, 0, "cloud", "image")?.size)
            assertEquals(listOf(second), TranslationCache.get(chapterId, 0, "local", "image"))
            val replacement = second.copy(translatedText = "再会！")
            current.writePage("fallback", listOf(first, replacement), complete = true, saved = retry)
            val refreshed = checkNotNull(current.read())
            assertTrue(refreshed.complete)
            assertTrue(refreshed.preview.isEmpty())
            assertEquals(replacement, refreshed.find("Bye!", second.boundingBox, 100, 100))
            val newFirst = first.copy(translatedText = "久等了！")
            current.writeAreas("fallback", listOf(first))
            val withArea = checkNotNull(current.read())
            current.writePage("fallback", listOf(replacement), complete = false, saved = withArea, refresh = true)
            val previewOnly = checkNotNull(current.read())
            assertNull(previewOnly.find("Hello!", first.boundingBox, 100, 100))
            assertTrue(first in previewOnly.display)
            current.writePage("fallback", listOf(newFirst, replacement), complete = true, saved = previewOnly)
            assertEquals(listOf(newFirst, replacement), current.read()?.display)
            current.writeAreas("fallback", listOf(second))
            assertEquals(listOf(newFirst, second), current.read()?.display)
            val cloudOnly = ReaderTranslationCache(chapterId, 0, "image", listOf("cloud"), "Chinese", TranslationGlossary())
            assertEquals(2, cloudOnly.read()?.display?.size)
            assertTrue(cloudOnly.read()?.complete == true)
        } finally {
            TranslationCache.clearChapter(chapterId)
        }
    }

    @Test
    fun liveBatchAndNextChapterUseTheChosenProviderAndOnlyRequestMissingDialogue() = withReader { reader, preferences, fixture, base ->
        fixture.simulateIncompleteTranslation = true
        val current = chapter(base, listOf("PREVIOUS STORY"), listOf("OPEN THE DOOR", "WAIT FOR ME"), listOf("NEXT STORY"))
        val upcoming = chapter(base + 1, listOf("ANOTHER CHAPTER"))
        val page = checkNotNull(current.pages)[1]
        val nextPage = checkNotNull(upcoming.pages).first()
        withContext(Dispatchers.Main) {
            reader.showPage(current, upcoming, page)
            reader.setReaderForeground(true)
            reader.onTranslation()
        }
        waitFor(reader) { it.dialog == null && page.translationBlocks?.size == 1 }
        assertFalse(page.translationComplete)
        assertTrue(page.showTranslation)
        assertEquals(2, fixture.requests.size)
        val initial = fixture.requests.first()
        assertTrue(initial.contains("PREVIOUS STORY") && initial.contains("NEXT STORY"))
        assertFalse(initial.contains("ANOTHER CHAPTER"))
        assertEquals(2, fixture.dialogues.first().length())
        assertEquals(1, fixture.dialogues[1].length())
        withContext(Dispatchers.Main) {
            reader.toggleTranslation()
            assertFalse(page.showTranslation)
            reader.toggleTranslation()
            reader.onPageReady(page)
        }
        waitFor(reader) { page.translationComplete && page.showTranslation }
        assertEquals(2, page.translationBlocks?.size)
        assertEquals(3, fixture.requests.size)
        assertEquals(fixture.dialogues[1].toString(), fixture.dialogues[2].toString())
        withContext(Dispatchers.Main) {
            reader.startBatchChapterTranslation()
            reader.toggleTranslation()
        }
        waitFor(reader) { it.batchTranslationProgress == null && current.pages.orEmpty().all(ReaderPage::translationComplete) }
        assertTrue(current.pages.orEmpty().none(ReaderPage::showTranslation))
        assertFalse(preferences.liveTranslation().get())
        assertEquals(5, fixture.requests.size)
        withContext(Dispatchers.Main) {
            reader.toggleTranslation()
            assertTrue(current.pages.orEmpty().all(ReaderPage::showTranslation))
            reader.startBatchChapterTranslation(upcoming, background = true)
        }
        assertTrue(fixture.nextStarted.await(40, TimeUnit.SECONDS))
        withContext(Dispatchers.Main) {
            reader.showPage(upcoming, null, nextPage)
            reader.onPageReady(nextPage)
            reader.startBatchChapterTranslation()
            reader.onTranslation()
        }
        fixture.finishNext.countDown()
        waitFor(reader) { nextPage.showTranslation && nextPage.translationComplete && it.preTranslateProgress == null && it.dialog == null }
        assertEquals(6, fixture.requests.size)
        assertTrue(fixture.models.all { it == "auto" })
        withContext(Dispatchers.Main) {
            nextPage.translationBlocks = null
            nextPage.translationComplete = false
            nextPage.showTranslation = false
            preferences.translationConsentRequired().set(true)
            reader.onPageReady(nextPage)
        }
        waitFor(reader) { nextPage.showTranslation && nextPage.translationComplete }
        assertEquals(6, fixture.requests.size)
        assertNull(reader.state.value.dialog)
    }

    @Test
    fun automaticLiveTranslationUsesContextOnlyWhenEnabledAndRestoresCompatiblePages() = withReader { reader, preferences, fixture, base ->
        val chapter = chapter(
            base,
            listOf("DISTANT EARLIER"),
            listOf("BEFORE THIS"),
            listOf("THIS LINE"),
            listOf("AFTER THIS"),
            listOf("DISTANT LATER"),
        )
        val page = checkNotNull(chapter.pages)[2]
        withContext(Dispatchers.Main) {
            preferences.translationEngine().set("auto")
            preferences.contextAwareTranslation().set(false)
            reader.showPage(chapter, null, page)
            reader.setReaderForeground(true)
            reader.toggleTranslation()
        }
        waitFor(reader) { page.showTranslation && page.translationComplete }
        val plainKey = checkNotNull(page.translationCacheKey)
        val identity = checkNotNull(page.translationSourceIdentity)
        assertTrue(TranslationDiskCache.getSnapshot(base, 2, plainKey, identity)?.complete == true)
        assertEquals(1, fixture.requests.size)
        assertFalse(fixture.requests.single().contains("BEFORE THIS") || fixture.requests.single().contains("AFTER THIS"))
        suspend fun changeContext(enabled: Boolean) {
            withContext(Dispatchers.Main) {
                reader.setReaderForeground(false)
                preferences.contextAwareTranslation().set(enabled)
                reader.setReaderForeground(true)
            }
            waitFor(reader) { page.translationComplete && page.showTranslation }
        }
        changeContext(true)
        val contextualKey = checkNotNull(page.translationCacheKey)
        assertTrue(contextualKey != plainKey)
        val contextual = fixture.requests.last()
        assertTrue("BEFORE THIS" in contextual && "AFTER THIS" in contextual && "THIS LINE" in contextual)
        assertFalse("DISTANT" in contextual)
        assertEquals(1, fixture.dialogues.last().length())
        assertTrue(TranslationDiskCache.getSnapshot(base, 2, contextualKey, identity)?.complete == true)
        changeContext(false)
        assertEquals(plainKey, page.translationCacheKey)
        changeContext(true)
        assertEquals(contextualKey, page.translationCacheKey)
        assertEquals(listOf("auto", "auto"), fixture.models.toList())
    }

    @Test
    fun areaAndPageFillOnlyEachOthersMissingDialogueAndUseTheSameSwitch() = withReader { reader, preferences, fixture, base ->
        val chapter = chapter(base, listOf("HELLO FRIEND", "WAIT FOR ME"))
        val page = checkNotNull(chapter.pages).first()
        val bitmap = checkNotNull(page.stream).invoke().use { checkNotNull(BitmapFactory.decodeStream(it)) }
        val selection = Rect(40, 40, 820, 355)
        try {
            withContext(Dispatchers.Main) {
                preferences.contextAwareTranslation().set(false)
                reader.showPage(chapter, null, page)
                reader.setReaderForeground(true)
                reader.translateArea(page, bitmap, selection, asOverlay = false)
            }
            waitFor(reader) { it.dialog is ReaderViewModel.Dialog.AreaTranslationResult }
            val result = reader.state.value.dialog as ReaderViewModel.Dialog.AreaTranslationResult
            assertEquals(1, result.areaBlocks.size)
            val bounds = checkNotNull(result.areaBlocks.single().boundingBox)
            assertTrue(selection.contains(bounds) && bounds.height() < selection.height() / 2)
            assertTrue(page.suppressTranslationOverlay)
            withContext(Dispatchers.Main) { reader.applyAreaTranslationAsOverlay(result) }
            waitFor(reader) { it.dialog == null && page.showTranslation && it.translationVisible }
            assertTrue(preferences.liveTranslation().get())
            assertFalse(page.translationComplete)
            assertFalse(page.suppressTranslationOverlay)
            assertEquals(1, fixture.requests.size)
            withContext(Dispatchers.Main) {
                reader.setReaderForeground(false)
                reader.setReaderForeground(true)
            }
            waitFor(reader) { page.showTranslation && page.translationComplete }
            assertEquals(2, page.translationBlocks?.size)
            assertEquals(2, fixture.requests.size)
            assertEquals(1, fixture.dialogues.last().length())
            assertTrue("WAIT FOR ME" in fixture.requests.last())
            assertFalse("HELLO FRIEND" in fixture.requests.last())
            withContext(Dispatchers.Main) { reader.translateArea(page, bitmap, selection) }
            waitFor(reader) { it.dialog == null && !page.suppressTranslationOverlay && page.translationComplete }
            assertEquals(2, fixture.requests.size)
            assertEquals(2, page.translationBlocks?.size)
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun chapterApprovalIsScopedToTheTaskAndDecliningSendsNothing() = withReader { reader, preferences, fixture, base ->
        val chapter = chapter(base, listOf("HELLO FRIEND"), listOf("ONE MORE PAGE"))
        withContext(Dispatchers.Main) {
            preferences.translationConsentRequired().set(true)
            preferences.contextAwareTranslation().set(false)
            reader.showPage(chapter, null, checkNotNull(chapter.pages).first())
            reader.setReaderForeground(true)
            reader.startBatchChapterTranslation()
        }
        waitFor(reader) { it.dialog is ReaderViewModel.Dialog.RemoteTranslationConsent }
        val decline = reader.state.value.dialog as ReaderViewModel.Dialog.RemoteTranslationConsent
        assertEquals(chapter.chapter.name, decline.chapterName)
        assertTrue(fixture.requests.isEmpty())
        withContext(Dispatchers.Main) { reader.answerRemoteTranslation(decline, null) }
        waitFor(reader) { it.dialog == null && it.batchTranslationProgress == null }
        assertTrue(fixture.requests.isEmpty())
        withContext(Dispatchers.Main) { reader.startBatchChapterTranslation() }
        waitFor(reader) { it.dialog is ReaderViewModel.Dialog.RemoteTranslationConsent }
        val approve = reader.state.value.dialog as ReaderViewModel.Dialog.RemoteTranslationConsent
        assertTrue(approve !== decline)
        assertTrue(fixture.requests.isEmpty())
        withContext(Dispatchers.Main) { reader.answerRemoteTranslation(approve, approve.prompt.categories) }
        waitFor(reader) { it.batchTranslationProgress == null && chapter.pages.orEmpty().all(ReaderPage::translationComplete) }
        assertEquals(2, fixture.requests.size)
        assertTrue(fixture.requests.none { "Story context" in it })
    }

    @Test
    fun changingModelBeforeTheFirstResultStopsTheOldBatchAndReloadsVisiblePages() = withReader { reader, preferences, fixture, base ->
        val chapter = chapter(base, listOf("ANOTHER CHAPTER"), listOf("STOP THIS REQUEST"))
        val page = checkNotNull(chapter.pages).first()
        withContext(Dispatchers.Main) {
            preferences.contextAwareTranslation().set(false)
            reader.showPage(chapter, null, page)
            reader.setReaderForeground(true)
            reader.startBatchChapterTranslation()
        }
        assertTrue(fixture.nextStarted.await(40, TimeUnit.SECONDS))
        withContext(Dispatchers.Main) {
            reader.setReaderForeground(false)
            val provider = preferences.customAiProviders().get().single()
            preferences.customAiProviders().set(listOf(provider.copy(model = "changed-model")))
            reader.setReaderForeground(true)
        }
        fixture.finishNext.countDown()
        waitFor(reader) { page.translationComplete && page.showTranslation && it.batchTranslationProgress == null }
        assertEquals(listOf("auto", "changed-model"), fixture.models.toList())
        assertTrue(fixture.requests.none { "STOP THIS REQUEST" in it })
        assertFalse(checkNotNull(chapter.pages).last().translationComplete)
    }

    private fun withReader(test: suspend (ReaderViewModel, ShinKuPreferences, TranslationServer, Long) -> Unit) = runBlocking {
        val preferences = GlobalContext.get().get<ShinKuPreferences>()
        val restore = mutableListOf<() -> Unit>()
        fun <Value> Preference<Value>.overrideWith(value: Value) {
            val setBefore = isSet()
            val original = get()
            restore.add { if (setBefore) set(original) else delete() }
            set(value)
        }
        val base = System.nanoTime()
        val fixture = TranslationServer()
        val custom = CustomAiProvider("readerfixture", baseUrl = fixture.url, model = "auto")
        try {
            preferences.customAiProviders().overrideWith(listOf(custom))
            preferences.aiEngineProvider().overrideWith(custom.providerKey)
            preferences.translationSourceLanguage().overrideWith("English")
            preferences.translationTargetLanguage().overrideWith("Chinese (Simplified)")
            preferences.liveTranslation().overrideWith(false)
            preferences.preTranslateNextChapter().overrideWith(true)
            preferences.contextAwareTranslation().overrideWith(true)
            preferences.translationConsentRequired().overrideWith(false)
            preferences.translationEngine().overrideWith("cloud")
            val reader = withContext(Dispatchers.Main) { GlobalContext.get().get<ReaderViewModel> { parametersOf(SavedStateHandle()) } }
            val events = launch { reader.eventFlow.collect() }
            try {
                test(reader, preferences, fixture, base)
            } finally {
                fixture.finishNext.countDown()
                withContext(Dispatchers.Main) { reader.viewModelScope.cancel() }
                events.cancelAndJoin()
            }
        } finally {
            fixture.close()
            restore.asReversed().forEach { it() }
            TranslationCache.clearChapter(base)
            TranslationCache.clearChapter(base + 1)
        }
    }

    private fun chapter(id: Long, vararg texts: List<String>): ReaderChapter {
        val chapter = ReaderChapter(
            ChapterImpl().apply {
                this.id = id
                name = "Fixture"
                url = "fixture-$id"
            },
        )
        chapter.state = ReaderChapter.State.Loaded(
            texts.mapIndexed { index, lines ->
                val bitmap = Bitmap.createBitmap(900, 1260, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bitmap)
                canvas.drawColor(Color.WHITE)
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 50f }
                lines.forEachIndexed { line, text -> canvas.drawText(text, 90f, 180f + line * 820f, paint) }
                val bytes = ByteArrayOutputStream().use { output ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)
                    output.toByteArray()
                }
                bitmap.recycle()
                ReaderPage(index, stream = { bytes.inputStream() }).also {
                    it.chapter = chapter
                    it.status = Page.State.Ready
                }
            },
        )
        return chapter
    }

    @Suppress("UNCHECKED_CAST")
    private fun ReaderViewModel.showPage(current: ReaderChapter, next: ReaderChapter?, page: ReaderPage) {
        val field = ReaderViewModel::class.java.getDeclaredField("mutableState").apply { isAccessible = true }
        val mutable = field.get(this) as MutableStateFlow<ReaderViewModel.State>
        mutable.value = mutable.value.copy(viewerChapters = ViewerChapters(current, null, next), activePage = page, currentPage = page.number)
    }

    private suspend fun waitFor(reader: ReaderViewModel, ready: (ReaderViewModel.State) -> Boolean) {
        withTimeout(45_000L) {
            while (true) {
                val state = withContext(Dispatchers.Main) { reader.state.value }
                check(state.dialog !is ReaderViewModel.Dialog.AiInsight) { "Unexpected result: ${state.dialog}" }
                if (ready(state)) return@withTimeout
                delay(50)
            }
        }
    }

    private class TranslationServer {
        @Volatile
        var simulateIncompleteTranslation = false
        val requests = CopyOnWriteArrayList<String>()
        val models = CopyOnWriteArrayList<String>()
        val dialogues = CopyOnWriteArrayList<JSONArray>()
        val nextStarted = CountDownLatch(1)
        val finishNext = CountDownLatch(1)
        private val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val url = "http://127.0.0.1:${server.localPort}/v1"
        private val listener = thread(isDaemon = true) {
            while (!server.isClosed) {
                val socket = try {
                    server.accept()
                } catch (_: SocketException) {
                    return@thread
                }
                socket.use {
                    it.soTimeout = 10_000
                    val reader = it.getInputStream().bufferedReader(Charsets.ISO_8859_1)
                    val path = reader.readLine()?.split(' ')?.get(1) ?: return@use
                    if (path != "/v1/chat/completions") return@use
                    val headers = generateSequence(reader::readLine).takeWhile(String::isNotEmpty).associate { header ->
                        header.substringBefore(':').lowercase() to header.substringAfter(':').trim()
                    }
                    val bytes = ByteArray(headers.getValue("content-length").toInt()) { reader.read().toByte() }
                    val body = JSONObject(bytes.decodeToString())
                    models.add(body.getString("model"))
                    val messages = body.getJSONArray("messages")
                    val prompt = messages.getJSONObject(messages.length() - 1).getString("content")
                    val input = JSONArray(prompt.substringAfterLast("Input:").trim())
                    dialogues.add(input)
                    requests.add(prompt)
                    if (prompt.contains("ANOTHER CHAPTER")) {
                        nextStarted.countDown()
                        finishNext.await(20, TimeUnit.SECONDS)
                    }
                    val output = JSONArray()
                    for (index in 0 until input.length()) {
                        val block = input.getJSONObject(index)
                        if (simulateIncompleteTranslation && requests.size <= 2 && block.getInt("id") != 0) continue
                        output.put(JSONObject().put("id", block.getInt("id")).put("text", "译文" + block.getInt("id")))
                    }
                    val message = JSONObject().put("content", output.toString())
                    val response = JSONObject().put("choices", JSONArray().put(JSONObject().put("message", message))).toString().toByteArray()
                    try {
                        it.getOutputStream().apply {
                            write("HTTP/1.1 200 OK\r\nContent-Length: ${response.size}\r\nConnection: close\r\n\r\n".toByteArray())
                            write(response)
                            flush()
                        }
                    } catch (_: SocketException) {
                        return@use
                    }
                }
            }
        }

        fun close() {
            finishNext.countDown()
            server.close()
            listener.join(5_000)
        }
    }
}
