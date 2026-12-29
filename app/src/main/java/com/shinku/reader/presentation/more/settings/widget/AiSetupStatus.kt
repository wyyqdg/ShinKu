package com.shinku.reader.presentation.more.settings.widget

import com.shinku.reader.domain.ai.AiEngineRegistry
import com.shinku.reader.domain.ai.OpenAiCompatibleEngine

enum class AiTestState {
    UNTESTED,
    TESTING,
    CONNECTED,
    FAILED,
}

enum class AiCredentialState {
    CONFIGURED,
    MISSING_KEY,
    MISSING_BASE_URL,
    OPTIONAL_LOCAL,
}

data class AiSetupSnapshot(
    val providerLabel: String,
    val modelSummary: String,
    val credentialState: AiCredentialState,
    val credentialSummary: String,
    val discoverySummary: String,
    val translationSummary: String,
)

internal class AiSetupSelection(
    registry: AiEngineRegistry,
    selectedProvider: String,
    geminiKey: String,
    geminiModel: String,
) {
    val compatible = (registry.getActiveEngine() as? OpenAiCompatibleEngine)?.resolveConfig()
    val provider = compatible?.provider ?: if (selectedProvider == "auto" && geminiKey.isNotBlank()) "cloud" else selectedProvider
    private val gemini = compatible == null && provider in setOf("auto", "cloud", "gemini")
    val key = compatible?.apiKey ?: if (gemini) geminiKey else ""
    val model = compatible?.model ?: if (gemini) geminiModel else "auto"
    val url = compatible?.baseUrl.orEmpty()

    fun snapshot(translationEngine: String) = AiSetupHelper.buildSnapshot(provider, key, model, url, translationEngine)
}

object AiSetupHelper {

    fun isCustomProvider(provider: String): Boolean =
        provider == "custom" || provider.startsWith("custom:")

    fun providerLabel(provider: String): String = when {
        isCustomProvider(provider) -> "Custom (OpenAI-Compatible)"
        provider == "cloud" -> "Google Gemini"
        provider == "auto" -> "Automatic"
        provider == "openrouter" -> "OpenRouter"
        provider == "deepseek" -> "DeepSeek"
        provider == "groq" -> "Groq"
        provider == "openai" -> "OpenAI"
        else -> "Google Gemini"
    }

    fun maskApiKey(apiKey: String): String {
        val trimmed = apiKey.trim()
        if (trimmed.isBlank()) return ""
        return if (trimmed.length >= 8) {
            "••••${trimmed.takeLast(4)}"
        } else {
            "••••"
        }
    }

    fun redactSecret(message: String, secret: String): String {
        val trimmedSecret = secret.trim()
        val redacted = if (trimmedSecret.isNotBlank()) {
            message.replace(trimmedSecret, "[redacted]")
        } else {
            message
        }
        return redacted.trim().take(300)
    }

    fun formatActionableError(
        rawMessage: String?,
        secret: String,
        provider: String,
    ): String {
        val sanitized = redactSecret(rawMessage.orEmpty(), secret)
        val lower = sanitized.lowercase()
        val label = providerLabel(provider)
        val isCustom = isCustomProvider(provider)

        return when {
            "401" in lower ||
                "403" in lower ||
                "unauthorized" in lower ||
                "invalid api key" in lower ||
                "api_key_invalid" in lower ||
                "incorrect api key" in lower -> {
                "Authentication failed. Check that your $label API key is valid and active."
            }

            "429" in lower ||
                "rate limit" in lower ||
                "quota" in lower ||
                "resource_exhausted" in lower -> {
                "Rate limit or quota reached. Wait a moment, check billing/quota, or switch models."
            }

            "404" in lower || ("model" in lower && "not found" in lower) -> {
                "Model or endpoint not found. Verify the selected model name${if (isCustom) " and base URL" else ""}."
            }

            "timeout" in lower ||
                "timed out" in lower ||
                "unknownhost" in lower ||
                "unable to resolve host" in lower ||
                "failed to connect" in lower ||
                "connectexception" in lower -> {
                "Could not reach $label. Check your internet connection${if (isCustom) " and custom base URL" else ""}."
            }

            else -> sanitized.ifBlank { "Connection test failed." }
        }
    }

    fun buildSnapshot(
        provider: String,
        apiKey: String,
        model: String,
        baseUrl: String,
        translationEngine: String,
    ): AiSetupSnapshot {
        val trimmedKey = apiKey.trim()
        val trimmedModel = model.trim()
        val trimmedUrl = baseUrl.trim()

        val credentialState = if (isCustomProvider(provider)) {
            when {
                trimmedUrl.isBlank() -> AiCredentialState.MISSING_BASE_URL
                trimmedKey.isNotBlank() -> AiCredentialState.CONFIGURED
                else -> AiCredentialState.OPTIONAL_LOCAL
            }
        } else {
            if (trimmedKey.isNotBlank()) AiCredentialState.CONFIGURED else AiCredentialState.MISSING_KEY
        }

        val hasCloudCredentials =
            credentialState == AiCredentialState.CONFIGURED ||
                credentialState == AiCredentialState.OPTIONAL_LOCAL

        val credentialSummary = when (credentialState) {
            AiCredentialState.CONFIGURED -> "Key saved (${maskApiKey(trimmedKey)})"
            AiCredentialState.MISSING_KEY -> "API key not set"
            AiCredentialState.MISSING_BASE_URL -> "Base URL required"
            AiCredentialState.OPTIONAL_LOCAL -> "Custom endpoint (no key set)"
        }

        val modelSummary = trimmedModel
            .ifBlank { "Auto" }
            .let { if (it.equals("auto", ignoreCase = true)) "Auto" else it }

        val discoverySummary = if (hasCloudCredentials) {
            "Cloud ready (asks before sending)"
        } else {
            "Inactive — plain reading still works"
        }

        val translationSummary = when (translationEngine) {
            "mlkit", "aicore" -> "On-device ML Kit (offline)"
            "cloud", "gemini_cloud" -> if (hasCloudCredentials) {
                "Cloud AI (asks before sending)"
            } else {
                "Cloud only: configure the selected provider before translating."
            }

            else -> if (hasCloudCredentials) {
                "On-device while reading; cloud with approval"
            } else {
                "On-device only (add key for optional cloud)"
            }
        }

        return AiSetupSnapshot(
            providerLabel = providerLabel(provider),
            modelSummary = modelSummary,
            credentialState = credentialState,
            credentialSummary = credentialSummary,
            discoverySummary = discoverySummary,
            translationSummary = translationSummary,
        )
    }
}
