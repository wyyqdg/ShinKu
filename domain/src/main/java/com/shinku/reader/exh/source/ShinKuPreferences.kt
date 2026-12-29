package com.shinku.reader.exh.source

import com.shinku.reader.core.common.preference.Preference
import com.shinku.reader.core.common.preference.PreferenceStore
import com.shinku.reader.domain.ai.CustomAiProvider
import com.shinku.reader.domain.manga.model.IgnoredDuplicatePair
import com.shinku.reader.domain.manga.model.Manga
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.Locale

class ShinKuPreferences(
    private val preferenceStore: PreferenceStore,
) {
    private val customAiProvidersJson = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun geminiApiKey() = preferenceStore.getString("pref_gemini_api_key", "")

    fun geminiModel() = preferenceStore.getString("pref_gemini_model", "auto")

    fun translationTargetLanguage(): Preference<String> {
        val locale = Locale.getDefault()
        val target = when {
            locale.language != "zh" -> "English"
            locale.script == "Hant" || (locale.script.isEmpty() && locale.country in setOf("TW", "HK", "MO")) -> "Chinese (Traditional)"
            else -> "Chinese (Simplified)"
        }
        return preferenceStore.getString("pref_translation_target_language", target)
    }

    fun translationSourceLanguage() = preferenceStore.getString("pref_translation_source_language", "Auto-Detect")

    fun translationGlossary(mangaId: Long) = preferenceStore.getString(Preference.privateKey("reader_glossary_$mangaId"), "")

    fun liveTranslation() = preferenceStore.getBoolean("pref_live_translation", false)

    fun atmosphericAudio() = preferenceStore.getBoolean("pref_atmospheric_audio", false)

    fun atmosphericAudioVolume() = preferenceStore.getInt("pref_atmospheric_audio_volume", 30)

    fun atmosphericAudioHostUrl() = preferenceStore.getString(
        "pref_atmospheric_audio_host_url",
        "https://raw.githubusercontent.com/Harrys-HQ/ShinKu-Assets/main/audio/atmosphere/",
    )

    fun atmosphericAudioOverride() = preferenceStore.getString("pref_atmospheric_audio_override", "auto")

    fun moodLighting() = preferenceStore.getBoolean("pref_mood_lighting", false)

    fun backdropBlur() = preferenceStore.getBoolean("pref_backdrop_blur", false)

    fun hapticFeedback() = preferenceStore.getBoolean("pref_haptic_feedback", false)

    fun predictiveLoading() = preferenceStore.getBoolean("pref_predictive_loading", false)

    fun aiUpscaling() = preferenceStore.getBoolean("pref_ai_upscaling", false)

    fun adaptiveNightRead() = preferenceStore.getBoolean("pref_adaptive_night_read", false)

    fun aiEngineProvider() = preferenceStore.getString("pref_ai_engine_provider", "auto")

    fun openRouterApiKey() = preferenceStore.getString("pref_openrouter_api_key", "")

    fun openRouterModel() = preferenceStore.getString("pref_openrouter_model", "auto")

    fun openAiApiKey() = preferenceStore.getString("pref_openai_api_key", "")

    fun openAiBaseUrl() = preferenceStore.getString("pref_openai_base_url", DEFAULT_OPENAI_BASE_URL)

    fun openAiModel() = preferenceStore.getString("pref_openai_model", "auto")

    fun deepSeekApiKey() = preferenceStore.getString("pref_deepseek_api_key", "")

    fun deepSeekModel() = preferenceStore.getString("pref_deepseek_model", "auto")

    fun groqApiKey() = preferenceStore.getString("pref_groq_api_key", "")

    fun groqModel() = preferenceStore.getString("pref_groq_model", "auto")

    fun customAiProviders() = preferenceStore.getObjectFromString(
        key = CUSTOM_PROVIDERS_KEY,
        defaultValue = emptyList<CustomAiProvider>(),
        serializer = { customAiProvidersJson.encodeToString(it) },
        deserializer = { raw ->
            if (raw.isBlank()) {
                emptyList()
            } else {
                runCatching {
                    customAiProvidersJson.decodeFromString<List<CustomAiProvider>>(raw)
                }.getOrDefault(emptyList())
            }
        },
    )

    fun customAiProviderByKey(providerKey: String): CustomAiProvider? {
        if (!providerKey.startsWith(CustomAiProvider.PROVIDER_PREFIX)) return null
        val id = providerKey.removePrefix(CustomAiProvider.PROVIDER_PREFIX)
        val stored = customAiProviders().get()
        return stored.firstOrNull { it.id == id }
            ?: legacyCustomAiProvider()?.takeIf { it.id == id }
    }

    @Synchronized
    fun upsertCustomAiProvider(provider: CustomAiProvider) {
        if (provider.id.isBlank()) return
        val current = resolvedCustomAiProviders()
        val index = current.indexOfFirst { it.id == provider.id }
        val updated = if (index >= 0) {
            current.toMutableList().also { it[index] = provider }
        } else {
            current + provider
        }
        customAiProviders().set(updated)
    }

    @Synchronized
    fun deleteCustomAiProvider(providerId: String) {
        val current = resolvedCustomAiProviders()
        if (current.none { it.id == providerId }) return
        val remaining = current.filterNot { it.id == providerId }
        customAiProviders().set(remaining)
        val selected = aiEngineProvider().get()
        if (selected == providerKey(providerId) || selected == "custom") {
            aiEngineProvider().set(remaining.firstOrNull()?.providerKey ?: "auto")
        }
    }

    @Synchronized
    fun moveCustomAiProvider(providerId: String, offset: Int) {
        if (offset == 0) return
        val current = resolvedCustomAiProviders().toMutableList()
        val index = current.indexOfFirst { it.id == providerId }
        val target = index + offset
        if (index < 0 || target !in current.indices) return
        val provider = current.removeAt(index)
        current.add(target, provider)
        customAiProviders().set(current)
    }

    fun legacyCustomAiProvider(): CustomAiProvider? {
        val selected = aiEngineProvider().get()
        val customSelected = isCustomProviderKey(selected)
        val legacyUrl = openAiBaseUrl().get().trim()
        val legacyKey = openAiApiKey().get().trim()
        val legacyModel = openAiModel().get().trim()
        val hasLegacyCustomUrl = legacyUrl.isNotBlank() && legacyUrl.trimEnd('/') != DEFAULT_OPENAI_BASE_URL
        if (!customSelected && !hasLegacyCustomUrl) return null
        return CustomAiProvider(
            id = LEGACY_CUSTOM_PROVIDER_ID,
            name = "",
            baseUrl = legacyUrl.ifBlank { DEFAULT_OPENAI_BASE_URL },
            apiKey = if (customSelected) legacyKey else "",
            model = legacyModel.ifBlank { "auto" },
        )
    }

    @Synchronized
    fun migrateLegacyAiProviderSettings() {
        val migration = preferenceStore.getString("pref_ai_profile_migration", "")
        if (migration.get() == "independent") return
        val selected = aiEngineProvider().get()
        val hasIndependentProfiles = customAiProviders().isSet() || deepSeekApiKey().isSet() || groqApiKey().isSet() ||
            deepSeekModel().isSet() || groqModel().isSet()
        val legacyKey = openAiApiKey().get().trim()
        val legacyModel = openAiModel().get().trim()
        val legacy = legacyCustomAiProvider()

        if (!hasIndependentProfiles && customAiProviders().get().isEmpty() && legacy != null) {
            val customOwnsLegacyKey = selected !in setOf("openai", "groq", "deepseek")
            val profile = if (customOwnsLegacyKey) {
                legacy.copy(
                    apiKey = legacyKey,
                    model = legacyModel.ifBlank { "auto" },
                )
            } else {
                legacy
            }
            customAiProviders().set(listOf(profile))
            openAiBaseUrl().delete()
            if (customOwnsLegacyKey) {
                if (isCustomProviderKey(selected)) aiEngineProvider().set(profile.providerKey)
                clearLegacyOpenAiCredentials()
            }
        }

        val sharedCredentials = !hasIndependentProfiles && legacyKey.isNotBlank()
        when (selected) {
            "deepseek" -> if (sharedCredentials) {
                deepSeekApiKey().set(legacyKey)
                migrateLegacyModel(deepSeekModel(), legacyModel)
                clearLegacyOpenAiCredentials()
            }
            "groq" -> if (sharedCredentials) {
                groqApiKey().set(legacyKey)
                migrateLegacyModel(groqModel(), legacyModel)
                clearLegacyOpenAiCredentials()
            }
        }

        val profiles = customAiProviders().get()
        if (selected.startsWith(CustomAiProvider.PROVIDER_PREFIX) && profiles.none { it.providerKey == selected }) {
            aiEngineProvider().set(profiles.firstOrNull()?.providerKey ?: "auto")
        } else if (selected == "custom") {
            aiEngineProvider().set(profiles.firstOrNull()?.providerKey ?: "auto")
        }
        migration.set("independent")
    }

    private fun migrateLegacyModel(modelPreference: Preference<String>, legacyModel: String) {
        if (
            legacyModel.isNotBlank() &&
            !legacyModel.equals("auto", ignoreCase = true) &&
            modelPreference.get().equals("auto", ignoreCase = true)
        ) {
            modelPreference.set(legacyModel)
        }
    }

    private fun clearLegacyOpenAiCredentials() {
        openAiApiKey().delete()
        openAiModel().delete()
        openAiBaseUrl().delete()
    }

    private fun resolvedCustomAiProviders(): List<CustomAiProvider> {
        val stored = customAiProviders().get()
        if (stored.isNotEmpty()) return stored
        return listOfNotNull(legacyCustomAiProvider())
    }

    fun customAiApiKey() = preferenceStore.getString("pref_custom_ai_api_key", "")

    fun customAiModel() = preferenceStore.getString("pref_custom_ai_model", "auto")

    fun translationEngine() = preferenceStore.getString("pref_translation_engine", "auto")

    fun translationConsentRequired() = preferenceStore.getBoolean("pref_translation_consent_required", true)

    fun contextAwareTranslation() = preferenceStore.getBoolean("pref_context_aware_translation", false)

    fun preTranslateNextChapter() = preferenceStore.getBoolean("pref_pre_translate_next_chapter", false)

    fun preTranslateNextChapterThreshold() = preferenceStore.getInt("pref_pre_translate_next_chapter_threshold", 80)

    fun readerNickname() = preferenceStore.getString("pref_reader_nickname", "")

    fun readerAvatarUri() = preferenceStore.getString("pref_reader_avatar_uri", "")

    fun equippedBadgeTitle() = preferenceStore.getString("pref_equipped_badge_title", "")

    fun streakShieldCount() = preferenceStore.getInt("pref_streak_shield_count", 1)

    fun lastDailyCheckInDate() = preferenceStore.getString("pref_sanctuary_daily_checkin_date", "")

    fun dailyCheckInDates() = preferenceStore.getStringSet("pref_sanctuary_daily_checkin_dates", emptySet())

    fun streakReminderEnabled() = preferenceStore.getBoolean("pref_sanctuary_streak_reminder", false)

    fun lastStreakReminderDate() = preferenceStore.getString("pref_sanctuary_last_streak_reminder_date", "")

    fun lastSeenLevel() = preferenceStore.getInt("pref_sanctuary_last_seen_level", 0)

    fun seenBadgeIds() = preferenceStore.getStringSet("pref_sanctuary_seen_badge_ids", emptySet())

    fun feedSourceFilter() = preferenceStore.getString("pref_feed_source_filter", "all")

    fun feedLanguageFilter() = preferenceStore.getString(
        "pref_feed_language_filter",
        java.util.Locale.getDefault().language.ifBlank { "all" },
    )

    fun feedShowSourceFeeds() = preferenceStore.getBoolean("pref_feed_show_source_feeds", true)

    fun feedSafeMode() = preferenceStore.getString("pref_feed_safe_mode", "off")

    fun feedMediaTypeFilter() = preferenceStore.getString("pref_feed_media_type", "all")

    fun feedIncludeNoData() = preferenceStore.getBoolean("pref_feed_include_no_data", true)

    fun feedHideAiDeclared() = preferenceStore.getBoolean("pref_feed_hide_ai_declared", false)

    fun feedSortOrder() = preferenceStore.getString("pref_feed_sort_order", "relevance")

    fun feedRecHalfLifeDays() = preferenceStore.getInt("pref_feed_rec_half_life_days", 30)

    fun showHeroJumpBack() = preferenceStore.getBoolean("pref_show_hero_jump_back", true)

    fun autoHideBottomBar() = preferenceStore.getBoolean("pref_auto_hide_bottom_bar", true)

    fun autoTranslateChapterOnOpen() = preferenceStore.getBoolean("pref_auto_translate_chapter_on_open", false)

    fun dynamicLibraryTheme() = preferenceStore.getBoolean("pref_dynamic_library_theme", true)

    fun dynamicLibrarySeedColor() = preferenceStore.getInt("pref_dynamic_library_seed_color", 0)

    fun enableLibraryMergeGroups() = preferenceStore.getBoolean("pref_enable_library_merge_groups", true)

    fun mangaManualUnmerges() = preferenceStore.getStringSet("pref_manga_manual_unmerges", emptySet())

    fun isManualUnmerge(first: Manga, second: Manga): Boolean =
        IgnoredDuplicatePair.contains(mangaManualUnmerges().get(), first, second)

    fun addManualUnmerge(first: Manga, second: Manga) {
        addManualUnmerges(listOf(first, second))
    }

    @Synchronized
    fun addManualUnmerges(manga: Collection<Manga>) {
        val identities = manga.map(IgnoredDuplicatePair::identity).distinct()
        if (identities.size < 2) return
        val updated = mangaManualUnmerges().get().toMutableSet()
        for (i in 0 until identities.size) {
            for (j in i + 1 until identities.size) {
                updated.add(IgnoredDuplicatePair.key(identities[i], identities[j]))
            }
        }
        mangaManualUnmerges().set(updated)
    }

    @Synchronized
    fun upgradeManualUnmerges(mangaById: Map<Long, Manga>) {
        val stored = mangaManualUnmerges().get()
        val updated = stored.mapTo(mutableSetOf()) { value ->
            val ids = IgnoredDuplicatePair.legacyIds(value) ?: return@mapTo value
            val first = mangaById[ids.first] ?: return@mapTo value
            val second = mangaById[ids.second] ?: return@mapTo value
            IgnoredDuplicatePair.key(IgnoredDuplicatePair.identity(first), IgnoredDuplicatePair.identity(second))
        }
        if (updated != stored) mangaManualUnmerges().set(updated)
    }

    @Synchronized
    fun clearManualUnmerges() {
        mangaManualUnmerges().set(emptySet())
    }

    fun isAiConfigured(): Boolean {
        val provider = aiEngineProvider().get()
        return when {
            provider == "openrouter" -> openRouterApiKey().get().isNotBlank()
            provider == "deepseek" -> deepSeekApiKey().get().isNotBlank()
            provider == "groq" -> groqApiKey().get().isNotBlank()
            provider == "openai" -> openAiApiKey().get().isNotBlank()
            provider == "custom" -> openAiBaseUrl().get().isNotBlank()
            provider.startsWith(CustomAiProvider.PROVIDER_PREFIX) ->
                customAiProviderByKey(provider)?.baseUrl?.isNotBlank() == true
            provider == "cloud" -> geminiApiKey().get().isNotBlank()
            else -> geminiApiKey().get().isNotBlank() ||
                openRouterApiKey().get().isNotBlank() ||
                deepSeekApiKey().get().isNotBlank() ||
                groqApiKey().get().isNotBlank() ||
                openAiApiKey().get().isNotBlank() ||
                customAiApiKey().get().isNotBlank() ||
                customAiProviders().get().any { it.baseUrl.isNotBlank() }
        }
    }

    private fun providerKey(id: String): String = "${CustomAiProvider.PROVIDER_PREFIX}$id"

    private fun isCustomProviderKey(provider: String): Boolean =
        provider == "custom" || provider.startsWith(CustomAiProvider.PROVIDER_PREFIX)

    companion object {
        const val CUSTOM_PROVIDERS_KEY = "pref_custom_ai_providers"
        private const val LEGACY_CUSTOM_PROVIDER_ID = "legacy"
        const val DEFAULT_OPENAI_BASE_URL = "https://api.openai.com/v1"
    }
}
