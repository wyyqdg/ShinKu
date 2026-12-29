package com.shinku.reader.domain.ai

import com.shinku.reader.exh.source.ShinKuPreferences
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.await
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

class OpenAiCompatibleEngine(
    private val networkHelper: NetworkHelper,
    private val shinkuPreferences: ShinKuPreferences,
) : AiEngine {
    override val id: String = "openai_compatible"
    override val name: String = "OpenAI-Compatible (OpenRouter / DeepSeek / Groq / OpenAI / Custom)"

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }
    private val readerContextClient by lazy { networkHelper.client.forReaderContext() }

    class InputTooLong : Exception("AI input exceeds the model's context limit")

    data class ResolvedConfig(
        val provider: String,
        val baseUrl: String,
        val apiKey: String,
        val model: String,
        val isOpenRouter: Boolean,
    ) {
        val isCustom: Boolean
            get() = provider == "custom" || provider.startsWith(CustomAiProvider.PROVIDER_PREFIX)

        val isAvailable: Boolean
            get() = if (isCustom) baseUrl.toHttpUrlOrNull() != null else apiKey.isNotBlank()

        val automaticCustomModel: Boolean
            get() = isCustom && model.equals("auto", ignoreCase = true)

        val readerDestination: String?
            get() = baseUrl.toHttpUrlOrNull()?.let {
                val models = if (automaticCustomModel) "$model → gpt-4o-mini" else model
                "${it.redact()} ($models)"
            }
    }

    fun resolveConfig(): ResolvedConfig {
        val provider = shinkuPreferences.aiEngineProvider().get()
        return when {
            provider == "openrouter" -> {
                val modelPref = shinkuPreferences.openRouterModel().get()
                ResolvedConfig(
                    provider = "openrouter",
                    baseUrl = "https://openrouter.ai/api/v1",
                    apiKey = shinkuPreferences.openRouterApiKey().get().trim(),
                    model = resolveModel(modelPref, "openrouter"),
                    isOpenRouter = true,
                )
            }
            provider == "deepseek" -> {
                val modelPref = shinkuPreferences.deepSeekModel().get()
                ResolvedConfig(
                    provider = "deepseek",
                    baseUrl = "https://api.deepseek.com/v1",
                    apiKey = shinkuPreferences.deepSeekApiKey().get().trim(),
                    model = resolveModel(modelPref, "deepseek"),
                    isOpenRouter = false,
                )
            }
            provider == "groq" -> {
                val modelPref = shinkuPreferences.groqModel().get()
                ResolvedConfig(
                    provider = "groq",
                    baseUrl = "https://api.groq.com/openai/v1",
                    apiKey = shinkuPreferences.groqApiKey().get().trim(),
                    model = resolveModel(modelPref, "groq"),
                    isOpenRouter = false,
                )
            }
            provider == "openai" -> {
                val modelPref = shinkuPreferences.openAiModel().get()
                ResolvedConfig(
                    provider = "openai",
                    baseUrl = "https://api.openai.com/v1",
                    apiKey = shinkuPreferences.openAiApiKey().get().trim(),
                    model = resolveModel(modelPref, "openai"),
                    isOpenRouter = false,
                )
            }
            provider == "custom" -> {
                val customUrl = normalizeBaseUrl(shinkuPreferences.openAiBaseUrl().get())
                val customModel = shinkuPreferences.customAiModel().get().trim()
                val customKey = shinkuPreferences.customAiApiKey().get().trim()
                ResolvedConfig(
                    provider = "custom",
                    baseUrl = customUrl,
                    apiKey = customKey,
                    model = resolveModel(customModel, provider),
                    isOpenRouter = customUrl.contains("openrouter.ai", ignoreCase = true),
                )
            }
            provider.startsWith(CustomAiProvider.PROVIDER_PREFIX) -> {
                val profile = shinkuPreferences.customAiProviderByKey(provider)
                val customUrl = normalizeBaseUrl(profile?.baseUrl.orEmpty())
                val rawModel = profile?.model?.trim().orEmpty()
                ResolvedConfig(
                    provider = provider,
                    baseUrl = customUrl,
                    apiKey = profile?.apiKey?.trim().orEmpty(),
                    model = resolveModel(rawModel, provider),
                    isOpenRouter = customUrl.contains("openrouter.ai", ignoreCase = true),
                )
            }
            else -> {
                // Automatic mode: OpenRouter -> OpenAI -> DeepSeek -> Groq
                val openRouterKey = shinkuPreferences.openRouterApiKey().get().trim()
                val openAiKey = shinkuPreferences.openAiApiKey().get().trim()
                val deepSeekKey = shinkuPreferences.deepSeekApiKey().get().trim()
                val groqKey = shinkuPreferences.groqApiKey().get().trim()
                when {
                    openRouterKey.isNotBlank() -> ResolvedConfig(
                        provider = "openrouter",
                        baseUrl = "https://openrouter.ai/api/v1",
                        apiKey = openRouterKey,
                        model = resolveModel(shinkuPreferences.openRouterModel().get(), "openrouter"),
                        isOpenRouter = true,
                    )
                    openAiKey.isNotBlank() -> ResolvedConfig(
                        provider = "openai",
                        baseUrl = "https://api.openai.com/v1",
                        apiKey = openAiKey,
                        model = resolveModel(shinkuPreferences.openAiModel().get(), "openai"),
                        isOpenRouter = false,
                    )
                    deepSeekKey.isNotBlank() -> ResolvedConfig(
                        provider = "deepseek",
                        baseUrl = "https://api.deepseek.com/v1",
                        apiKey = deepSeekKey,
                        model = resolveModel(shinkuPreferences.deepSeekModel().get(), "deepseek"),
                        isOpenRouter = false,
                    )
                    groqKey.isNotBlank() -> ResolvedConfig(
                        provider = "groq",
                        baseUrl = "https://api.groq.com/openai/v1",
                        apiKey = groqKey,
                        model = resolveModel(shinkuPreferences.groqModel().get(), "groq"),
                        isOpenRouter = false,
                    )
                    else -> shinkuPreferences.customAiProviders().get()
                        .firstOrNull { it.baseUrl.trim().toHttpUrlOrNull() != null }
                        ?.let { profile ->
                            ResolvedConfig(
                                provider = profile.providerKey,
                                baseUrl = normalizeBaseUrl(profile.baseUrl),
                                apiKey = profile.apiKey.trim(),
                                model = resolveModel(profile.model, profile.providerKey),
                                isOpenRouter = profile.baseUrl.contains("openrouter.ai", ignoreCase = true),
                            )
                        }
                        ?: ResolvedConfig(
                            provider = "openrouter",
                            baseUrl = "https://openrouter.ai/api/v1",
                            apiKey = "",
                            model = resolveModel(shinkuPreferences.openRouterModel().get(), "openrouter"),
                            isOpenRouter = true,
                        )
                }
            }
        }
    }

    override val isAvailable: Boolean
        get() = resolveConfig().isAvailable

    override suspend fun generateText(prompt: String): Result<String> = generateText(prompt, resolveConfig(), readerContext = false)

    suspend fun generateApprovedReaderText(prompt: String, config: ResolvedConfig): Result<String> =
        generateText(prompt, config, readerContext = true)

    suspend fun testReaderConnection(config: ResolvedConfig): Result<String> =
        generateText("Respond with 'OK'", config, readerContext = true, reportModel = true)

    private suspend fun generateText(
        prompt: String,
        config: ResolvedConfig,
        readerContext: Boolean,
        reportModel: Boolean = false,
    ): Result<String> = withContext(Dispatchers.IO) {
        if (!config.isAvailable) {
            val missing = if (config.isCustom) "Base URL not set" else "API Key not set"
            return@withContext Result.failure(IllegalStateException("$missing for ${config.provider}"))
        }

        val endpoint = chatEndpoint(config.baseUrl)

        val modelsToTry = when (config.provider.takeUnless { readerContext }) {
            "openrouter" -> listOf(
                config.model,
                "google/gemini-2.0-flash-001",
                "openai/gpt-4o-mini",
                "meta-llama/llama-3.3-70b-instruct",
            ).distinct()
            "groq" -> listOf(
                config.model,
                "llama-3.3-70b-versatile",
                "llama-3.1-8b-instant",
            ).distinct()
            "deepseek" -> listOf(
                config.model,
                "deepseek-chat",
            ).distinct()
            else -> listOf(config.model)
        }
        val client = if (readerContext) readerContextClient else networkHelper.client

        var lastError: Exception? = null
        val attempts = ArrayDeque(modelsToTry)
        var retried = false
        while (attempts.isNotEmpty()) {
            val model = attempts.removeFirst()
            try {
                val bodyJson = """
                    {
                      "model": ${Json.encodeToString(model)},
                      "messages": [
                        {
                          "role": "user",
                          "content": ${Json.encodeToString(prompt)}
                        }
                      ]
                    }
                """.trimIndent()

                val reqBuilder = Request.Builder()
                    .url(endpoint)
                    .addHeader("Content-Type", "application/json")
                    .post(bodyJson.toRequestBody("application/json".toMediaType()))

                if (config.apiKey.isNotBlank()) {
                    reqBuilder.addHeader("Authorization", "Bearer ${config.apiKey}")
                }

                if (config.isOpenRouter) {
                    reqBuilder.addHeader("HTTP-Referer", "https://shinku.app")
                    reqBuilder.addHeader("X-Title", "ShinKu Reader")
                }

                client.newCall(reqBuilder.build()).await().use { response ->
                    val responseBody = response.body.string()
                    if (!response.isSuccessful) {
                        if (readerContext || config.automaticCustomModel) {
                            val failure = IllegalStateException("HTTP ${response.code}")
                            if (response.code == 413 || (response.code in setOf(400, 422) && contextLimit.containsMatchIn(responseBody))) {
                                return@withContext Result.failure(InputTooLong())
                            }
                            val unknownModel = response.code == 404 ||
                                (response.code == 400 && missingModel.containsMatchIn(responseBody))
                            if (config.automaticCustomModel && model == config.model && unknownModel) {
                                attempts.addFirst("gpt-4o-mini")
                                return@use
                            }
                            if (!retried && response.code in setOf(408, 500, 502, 503, 504)) {
                                retried = true
                                attempts.addFirst(model)
                                kotlinx.coroutines.delay(400)
                                return@use
                            }
                            return@withContext Result.failure(failure)
                        }
                        val parsedMessage = parseErrorMessage(responseBody)
                        val detail = parsedMessage ?: responseBody
                        if (response.code in listOf(400, 404, 429, 500, 502, 503)) {
                            lastError = Exception("HTTP ${response.code}: $detail")
                            return@use // try fallback model
                        }
                        return@withContext Result.failure(Exception("HTTP ${response.code}: $detail"))
                    }

                    val result = json.parseToJsonElement(responseBody)
                    val text = result.jsonObject["choices"]?.jsonArray?.getOrNull(0)
                        ?.jsonObject?.get("message")?.jsonObject?.get("content")?.let { content ->
                            when (content) {
                                is JsonArray -> content.mapNotNull { part ->
                                    (part as? JsonObject)?.get("text")?.stringContent()
                                }.joinToString("")
                                else -> content.stringContent()
                            }
                        }
                    if (!text.isNullOrBlank()) {
                        return@withContext Result.success(if (reportModel) model else text)
                    } else {
                        return@withContext Result.failure(Exception("Empty message content returned from LLM"))
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = if (readerContext) IllegalStateException("Reader translation request failed") else e
                if (readerContext && !retried && e is java.io.IOException) {
                    retried = true
                    attempts.addFirst(model)
                    kotlinx.coroutines.delay(400)
                }
            }
        }
        Result.failure(lastError ?: Exception("Failed to generate text from ${config.provider}"))
    }

    suspend fun listModels(baseUrl: String, apiKey: String): Result<List<String>> = withContext(Dispatchers.IO) {
        val trimmedBaseUrl = baseUrl.trim()
        if (trimmedBaseUrl.isBlank()) {
            return@withContext Result.failure(IllegalStateException("Base URL is required"))
        }
        try {
            val requestBuilder = Request.Builder()
                .url(modelsEndpoint(trimmedBaseUrl))
                .get()
                .addHeader("Accept", "application/json")
            val trimmedKey = apiKey.trim()
            if (trimmedKey.isNotBlank()) {
                requestBuilder.addHeader("Authorization", "Bearer $trimmedKey")
            }
            if (trimmedBaseUrl.contains("openrouter.ai", ignoreCase = true)) {
                requestBuilder.addHeader("HTTP-Referer", "https://shinku.app")
                requestBuilder.addHeader("X-Title", "ShinKu Reader")
            }
            readerContextClient.newCall(requestBuilder.build()).await().use { response ->
                if (!response.isSuccessful) {
                    Result.failure(IllegalStateException("HTTP ${response.code}"))
                } else {
                    Result.success(parseModelIds(response.body.string()))
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(IllegalStateException(e.javaClass.simpleName))
        }
    }

    override suspend fun generateTitles(prompt: String): Result<List<String>> = withContext(Dispatchers.IO) {
        val textResult = generateText(prompt)
        textResult.map { text ->
            try {
                val start = text.indexOf("[")
                val end = text.lastIndexOf("]") + 1
                if (start != -1 && end > start) {
                    val jsonArray = text.substring(start, end)
                    json.decodeFromString<List<String>>(jsonArray)
                } else {
                    emptyList()
                }
            } catch (_: Exception) {
                emptyList()
            }
        }
    }

    companion object {
        private val contextLimit = Regex("(?i)context_length_exceeded|maximum context length|input is too long|too many input tokens")
        private val missingModel = Regex("(?i)(?:model.{0,100}(?:not[ _]found|does not exist|not supported|invalid)|(?:unknown|invalid|unsupported)[ _]model)")

        fun chatEndpoint(baseUrl: String): String = endpoint(baseUrl, "/chat/completions")

        fun modelsEndpoint(baseUrl: String): String = endpoint(baseUrl, "/models")

        private fun normalizeBaseUrl(baseUrl: String): String {
            val trimmed = baseUrl.trim().substringBefore('#')
            val path = trimmed.substringBefore('?')
            return path.trimEnd('/') + trimmed.substring(path.length)
        }

        private fun endpoint(baseUrl: String, suffix: String): String {
            val url = requireNotNull(baseUrl.trim().toHttpUrlOrNull()) { "Invalid base URL" }
            val path = url.encodedPath.trimEnd('/').removeSuffix("/chat/completions").removeSuffix("/models")
            return url.newBuilder().encodedPath(path + suffix).fragment(null).build().toString()
        }

        fun parseModelIds(body: String): List<String> {
            val root = runCatching { Json.parseToJsonElement(body) }.getOrNull() ?: return emptyList()
            val ids = mutableListOf<String>()

            fun collectModels(element: JsonElement?) {
                val array = element as? JsonArray ?: return
                array.forEach { item ->
                    val id = when (item) {
                        is JsonObject -> item["id"].stringContent()?.takeIf { it.isNotBlank() }
                            ?: item["name"].stringContent() ?: item["model"].stringContent()
                        is JsonPrimitive -> item.stringContent()
                        else -> null
                    }
                    if (!id.isNullOrBlank()) ids += id.trim()
                }
            }

            if (root is JsonObject) {
                collectModels(root["data"])
                if (ids.isEmpty()) collectModels(root["models"])
            } else {
                collectModels(root)
            }
            return ids.filter { it.isNotBlank() }.distinct().sorted()
        }

        private fun JsonElement?.stringContent(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

        private fun parseErrorMessage(responseBody: String): String? = try {
            val errorElement = Json.parseToJsonElement(responseBody).jsonObject["error"]
            if (errorElement is JsonObject) {
                errorElement["message"]?.jsonPrimitive?.content
            } else {
                (errorElement as? JsonPrimitive)?.content
            }
        } catch (_: Exception) {
            null
        }

        fun resolveModel(model: String, provider: String): String {
            val trimmed = model.trim()
            if (provider == "custom" || provider.startsWith(CustomAiProvider.PROVIDER_PREFIX)) {
                return trimmed.ifBlank { "gpt-4o-mini" }
            }
            if (trimmed.isNotBlank() && !trimmed.equals("auto", ignoreCase = true)) {
                return trimmed
            }
            return when (provider) {
                "openrouter" -> "google/gemini-2.0-flash-001"
                "deepseek" -> "deepseek-chat"
                "groq" -> "llama-3.3-70b-versatile"
                "openai" -> "gpt-4o-mini"
                else -> "gpt-4o-mini"
            }
        }
    }
}
