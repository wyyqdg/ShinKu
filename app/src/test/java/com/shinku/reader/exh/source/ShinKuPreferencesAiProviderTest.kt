package com.shinku.reader.exh.source

import com.shinku.reader.core.common.preference.Preference
import com.shinku.reader.core.common.preference.PreferenceStore
import com.shinku.reader.data.backup.create.creators.PreferenceBackupCreator
import com.shinku.reader.domain.ai.CustomAiProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ShinKuPreferencesAiProviderTest {

    @Test
    fun `backup and restore exclude serialized custom provider credentials`() {
        val preferences = ShinKuPreferences(MutablePreferenceStore())
        assertTrue(PreferenceBackupCreator.isCredential(preferences.customAiProviders().key()))
        assertFalse(PreferenceBackupCreator.isCredential(preferences.translationTargetLanguage().key()))
    }

    @Test
    fun `legacy automatic selection never sends a custom credential to OpenAI`() {
        for (provider in listOf("auto", "cloud", "gemini", "openrouter")) {
            val preferences = ShinKuPreferences(MutablePreferenceStore())
            preferences.aiEngineProvider().set(provider)
            preferences.openAiBaseUrl().set("https://custom.example/v1")
            preferences.openAiApiKey().set("legacy-custom-key")
            preferences.openAiModel().set("legacy-model")

            preferences.migrateLegacyAiProviderSettings()
            preferences.migrateLegacyAiProviderSettings()

            val profile = preferences.customAiProviders().get().single()
            assertEquals("legacy-custom-key", profile.apiKey)
            assertEquals("legacy-model", profile.model)
            assertEquals("https://custom.example/v1", profile.baseUrl)
            assertEquals(provider, preferences.aiEngineProvider().get())
            assertTrue(preferences.openAiApiKey().get().isEmpty())
            assertEquals("auto", preferences.openAiModel().get())
        }
    }

    @Test
    fun `provider credentials and models are stored separately`() {
        val preferences = ShinKuPreferences(MutablePreferenceStore())
        preferences.groqApiKey().set("groq-key")
        preferences.groqModel().set("groq-model")
        preferences.deepSeekApiKey().set("deepseek-key")
        preferences.deepSeekModel().set("deepseek-model")
        preferences.openAiApiKey().set("openai-key")
        preferences.openAiModel().set("openai-model")
        preferences.upsertCustomAiProvider(
            CustomAiProvider(
                id = "local",
                name = "Local",
                baseUrl = "http://127.0.0.1:11434/v1",
                apiKey = "custom-key",
                model = "llama3",
            ),
        )

        assertEquals("groq-key", preferences.groqApiKey().get())
        assertEquals("groq-model", preferences.groqModel().get())
        assertEquals("deepseek-key", preferences.deepSeekApiKey().get())
        assertEquals("deepseek-model", preferences.deepSeekModel().get())
        assertEquals("openai-key", preferences.openAiApiKey().get())
        assertEquals("openai-model", preferences.openAiModel().get())
        assertEquals("custom-key", preferences.customAiProviderByKey("custom:local")?.apiKey)
        assertEquals("llama3", preferences.customAiProviderByKey("custom:local")?.model)
    }

    @Test
    fun `multiple custom providers can be added reordered and deleted`() {
        val preferences = ShinKuPreferences(MutablePreferenceStore())
        preferences.upsertCustomAiProvider(CustomAiProvider(id = "a", name = "A", baseUrl = "http://a/v1"))
        preferences.upsertCustomAiProvider(CustomAiProvider(id = "b", name = "B", baseUrl = "http://b/v1"))
        assertEquals(listOf("a", "b"), preferences.customAiProviders().get().map { it.id })

        preferences.moveCustomAiProvider("b", -1)
        assertEquals(listOf("b", "a"), preferences.customAiProviders().get().map { it.id })

        preferences.aiEngineProvider().set("custom:b")
        preferences.deleteCustomAiProvider("b")
        assertEquals(listOf("a"), preferences.customAiProviders().get().map { it.id })
        assertEquals("custom:a", preferences.aiEngineProvider().get())
    }

    @Test
    fun `legacy shared credentials migrate to the selected provider only`() {
        val preferences = ShinKuPreferences(MutablePreferenceStore())
        preferences.aiEngineProvider().set("groq")
        preferences.openAiApiKey().set("shared-key")
        preferences.openAiModel().set("shared-model")
        preferences.openAiBaseUrl().set("http://legacy-custom/v1")

        preferences.migrateLegacyAiProviderSettings()

        assertEquals("shared-key", preferences.groqApiKey().get())
        assertEquals("shared-model", preferences.groqModel().get())
        val custom = preferences.customAiProviders().get().single()
        assertEquals("http://legacy-custom/v1", custom.baseUrl)
        assertEquals("", custom.apiKey)
        assertEquals("shared-model", custom.model)
        assertTrue(preferences.openAiApiKey().get().isEmpty())
        assertEquals("auto", preferences.openAiModel().get())
    }

    @Test
    fun `legacy provider at the default endpoint migrates before reader use`() {
        for (provider in listOf("groq", "deepseek")) {
            val preferences = ShinKuPreferences(MutablePreferenceStore())
            preferences.aiEngineProvider().set(provider)
            preferences.openAiApiKey().set("legacy-key")
            preferences.openAiModel().set("legacy-model")
            preferences.migrateLegacyAiProviderSettings()

            assertEquals(if (provider == "groq") "legacy-key" else "", preferences.groqApiKey().get())
            assertEquals(if (provider == "deepseek") "legacy-key" else "", preferences.deepSeekApiKey().get())
            assertTrue(preferences.openAiApiKey().get().isEmpty())
            assertTrue(preferences.customAiProviders().get().isEmpty())
        }
    }

    @Test
    fun `migration runs once and never moves an explicit OpenAI profile into another provider`() {
        val preferences = ShinKuPreferences(MutablePreferenceStore())
        preferences.migrateLegacyAiProviderSettings()
        preferences.openAiApiKey().set("openai-only-key")
        preferences.openAiModel().set("gpt-4o-mini")

        for (provider in listOf("deepseek", "groq", "openrouter")) {
            preferences.aiEngineProvider().set(provider)
            preferences.migrateLegacyAiProviderSettings()
            assertTrue(preferences.deepSeekApiKey().get().isEmpty())
            assertTrue(preferences.groqApiKey().get().isEmpty())
            assertEquals("openai-only-key", preferences.openAiApiKey().get())
            assertEquals("gpt-4o-mini", preferences.openAiModel().get())
        }
    }

    @Test
    fun `unset translation target follows Chinese system locale instead of forcing English`() {
        val preferences = ShinKuPreferences(MutablePreferenceStore())
        val original = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.SIMPLIFIED_CHINESE)
            assertEquals("Chinese (Simplified)", preferences.translationTargetLanguage().get())
            java.util.Locale.setDefault(java.util.Locale.TRADITIONAL_CHINESE)
            assertEquals("Chinese (Traditional)", preferences.translationTargetLanguage().get())
            java.util.Locale.setDefault(java.util.Locale.US)
            assertEquals("English", preferences.translationTargetLanguage().get())
        } finally {
            java.util.Locale.setDefault(original)
        }
    }

    @Test
    fun `legacy selected custom provider migrates and becomes normalized`() {
        val preferences = ShinKuPreferences(MutablePreferenceStore())
        preferences.aiEngineProvider().set("custom")
        preferences.openAiBaseUrl().set("http://localhost:11434/v1")
        preferences.openAiApiKey().set("custom-key")
        preferences.openAiModel().set("llama3")

        preferences.migrateLegacyAiProviderSettings()

        assertEquals("custom:legacy", preferences.aiEngineProvider().get())
        val custom = preferences.customAiProviders().get().single()
        assertEquals("http://localhost:11434/v1", custom.baseUrl)
        assertEquals("custom-key", custom.apiKey)
        assertEquals("llama3", custom.model)
        assertTrue(preferences.openAiApiKey().get().isEmpty())
        assertEquals("auto", preferences.openAiModel().get())
    }
}

private class MutablePreferenceStore : PreferenceStore {
    private val values = mutableMapOf<String, Any?>()

    override fun getString(key: String, defaultValue: String): Preference<String> =
        StringPreference(key, defaultValue)

    override fun getLong(key: String, defaultValue: Long): Preference<Long> =
        error("Not used in this test")

    override fun getInt(key: String, defaultValue: Int): Preference<Int> =
        error("Not used in this test")

    override fun getFloat(key: String, defaultValue: Float): Preference<Float> =
        error("Not used in this test")

    override fun getBoolean(key: String, defaultValue: Boolean): Preference<Boolean> =
        error("Not used in this test")

    override fun getStringSet(key: String, defaultValue: Set<String>): Preference<Set<String>> =
        error("Not used in this test")

    override fun <T> getObjectFromString(
        key: String,
        defaultValue: T,
        serializer: (T) -> String,
        deserializer: (String) -> T,
    ): Preference<T> = ObjectPreference(key, defaultValue, serializer, deserializer)

    override fun <T> getObjectFromInt(
        key: String,
        defaultValue: T,
        serializer: (T) -> Int,
        deserializer: (Int) -> T,
    ): Preference<T> = error("Not used in this test")

    override fun getAll(): Map<String, *> = values.toMap()

    private inner class StringPreference(
        private val prefKey: String,
        private val default: String,
    ) : Preference<String> {
        private val state = MutableStateFlow(values[prefKey] as? String ?: default)

        override fun key(): String = prefKey

        override fun get(): String = values[prefKey] as? String ?: default

        override fun set(value: String) {
            values[prefKey] = value
            state.value = value
        }

        override fun isSet(): Boolean = values.containsKey(prefKey)

        override fun delete() {
            values.remove(prefKey)
            state.value = default
        }

        override fun defaultValue(): String = default

        override fun changes(): Flow<String> = state

        override fun stateIn(scope: CoroutineScope): StateFlow<String> = state
    }

    private inner class ObjectPreference<T>(
        private val prefKey: String,
        private val default: T,
        private val serialize: (T) -> String,
        private val deserialize: (String) -> T,
    ) : Preference<T> {
        private val state = MutableStateFlow(get())

        override fun key(): String = prefKey

        override fun get(): T = (values[prefKey] as? String)?.let(deserialize) ?: default

        override fun set(value: T) {
            values[prefKey] = serialize(value)
            state.value = value
        }

        override fun isSet(): Boolean = values.containsKey(prefKey)

        override fun delete() {
            values.remove(prefKey)
            state.value = default
        }

        override fun defaultValue(): T = default

        override fun changes(): Flow<T> = state

        override fun stateIn(scope: CoroutineScope): StateFlow<T> = state
    }
}
