package com.shinku.reader.domain.source.interactor

import com.shinku.reader.core.common.preference.Preference
import com.shinku.reader.domain.ai.AiEngineRegistry
import com.shinku.reader.domain.ai.CustomAiProvider
import com.shinku.reader.domain.ai.OpenAiCompatibleEngine
import com.shinku.reader.exh.source.ShinKuPreferences
import com.shinku.reader.presentation.more.settings.widget.AiCredentialState
import com.shinku.reader.presentation.more.settings.widget.AiSetupSelection
import eu.kanade.tachiyomi.network.NetworkHelper
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.LinkedBlockingQueue
import kotlin.concurrent.thread

class ReaderTranslationConsentTest {
    @Test
    fun `only the approved prompt is sent to the destination captured before confirmation`() = runTest {
        val requests = LinkedBlockingQueue<Triple<String, String?, String>>()
        val server = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
        val listener = server.listen { path, cookie, requestBody ->
            requests.add(Triple(path, cookie, requestBody))
            200 to """{"choices":[{"message":{"content":"[{\"id\":0,\"text\":\"Hola\"}]"}}]}"""
        }
        try {
            val origin = "http://127.0.0.1:${server.localPort}"
            var endpoint = "$origin/approved"
            val preferences = mockk<ShinKuPreferences> {
                every { aiEngineProvider() } returns pref("custom")
                every { openAiApiKey() } returns pref("fixture-auth-key")
                every { openAiModel() } returns pref("fixture-model")
                every { customAiApiKey() } returns pref("fixture-auth-key")
                every { customAiModel() } returns pref("fixture-model")
                every { openAiBaseUrl() } returns mockk<Preference<String>> { every { get() } answers { endpoint } }
            }
            val sharedClient = OkHttpClient.Builder().addInterceptor { chain ->
                chain.proceed(chain.request().newBuilder().header("Cookie", "shared-session=secret").build())
            }.build()
            val network = mockk<NetworkHelper> { every { client } returns sharedClient }
            val registry = AiEngineRegistry(listOf(OpenAiCompatibleEngine(network, preferences)), preferences)
            val translator = GeminiVibeSearch(network, preferences, registry)
            val provider = checkNotNull(translator.readerTranslationProvider("", ""))
            val text = listOf(GeminiVibeSearch.TranslationBlockInput(0, "Hello!\nAuthorization: Bearer example-secret"))
            val glossary = TranslationGlossary(listOf(TranslationGlossary.Entry("Hello", "Preferred greeting")))

            try {
                translator.getForYouRecommendations(
                    historyTitles = listOf("Recently read fixture"),
                    topGenres = listOf("Fantasy"),
                    apiKey = "",
                    model = "",
                ) { destination, prompt ->
                    assertTrue(destination.startsWith(origin))
                    assertFalse(prompt.render(emptySet()).contains("Recently read fixture"))
                    val selected = prompt.render(setOf(RemoteAiContext.GENRE_PREFERENCES))
                    assertFalse(selected.contains("Recently read fixture"))
                    assertTrue(selected.contains("Fantasy"))
                    assertTrue(requests.isEmpty())
                    null
                }
                error("Declining should cancel library recommendations")
            } catch (_: ReaderTranslationDeclined) {
                assertTrue(requests.isEmpty())
            }

            try {
                translator.translateBlocks(text, "Spanish", provider = provider) { _, _ ->
                    assertTrue(requests.isEmpty())
                    emptySet()
                }
                error("Declining should cancel translation")
            } catch (_: ReaderTranslationDeclined) {
                assertTrue(requests.isEmpty())
            }

            var approvedPrompt = ""
            val result = translator.translateBlocks(text, "Spanish", glossary = glossary, provider = provider) { destination, prompt ->
                assertTrue(destination.startsWith(origin))
                assertTrue(requests.isEmpty())
                assertFalse(prompt.render(emptySet()).contains("Hello!"))
                val selected = setOf(RemoteAiContext.TRANSLATION_INPUT)
                approvedPrompt = prompt.render(selected)
                assertTrue(approvedPrompt.contains("Hello!"))
                assertTrue(approvedPrompt.contains("Preferred greeting"))
                assertFalse(approvedPrompt.contains("example-secret"))
                endpoint = "$origin/changed"
                selected
            }

            val (path, cookie, body) = requests.remove()
            assertEquals("/approved/chat/completions", path)
            assertNull(cookie)
            assertEquals(approvedPrompt, Json.parseToJsonElement(body).jsonObject["messages"]!!.jsonArray.single().jsonObject["content"]!!.jsonPrimitive.content)
            assertEquals(listOf(GeminiVibeSearch.TranslationBlockOutput(0, "Hola")), result)
            assertTrue(requests.isEmpty())
        } finally {
            server.close()
            listener.join(5_000)
        }
    }

    @Test
    fun `sanitization removes credentials from headers links and malformed credential lines`() {
        val clean = sanitizeReaderTranslationText(
            """
            Keep this dialogue.
            Cookie: login=alpha
            Proxy-Authorization=Bearer bravo
            See https://user:charlie@example.test/story?search=delta
            access_token="echo
            Also Bearer foxtrot and ghp_1234567890123456.
            """.trimIndent(),
        )
        assertTrue(clean.contains("Keep this dialogue."))
        assertTrue(clean.contains("https://example.test/story"))
        listOf("alpha", "bravo", "charlie", "delta", "echo", "foxtrot", "ghp_").forEach {
            assertFalse(clean.contains(it), "Found $it in sanitized text")
        }
        assertEquals(clean, sanitizeReaderTranslationText(clean))
    }

    @Test
    fun `on-device routing bypasses consent and a decline cancels automatic cloud fallback`() = runTest {
        val local = translateReaderContext(
            engine = "mlkit",
            cloudConfigured = { error("Local mode does not need a cloud configuration") },
            translateLocally = { "on-device result" },
            translateRemotely = { error("Local mode reached cloud translation") },
        )
        assertEquals("on-device result", local)

        try {
            translateReaderContext(
                engine = "auto",
                cloudConfigured = { true },
                translateLocally = { "fallback" },
                translateRemotely = { throw ReaderTranslationDeclined() },
            )
            error("Decline must propagate")
        } catch (_: ReaderTranslationDeclined) {
        }
    }

    @Test
    fun `selected provider never silently changes to Gemini and preserves literal auto`() {
        val custom = CustomAiProvider("selected", baseUrl = "https://example.test/v1/", model = "auto")
        val preferences = mockk<ShinKuPreferences> {
            every { aiEngineProvider() } returns pref(custom.providerKey)
            every { customAiProviderByKey(custom.providerKey) } returns custom
        }
        val network = mockk<NetworkHelper>()
        val registry = AiEngineRegistry(listOf(OpenAiCompatibleEngine(network, preferences)), preferences)
        val translator = GeminiVibeSearch(network, preferences, registry)
        val chosen = checkNotNull(translator.readerTranslationProvider("fixture", "gemini"))
        assertEquals(custom.providerKey, chosen.providerId)
        assertEquals("custom:selected|https://example.test/v1|auto", chosen.cacheIdentity)
        every { preferences.customAiProviderByKey(custom.providerKey) } returns null
        assertNull(translator.readerTranslationProvider("fixture", "gemini"))
    }

    @Test
    fun `automatic setup card and translation choose the same custom service without a Gemini key`() {
        val custom = CustomAiProvider("selected", baseUrl = "http://127.0.0.1:9000/v1", model = "auto")
        val profiles = mockk<Preference<List<CustomAiProvider>>> { every { get() } returns listOf(custom) }
        val preferences = mockk<ShinKuPreferences> {
            every { aiEngineProvider() } returns pref("auto")
            every { openRouterApiKey() } returns pref("")
            every { openAiApiKey() } returns pref("")
            every { deepSeekApiKey() } returns pref("")
            every { groqApiKey() } returns pref("")
            every { customAiProviders() } returns profiles
        }
        val network = mockk<NetworkHelper>()
        val registry = AiEngineRegistry(listOf(OpenAiCompatibleEngine(network, preferences)), preferences)
        val selection = AiSetupSelection(registry, "auto", "", "auto")
        val reader = GeminiVibeSearch(network, preferences, registry)
        assertEquals(custom.providerKey, selection.provider)
        assertEquals(custom.baseUrl, selection.url)
        assertEquals(AiCredentialState.OPTIONAL_LOCAL, selection.snapshot("auto").credentialState)
        assertEquals(reader.readerTranslationProvider("", "auto")?.providerId, selection.provider)
    }

    @Test
    fun `only missing and untranslated ids retry with approved context`() = runTest {
        val prompts = mutableListOf<String>()
        val provider = GeminiVibeSearch.ReaderTranslationProvider("custom", "Local fixture", "custom:chosen") { prompt ->
            prompts.add(prompt)
            if (prompts.size == 1) {
                """[{"id":1,"text":"뭐, 뭐..?"},{"id":0,"text":"早上好"},{"id":19,"text":"多余"}]"""
            } else {
                """[{"id":2,"text":"走吧"},{"id":1,"text":"什、什么？"}]"""
            }
        }
        val translator = GeminiVibeSearch(mockk(), mockk(), mockk())
        var approvals = 0
        val result = translator.translateBlocks(
            listOf("Good morning!", "뭐, 뭐..?", "Let us go!").mapIndexed { index, text ->
                GeminiVibeSearch.TranslationBlockInput(index, text)
            },
            "Chinese (Simplified)",
            storyContext = "previous dialogue and next dialogue",
            provider = provider,
        ) { _, prompt ->
            approvals++
            prompt.categories
        }
        assertEquals(1, approvals)
        assertEquals(2, prompts.size)
        assertTrue(prompts.all { "previous dialogue and next dialogue" in it })
        assertFalse("Good morning!" in prompts.last())
        assertEquals(listOf("早上好", "什、什么？", "走吧"), result.map { it.text })
    }

    @Test
    fun discardLogoOnlyAnswersBeforeRetryingTheMissingReply() = runTest {
        val prompts = mutableListOf<String>()
        val provider = GeminiVibeSearch.ReaderTranslationProvider("custom", "Fixture", "custom:test") { prompt ->
            prompts.add(prompt)
            if (prompts.size == 1) {
                """[{"id":0,"text":"新X漫画 真让人满意..!"},{"id":1,"text":"新Ｘ漫畫"}]"""
            } else {
                """[{"id":1,"text":"什、什么？"}]"""
            }
        }
        val blocks = listOf(
            GeminiVibeSearch.TranslationBlockInput(0, "만족스럽다..!"),
            GeminiVibeSearch.TranslationBlockInput(1, "뭐, 뭐..?"),
        )
        val result = GeminiVibeSearch(mockk(), mockk(), mockk()).translateBlocks(blocks, "Chinese", provider = provider) { _, prompt ->
            prompt.categories
        }
        assertEquals(listOf("真让人满意..!", "什、什么？"), result.map { it.text })
        assertEquals(2, prompts.size)
        assertTrue("뭐, 뭐..?" in prompts.last())
        assertFalse("만족스럽다" in prompts.last())
    }

    @Test
    fun exactGlossaryEntrySurvivesLogoFilteringOnlyForItsOwnSource() = runTest {
        val glossary = TranslationGlossary(listOf(TranslationGlossary.Entry("주인공", "TOON")))
        assertEquals("TOON", glossary.cleanTranslation("주인공", " TOON "))
        assertEquals("", glossary.cleanTranslation("다른 사람", "TOON"))
        var requests = 0
        val provider = GeminiVibeSearch.ReaderTranslationProvider("custom", "Fixture", "custom:test") {
            requests++
            """[{"id":7,"text":"TOON"}]"""
        }
        val blocks = listOf(GeminiVibeSearch.TranslationBlockInput(7, "주인공"))
        val outputs = GeminiVibeSearch(mockk(), mockk(), mockk()).translateBlocks(
            blocks, "Chinese", glossary = glossary, provider = provider,
        ) { _, prompt -> prompt.categories }
        assertEquals("TOON", outputs.single().text)
        assertEquals(1, requests)
    }

    @Test
    fun customResponsesPreferTranslationsAndRequireMatchingIds() = runTest {
        val responses = ArrayDeque(
            listOf(
                """{"translations":[{"id":7,"text":"Wait for me","translation":"等等我"},{"text":"没有编号"}]}""",
                """{"id":"8","translation":null,"translatedText":"来了","text":"Coming"}""",
            ),
        )
        val provider = GeminiVibeSearch.ReaderTranslationProvider("custom", "Fixture", "custom:test") { responses.removeFirst() }
        val blocks = listOf(GeminiVibeSearch.TranslationBlockInput(7, "Wait for me"), GeminiVibeSearch.TranslationBlockInput(8, "Coming"))
        val outputs = GeminiVibeSearch(mockk(), mockk(), mockk()).translateBlocks(blocks, "Chinese", provider = provider) { _, prompt ->
            prompt.categories
        }
        assertEquals(listOf(7 to "等等我", 8 to "来了"), outputs.map { it.id to it.text })
    }

    @Test
    fun repeatedSizeLimitsShrinkRequestsAndOnlyRetryUnansweredIds() = runTest {
        val attempts = mutableListOf<List<Int>>()
        val ids = (7..14).toList()
        val translated = translateById<Int, Int>(ids, { it }, { 10 }, { it }, { input, output -> input == output }) { batch ->
            attempts.add(batch.toList())
            if (batch.size > 2) throw TranslationBatchTooLarge()
            batch.filterNot { it == 10 && batch.size > 1 }
        }
        assertEquals(ids, translated)
        assertEquals(listOf(8, 4, 2, 2, 2, 2, 1), attempts.map { it.size })
        assertEquals(listOf(10), attempts.last())
    }

    @Test
    fun oversizedSingleDoesNotSuppressItsNeighborOrCauseUnboundedSplits() = runTest {
        val ids = (0 until 24).toList()
        val output = translateById<Int, Int>(ids.take(2), { it }, { 1 }, { it }, { _, _ -> true }) { batch ->
            if (0 in batch) throw TranslationBatchTooLarge()
            batch
        }
        assertEquals(listOf(1), output)
        val attempts = mutableListOf<Int>()
        val rejected = translateById<Int, Int>(ids, { it }, { 1 }, { it }, { _, _ -> true }) { batch ->
            attempts.add(batch.size)
            throw TranslationBatchTooLarge()
        }
        assertTrue(rejected.isEmpty())
        assertEquals(listOf(24, 6, 3, 1, 1), attempts)
    }

    @Test
    fun largePageKeepsOriginalIdsAndOnlyRequestsOneApproval() = runTest {
        val blocks = (0 until 25).map { GeminiVibeSearch.TranslationBlockInput(it, "Line number $it") }
        var approvals = 0
        var requests = 0
        val provider = GeminiVibeSearch.ReaderTranslationProvider("custom", "Fixture", "custom:test") { prompt ->
            requests++
            val batch = blocks.filter { "\"id\":${it.id}," in prompt }
            if (batch.size > 6) throw TranslationBatchTooLarge()
            batch.joinToString(prefix = "[", postfix = "]") { """{"id":${it.id},"translation":"译文${it.id}"}""" }
        }
        val result = GeminiVibeSearch(mockk(), mockk(), mockk()).translateBlocks(blocks, "Chinese", provider = provider) { _, prompt ->
            approvals++
            assertTrue("Line number 24" in prompt.render(prompt.categories))
            prompt.categories
        }
        assertEquals(1, approvals)
        assertEquals(6, requests)
        assertEquals(blocks.map { it.id }, result.map { it.id })
    }

    @Test
    fun `invalid responses get one bounded retry without returning the original text`() = runTest {
        var attempts = 0
        val provider = GeminiVibeSearch.ReaderTranslationProvider("cloud", "fixture", "fixture") { prompt ->
            attempts++
            assertFalse("Story context" in prompt)
            if (attempts == 1) "not JSON" else """[{"id":0,"text":"Hello"}]"""
        }
        val translator = GeminiVibeSearch(mockk(), mockk(), mockk())
        val result = translator.translateBlocks(
            listOf(GeminiVibeSearch.TranslationBlockInput(0, "Hello")),
            "Chinese",
            provider = provider,
        ) { _, prompt -> prompt.categories }
        assertTrue(result.isEmpty())
        assertEquals(2, attempts)
        assertFalse(isUsableTranslation("어디야?", "Where are you?", "Chinese (Simplified)"))
        assertFalse(isUsableTranslation("Wait!", "STOP!", "Chinese (Simplified)"))
        assertTrue(isUsableTranslation("뭐, 뭐..?", "什、什么？", "Chinese (Simplified)"))
        assertTrue(isUsableTranslation("你好", "你好", "Chinese"))
        for (echo in listOf("今日はどうした？", "HELLO!", "뭐, 뭐..?", "新しい")) {
            assertFalse(isUsableTranslation(echo, echo, "Chinese (Simplified)"))
        }
        assertFalse(isUsableTranslation("Привет", "Привет", "English"))
        val question = "¿Dónde está mi casa?"
        assertFalse(isUsableTranslation(question, question, "English", sourceLanguage = "Spanish"))
        assertTrue(isUsableTranslation(question, question, "Spanish", sourceLanguage = "Spanish"))
        assertTrue(isUsableTranslation(question, "Where is my house?", "English", sourceLanguage = "Spanish"))
        val glossary = TranslationGlossary(listOf(TranslationGlossary.Entry("アリス", "Alice")))
        assertTrue(isUsableTranslation("アリス", "Alice", "Chinese", glossary))
        assertFalse(isUsableTranslation("アリス", "Other", "Chinese", glossary))
        assertFalse(isUsableTranslation("这里没有车", "这里没有车", "Chinese (Traditional)"))
        assertTrue(isUsableTranslation("这里没有车", "這裏沒有車", "Chinese (Traditional)"))
        assertFalse(isUsableTranslation("這裏沒有車", "這裏沒有車", "Chinese (Simplified)"))
        assertTrue(isUsableTranslation("這裏沒有車", "这里没有车", "Chinese (Simplified)"))
    }

    @Test
    fun `named custom provider sends literal auto and retries temporary failures without switching models`() = runTest {
        val models = LinkedBlockingQueue<String>()
        val server = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
        val listener = server.listen { path, _, requestBody ->
            if (path != "/v1/chat/completions") return@listen 404 to "{}"
            val body = Json.parseToJsonElement(requestBody).jsonObject
            models.add(body.getValue("model").jsonPrimitive.content)
            when (models.size) {
                1 -> 503 to "{}"
                2 -> 200 to """{"choices":[{"message":{"content":[{"type":"text","text":"translated"}]}}]}"""
                4 -> 400 to """{"error":{"message":"model input is too long","code":"context_length_exceeded"}}"""
                5 -> 413 to "{}"
                else -> 401 to "{}"
            }
        }
        try {
            val custom = CustomAiProvider("fixture", baseUrl = "http://127.0.0.1:${server.localPort}/v1", model = "auto")
            val preferences = mockk<ShinKuPreferences> {
                every { aiEngineProvider() } returns pref(custom.providerKey)
                every { customAiProviderByKey(custom.providerKey) } returns custom
            }
            val network = mockk<NetworkHelper> { every { client } returns OkHttpClient() }
            val engine = OpenAiCompatibleEngine(network, preferences)
            val config = engine.resolveConfig()
            assertEquals("translated", engine.generateApprovedReaderText("first", config).getOrThrow())
            assertEquals(listOf("auto", "auto"), models.toList())
            assertTrue(engine.generateApprovedReaderText("second", config).isFailure)
            assertEquals(listOf("auto", "auto", "auto"), models.toList())
            repeat(2) {
                assertTrue(engine.generateApprovedReaderText("oversized", config).exceptionOrNull() is OpenAiCompatibleEngine.InputTooLong)
            }
            assertEquals(List(5) { "auto" }, models.toList())
        } finally {
            server.close()
            listener.join(5_000)
        }
    }

    @Test
    fun readerAndConnectionTestUseTheSameAutoFallbackWithoutRetryingAuthErrors() = runTest {
        val models = LinkedBlockingQueue<String>()
        val server = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
        val listener = server.listen { path, _, requestBody ->
            if (path != "/v1/chat/completions") return@listen 404 to "{}"
            val model = Json.parseToJsonElement(requestBody).jsonObject.getValue("model").jsonPrimitive.content
            models.add(model)
            if (model == "gpt-4o-mini") 200 to """{"choices":[{"message":{"content":"OK"}}]}""" else 404 to "{}"
        }
        try {
            val custom = CustomAiProvider("fixture", baseUrl = "http://127.0.0.1:${server.localPort}/v1", model = "auto")
            val preferences = mockk<ShinKuPreferences> {
                every { aiEngineProvider() } returns pref(custom.providerKey)
                every { customAiProviderByKey(custom.providerKey) } returns custom
            }
            val network = mockk<NetworkHelper> { every { client } returns OkHttpClient() }
            val engine = OpenAiCompatibleEngine(network, preferences)
            val config = engine.resolveConfig()
            assertEquals("gpt-4o-mini", engine.testReaderConnection(config).getOrThrow())
            assertEquals("OK", engine.generateApprovedReaderText("first", config).getOrThrow())
            assertEquals(listOf("auto", "gpt-4o-mini", "auto", "gpt-4o-mini"), models.toList())
        } finally {
            server.close()
            listener.join(5_000)
        }
    }

    private fun ServerSocket.listen(respond: (String, String?, String) -> Pair<Int, String>) = thread(isDaemon = true) {
        while (!isClosed) {
            val socket = try {
                accept()
            } catch (_: java.net.SocketException) {
                return@thread
            }
            socket.use {
                it.soTimeout = 5_000
                val reader = it.getInputStream().bufferedReader(Charsets.ISO_8859_1)
                val path = reader.readLine()?.split(' ')?.get(1) ?: return@use
                val headers = generateSequence(reader::readLine).takeWhile(String::isNotEmpty).associate { header ->
                    header.substringBefore(':').lowercase() to header.substringAfter(':').trim()
                }
                val requestBody = ByteArray(headers.getValue("content-length").toInt()) { reader.read().toByte() }
                val (status, body) = respond(path, headers["cookie"], requestBody.decodeToString())
                val response = body.toByteArray()
                it.getOutputStream().apply {
                    write("HTTP/1.1 $status Fixture\r\nContent-Length: ${response.size}\r\nConnection: close\r\n\r\n".toByteArray())
                    write(response)
                    flush()
                }
            }
        }
    }

    private fun pref(value: String): Preference<String> = mockk { every { get() } returns value }
}
