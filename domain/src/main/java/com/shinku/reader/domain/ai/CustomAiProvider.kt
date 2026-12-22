package com.shinku.reader.domain.ai

import kotlinx.serialization.Serializable

@Serializable
data class CustomAiProvider(
    val id: String,
    val name: String = "",
    val baseUrl: String = "",
    val apiKey: String = "",
    val model: String = "auto",
) {
    val providerKey: String
        get() = "$PROVIDER_PREFIX$id"

    companion object {
        const val PROVIDER_PREFIX = "custom:"
    }
}
