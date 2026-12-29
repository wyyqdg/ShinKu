import com.shinku.reader.core.common.preference.Preference
import com.shinku.reader.domain.ai.CustomAiProvider
import com.shinku.reader.domain.ai.OpenAiCompatibleEngine
import com.shinku.reader.exh.source.ShinKuPreferences
import io.mockk.every
import io.mockk.mockk
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class OpenAiCompatibleEngineTest {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    @Test
    fun verifyModelResolutionDefaults() {
        assertEquals("google/gemini-2.0-flash-001", OpenAiCompatibleEngine.resolveModel("auto", "openrouter"))
        assertEquals("google/gemini-2.0-flash-001", OpenAiCompatibleEngine.resolveModel("", "openrouter"))
        assertEquals("deepseek-chat", OpenAiCompatibleEngine.resolveModel("auto", "deepseek"))
        assertEquals("llama-3.3-70b-versatile", OpenAiCompatibleEngine.resolveModel("auto", "groq"))
        assertEquals("gpt-4o-mini", OpenAiCompatibleEngine.resolveModel("auto", "openai"))
        assertEquals("auto", OpenAiCompatibleEngine.resolveModel("auto", "custom"))
        assertEquals("auto", OpenAiCompatibleEngine.resolveModel(" auto ", "custom:demo"))
        assertEquals("gpt-4o-mini", OpenAiCompatibleEngine.resolveModel("", "custom"))

        // Explicit model preserved
        assertEquals("anthropic/claude-3.5-sonnet", OpenAiCompatibleEngine.resolveModel("anthropic/claude-3.5-sonnet", "openrouter"))
        assertEquals("meta-llama/llama-3.3-70b-instruct:free", OpenAiCompatibleEngine.resolveModel("meta-llama/llama-3.3-70b-instruct:free", "openrouter"))
        assertEquals("deepseek-reasoner", OpenAiCompatibleEngine.resolveModel("deepseek-reasoner", "deepseek"))
    }

    @Test
    fun verifyEndpointNormalization() {
        assertEquals(
            "https://example.test/proxy%20one/v1/models?api-version=2025-01",
            OpenAiCompatibleEngine.modelsEndpoint("https://example.test/proxy%20one/v1/chat/completions/?api-version=2025-01#info"),
        )
        assertEquals(
            "http://localhost:11434/v1/chat/completions?tenant=demo",
            OpenAiCompatibleEngine.chatEndpoint("http://localhost:11434/v1/models?tenant=demo"),
        )
        assertEquals(
            "https://api.example.com/v1/models",
            OpenAiCompatibleEngine.modelsEndpoint("https://api.example.com/v1/"),
        )
        assertEquals(
            "https://api.example.com/v1/models",
            OpenAiCompatibleEngine.modelsEndpoint("https://api.example.com/v1/chat/completions"),
        )
        assertEquals(
            "https://api.example.com/v1/models",
            OpenAiCompatibleEngine.modelsEndpoint("https://api.example.com/v1/models/"),
        )
        assertEquals(
            "https://api.example.com/v1/chat/completions",
            OpenAiCompatibleEngine.chatEndpoint("https://api.example.com/v1/models"),
        )
    }

    @Test
    fun parseOpenAiCompatibleModelLists() {
        val listPayload = """[null,true,12,"auto",{"id":null,"name":"sample"},{"model":"local"},{"id":"auto"}]"""
        assertEquals(listOf("auto", "local", "sample"), OpenAiCompatibleEngine.parseModelIds(listPayload))
        val dataPayload = """{"data":[{"id":"gpt-4o"},{"id":"claude-3"},{"id":"gpt-4o"}]}"""
        assertEquals(listOf("claude-3", "gpt-4o"), OpenAiCompatibleEngine.parseModelIds(dataPayload))

        val modelsPayload = """{"models":[{"name":"llama3"},{"id":"qwen2.5"}]}"""
        assertEquals(listOf("llama3", "qwen2.5"), OpenAiCompatibleEngine.parseModelIds(modelsPayload))
        assertEquals(emptyList<String>(), OpenAiCompatibleEngine.parseModelIds("not-json"))
    }

    @Test
    fun resolveConfigReadsDedicatedProviderCredentials() {
        val preferences = mockk<ShinKuPreferences> {
            every { aiEngineProvider() } returns pref("groq")
            every { groqApiKey() } returns pref("groq-key")
            every { groqModel() } returns pref("groq-model")
        }
        val engine = OpenAiCompatibleEngine(mockk(relaxed = true), preferences)
        val config = engine.resolveConfig()

        assertEquals("groq", config.provider)
        assertEquals("https://api.groq.com/openai/v1", config.baseUrl)
        assertEquals("groq-key", config.apiKey)
        assertEquals("groq-model", config.model)
        assertTrue(config.isAvailable)
    }

    @Test
    fun resolveConfigReadsCustomProviderProfile() {
        val profile = CustomAiProvider(
            id = "local",
            name = "Local",
            baseUrl = "http://127.0.0.1:11434/v1/",
            apiKey = "local-key",
            model = "llama3",
        )
        val preferences = mockk<ShinKuPreferences> {
            every { aiEngineProvider() } returns pref("custom:local")
            every { customAiProviderByKey("custom:local") } returns profile
        }
        val engine = OpenAiCompatibleEngine(mockk(relaxed = true), preferences)
        val config = engine.resolveConfig()

        assertEquals("custom:local", config.provider)
        assertEquals("http://127.0.0.1:11434/v1", config.baseUrl)
        assertEquals("local-key", config.apiKey)
        assertEquals("llama3", config.model)
        assertTrue(config.isCustom)
        assertTrue(config.isAvailable)
    }

    @Test
    fun resolveConfigKeepsLiteralAutoModelForCustomProvider() {
        val profile = CustomAiProvider(
            id = "auto-provider",
            name = "Auto Provider",
            baseUrl = "https://api.example.com/v1/?route=local/#fragment",
            apiKey = "key",
            model = "auto",
        )
        val preferences = mockk<ShinKuPreferences> {
            every { aiEngineProvider() } returns pref("custom:auto-provider")
            every { customAiProviderByKey("custom:auto-provider") } returns profile
        }
        val engine = OpenAiCompatibleEngine(mockk(relaxed = true), preferences)
        val config = engine.resolveConfig()

        assertEquals("auto", config.model)
        assertEquals("https://api.example.com/v1?route=local/", config.baseUrl)
        assertEquals("https://api.example.com/v1/models?route=local/", OpenAiCompatibleEngine.modelsEndpoint(config.baseUrl))
    }

    @Test
    fun parseOpenAiStandardChatCompletion() {
        val sampleResponse = """
            {
              "id": "gen-12345",
              "choices": [
                {
                  "message": {
                    "role": "assistant",
                    "content": "[\"Berserk\", \"Vinland Saga\", \"Vagabond\"]"
                  }
                }
              ]
            }
        """.trimIndent()

        val parsed = json.parseToJsonElement(sampleResponse)
        val content = parsed.jsonObject["choices"]?.jsonArray?.getOrNull(0)
            ?.jsonObject?.get("message")?.jsonObject?.get("content")?.jsonPrimitive?.content

        assertEquals("[\"Berserk\", \"Vinland Saga\", \"Vagabond\"]", content)
    }

    @Test
    fun parseMarkdownWrappedJsonArray() {
        val rawLlmOutput = """
            Here are the recommended manga titles matching your vibe:
            ```json
            ["Monster", "20th Century Boys", "Pluto"]
            ```
            Hope you enjoy reading them!
        """.trimIndent()

        val start = rawLlmOutput.indexOf("[")
        val end = rawLlmOutput.lastIndexOf("]") + 1
        assertTrue(start != -1 && end > start)

        val jsonArrayStr = rawLlmOutput.substring(start, end)
        val titles = json.decodeFromString<List<String>>(jsonArrayStr)

        assertEquals(listOf("Monster", "20th Century Boys", "Pluto"), titles)
    }

    @Test
    fun parseErrorPayload() {
        val errorResponse = """
            {
              "error": {
                "message": "Provider returned error: Insufficient credits on OpenRouter",
                "code": 402
              }
            }
        """.trimIndent()

        val errObj = json.parseToJsonElement(errorResponse).jsonObject["error"]?.jsonObject
        val message = errObj?.get("message")?.jsonPrimitive?.content

        assertEquals("Provider returned error: Insufficient credits on OpenRouter", message)
    }

    private fun pref(value: String): Preference<String> = mockk { every { get() } returns value }
}
