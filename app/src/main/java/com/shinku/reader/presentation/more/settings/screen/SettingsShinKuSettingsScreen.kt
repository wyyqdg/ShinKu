package com.shinku.reader.presentation.more.settings.screen

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.text.HtmlCompat
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import com.shinku.reader.core.common.i18n.stringResource
import com.shinku.reader.core.common.util.lang.withIOContext
import com.shinku.reader.core.common.util.lang.withUIContext
import com.shinku.reader.core.security.SecurityPreferences
import com.shinku.reader.data.category.SmartCategorizerJob
import com.shinku.reader.domain.ai.CustomAiProvider
import com.shinku.reader.domain.base.BasePreferences
import com.shinku.reader.domain.library.service.LibraryPreferences
import com.shinku.reader.domain.source.service.SourcePreferences
import com.shinku.reader.domain.ui.UiPreferences
import com.shinku.reader.domain.ui.model.ThemeMode
import com.shinku.reader.domain.ui.model.setAppCompatDelegateThemeMode
import com.shinku.reader.exh.debug.SettingsDebugScreen
import com.shinku.reader.exh.pref.DelegateSourcePreferences
import com.shinku.reader.exh.source.ShinKuPreferences
import com.shinku.reader.exh.util.toAnnotatedString
import com.shinku.reader.i18n.MR
import com.shinku.reader.i18n.sy.SYMR
import com.shinku.reader.presentation.core.i18n.pluralStringResource
import com.shinku.reader.presentation.core.i18n.stringResource
import com.shinku.reader.presentation.core.util.collectAsState
import com.shinku.reader.presentation.more.components.ReaderIdentityDialog
import com.shinku.reader.presentation.more.settings.Preference
import com.shinku.reader.presentation.more.settings.screen.appearance.AppLanguageScreen
import com.shinku.reader.presentation.more.settings.widget.ActiveCustomAiProviderPreferences
import com.shinku.reader.presentation.more.settings.widget.AddCustomAiProviderDialog
import com.shinku.reader.presentation.more.settings.widget.AiConnectionStatusCard
import com.shinku.reader.presentation.more.settings.widget.AiCredentialState
import com.shinku.reader.presentation.more.settings.widget.AiSetupHelper
import com.shinku.reader.presentation.more.settings.widget.AiTestState
import com.shinku.reader.presentation.more.settings.widget.AppThemeModePreferenceWidget
import com.shinku.reader.presentation.more.settings.widget.AppThemePreferenceWidget
import com.shinku.reader.presentation.more.stats.badgeDisplayName
import com.shinku.reader.ui.browse.migration.dead.DeadSourceScannerScreen
import com.shinku.reader.ui.browse.migration.failed.FailedUpdatesMigrationScreen
import com.shinku.reader.ui.category.CategoryUpdateScheduleScreen
import com.shinku.reader.ui.category.SmartCategorizerScreen
import com.shinku.reader.ui.diagnostics.AppDiagnosticsScreen
import com.shinku.reader.ui.notification.WebhookSettingsScreen
import com.shinku.reader.ui.reader.setting.ReaderBottomButton
import com.shinku.reader.ui.reader.setting.ReaderPreferences
import com.shinku.reader.ui.reader.viewer.pager.PagerConfig
import com.shinku.reader.ui.sourcehealth.SourceHealthScreen
import com.shinku.reader.util.system.toast
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.source.AndroidSourceManager
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableMap
import kotlinx.collections.immutable.toPersistentList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

object SettingsShinKuSettingsScreen : SearchableSettings {
    private const val ADD_CUSTOM_PROVIDER_ENTRY = "__add_custom_provider__"

    @Composable
    @ReadOnlyComposable
    override fun getTitleRes() = MR.strings.action_configure_features

    @Composable
    override fun androidx.compose.foundation.layout.RowScope.AppBarAction() {
        val navigator = LocalNavigator.currentOrThrow
        androidx.compose.material3.IconButton(onClick = { navigator.push(SettingsSearchScreen()) }) {
            androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Outlined.Search, stringResource(MR.strings.action_search))
        }
    }

    @Composable
    override fun getPreferences(): List<Preference> {
        val navigator = LocalNavigator.currentOrThrow
        return ShinKuSettingsSection.entries.map { section ->
            Preference.PreferenceItem.CustomPreference(title = stringResource(section.titleRes)) {
                androidx.compose.material3.Surface(
                    modifier = androidx.compose.ui.Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                    shape = com.shinku.reader.presentation.core.theme.SanctuaryShapes.card,
                    color = androidx.compose.material3.MaterialTheme.colorScheme.surfaceContainerLow,
                    border = androidx.compose.foundation.BorderStroke(
                        1.dp,
                        androidx.compose.material3.MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                    ),
                ) {
                    com.shinku.reader.presentation.more.components.CommandRowItem(
                        title = stringResource(section.titleRes),
                        subtitle = stringResource(section.summaryRes),
                        icon = section.icon,
                        onClick = { navigator.push(ShinKuSettingsSectionScreen(section)) },
                    )
                }
            }
        } + Preference.PreferenceItem.InfoPreference(stringResource(MR.strings.settings_save_automatically))
    }

    @Composable
    fun getSectionPreferences(section: ShinKuSettingsSection): List<Preference> {
        val shinkuPreferences = remember { Injekt.get<ShinKuPreferences>() }
        val libraryPreferences = remember { Injekt.get<LibraryPreferences>() }
        val basePreferences = remember { Injekt.get<BasePreferences>() }
        val readerPreferences = remember { Injekt.get<ReaderPreferences>() }
        val sourcePreferences = remember { Injekt.get<SourcePreferences>() }
        val uiPreferences = remember { Injekt.get<UiPreferences>() }
        val securityPreferences = remember { Injekt.get<SecurityPreferences>() }
        val delegateSourcePreferences = remember { Injekt.get<DelegateSourcePreferences>() }

        return when (section) {
            ShinKuSettingsSection.AI -> listOf(getGeminiGroup(shinkuPreferences), getTranslationGroup(shinkuPreferences))
            ShinKuSettingsSection.READING -> listOf(
                getImmersionGroup(shinkuPreferences, readerPreferences),
                getReaderEnhancementsGroup(readerPreferences),
                getNavigationGroup(uiPreferences, shinkuPreferences),
                getInterfaceGroup(uiPreferences, shinkuPreferences),
                getBrowsingGroup(sourcePreferences, uiPreferences),
                getLibraryGroup(libraryPreferences, shinkuPreferences),
            )
            ShinKuSettingsSection.PERFORMANCE -> listOf(getPerformanceGroup(shinkuPreferences, basePreferences))
            ShinKuSettingsSection.MAINTENANCE -> listOf(getMaintenanceToolsGroup())
            ShinKuSettingsSection.ADVANCED -> listOf(
                getSecurityDebugGroup(securityPreferences, sourcePreferences, delegateSourcePreferences),
                getAdvancedFeaturesGroup(readerPreferences, sourcePreferences),
            )
        }
    }

    @Composable
    private fun getMaintenanceToolsGroup(): Preference.PreferenceGroup {
        val context = LocalContext.current
        val navigator = LocalNavigator.currentOrThrow
        return Preference.PreferenceGroup(
            title = stringResource(MR.strings.shinku_settings_maintenance_tools_title),
            preferenceItems = persistentListOf(
                Preference.PreferenceItem.TextPreference(
                    title = stringResource(MR.strings.webhook_settings_title),
                    onClick = { navigator.push(WebhookSettingsScreen()) },
                ),
                Preference.PreferenceItem.TextPreference(
                    title = stringResource(MR.strings.pref_smart_categorizer),
                    subtitle = stringResource(MR.strings.pref_smart_categorizer_summary),
                    onClick = { navigator.push(SmartCategorizerScreen()) },
                ),
                Preference.PreferenceItem.TextPreference(
                    title = stringResource(MR.strings.dead_source_scanner_title),
                    subtitle = stringResource(MR.strings.dead_source_scanner_summary),
                    onClick = { navigator.push(DeadSourceScannerScreen()) },
                ),
                Preference.PreferenceItem.TextPreference(
                    title = stringResource(MR.strings.failed_updates_migration_title),
                    subtitle = stringResource(MR.strings.failed_updates_migration_summary),
                    onClick = { navigator.push(FailedUpdatesMigrationScreen()) },
                ),
                Preference.PreferenceItem.TextPreference(
                    title = stringResource(MR.strings.diagnostics_open_source_health),
                    subtitle = stringResource(MR.strings.shinku_source_health_summary),
                    onClick = { navigator.push(SourceHealthScreen()) },
                ),
                Preference.PreferenceItem.TextPreference(
                    title = stringResource(MR.strings.diagnostics_title),
                    subtitle = stringResource(MR.strings.diagnostics_subtitle),
                    onClick = { navigator.push(AppDiagnosticsScreen()) },
                ),
            ),
        )
    }

    @Composable
    private fun getPerformanceGroup(
        shinkuPreferences: ShinKuPreferences,
        basePreferences: BasePreferences,
    ): Preference.PreferenceGroup {
        return Preference.PreferenceGroup(
            title = stringResource(MR.strings.shinku_settings_performance_group),
            preferenceItems = persistentListOf(
                Preference.PreferenceItem.SwitchPreference(
                    preference = basePreferences.highRefreshRate(),
                    icon = Icons.Outlined.Speed,
                    title = stringResource(MR.strings.pref_high_refresh_rate),
                    subtitle = stringResource(MR.strings.pref_high_refresh_rate_summary),
                ),
                Preference.PreferenceItem.CustomPreference(
                    title = stringResource(MR.strings.pref_performance_mode),
                ) {
                    PerformanceModeSelector(basePreferences.performanceMode())
                },
                Preference.PreferenceItem.SwitchPreference(
                    preference = shinkuPreferences.aiUpscaling(),
                    icon = Icons.Outlined.AutoAwesome,
                    title = stringResource(MR.strings.shinku_enhanced_scaling),
                    subtitle = stringResource(MR.strings.shinku_enhanced_scaling_summary),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = shinkuPreferences.predictiveLoading(),
                    icon = Icons.Outlined.Layers,
                    title = stringResource(SYMR.strings.pref_predictive_loading),
                    subtitle = stringResource(SYMR.strings.pref_predictive_loading_summary),
                ),
            ),
        )
    }

    @Composable
    private fun getGeminiGroup(shinkuPreferences: ShinKuPreferences): Preference.PreferenceGroup {
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        val networkHelper = remember { Injekt.get<NetworkHelper>() }
        val aiEngineRegistry = remember { Injekt.get<com.shinku.reader.domain.ai.AiEngineRegistry>() }
        val openAiEngine = remember { aiEngineRegistry.getOpenAiCompatibleEngine() }
        var addCustomProviderVisible by remember { mutableStateOf(false) }

        LaunchedEffect(Unit) {
            shinkuPreferences.migrateLegacyAiProviderSettings()
        }

        val aiEngineProviderPref = shinkuPreferences.aiEngineProvider()
        val rawProvider by aiEngineProviderPref.collectAsState()
        val storedCustomProviders by shinkuPreferences.customAiProviders().collectAsState()
        val customProviders = if (storedCustomProviders.isEmpty()) {
            listOfNotNull(shinkuPreferences.legacyCustomAiProvider())
        } else {
            storedCustomProviders
        }
        LaunchedEffect(rawProvider, customProviders) {
            if (rawProvider == "custom" && customProviders.isNotEmpty()) {
                aiEngineProviderPref.set(customProviders.first().providerKey)
            }
        }
        val activeCustomProvider = when {
            rawProvider == "custom" -> customProviders.firstOrNull()
            rawProvider.startsWith(CustomAiProvider.PROVIDER_PREFIX) ->
                customProviders.firstOrNull { it.providerKey == rawProvider }
            else -> null
        }
        val activeProvider = if (rawProvider == "custom" && activeCustomProvider != null) {
            activeCustomProvider.providerKey
        } else {
            rawProvider
        }
        val isCustomProvider = activeProvider == "custom" ||
            activeProvider.startsWith(CustomAiProvider.PROVIDER_PREFIX)
        val isOpenAiCompatibleProvider = isCustomProvider ||
            activeProvider in listOf("openrouter", "deepseek", "groq", "openai")

        val geminiKey by shinkuPreferences.geminiApiKey().collectAsState()
        val geminiModel by shinkuPreferences.geminiModel().collectAsState()
        val openRouterKey by shinkuPreferences.openRouterApiKey().collectAsState()
        val openRouterModel by shinkuPreferences.openRouterModel().collectAsState()
        val deepSeekKey by shinkuPreferences.deepSeekApiKey().collectAsState()
        val deepSeekModel by shinkuPreferences.deepSeekModel().collectAsState()
        val groqKey by shinkuPreferences.groqApiKey().collectAsState()
        val groqModel by shinkuPreferences.groqModel().collectAsState()
        val openAiKey by shinkuPreferences.openAiApiKey().collectAsState()
        val openAiModel by shinkuPreferences.openAiModel().collectAsState()
        val legacyCustomUrl by shinkuPreferences.openAiBaseUrl().collectAsState()
        val translationEngine by shinkuPreferences.translationEngine().collectAsState()

        val activeKey: String
        val activeModel: String
        val activeUrl: String
        when {
            activeCustomProvider != null -> {
                activeKey = activeCustomProvider.apiKey
                activeModel = activeCustomProvider.model
                activeUrl = activeCustomProvider.baseUrl
            }
            activeProvider == "custom" -> {
                activeKey = openAiKey
                activeModel = openAiModel
                activeUrl = legacyCustomUrl
            }
            activeProvider == "openrouter" -> {
                activeKey = openRouterKey
                activeModel = openRouterModel
                activeUrl = "https://openrouter.ai/api/v1"
            }
            activeProvider == "deepseek" -> {
                activeKey = deepSeekKey
                activeModel = deepSeekModel
                activeUrl = "https://api.deepseek.com/v1"
            }
            activeProvider == "groq" -> {
                activeKey = groqKey
                activeModel = groqModel
                activeUrl = "https://api.groq.com/openai/v1"
            }
            activeProvider == "openai" -> {
                activeKey = openAiKey
                activeModel = openAiModel
                activeUrl = ShinKuPreferences.DEFAULT_OPENAI_BASE_URL
            }
            else -> {
                activeKey = geminiKey
                activeModel = geminiModel
                activeUrl = ""
            }
        }

        var testState by remember(activeProvider, activeKey, activeModel, activeUrl) { mutableStateOf(AiTestState.UNTESTED) }
        var testDetail by remember(activeProvider, activeKey, activeModel, activeUrl) { mutableStateOf<String?>(null) }
        val rawSetupSnapshot = remember(activeProvider, activeKey, activeModel, activeUrl, translationEngine) {
            AiSetupHelper.buildSnapshot(
                provider = activeProvider,
                apiKey = activeKey,
                model = activeModel,
                baseUrl = activeUrl,
                translationEngine = translationEngine,
            )
        }
        val customFallbackLabel = stringResource(MR.strings.shinku_ai_provider_short_custom)
        val providerLabel = activeCustomProvider?.let { provider ->
            provider.name.trim().ifBlank { customFallbackLabel }
        } ?: when {
            isCustomProvider -> customFallbackLabel
            activeProvider == "auto" -> stringResource(MR.strings.shinku_ai_provider_short_auto)
            activeProvider == "openrouter" -> "OpenRouter"
            activeProvider == "deepseek" -> "DeepSeek"
            activeProvider == "groq" -> "Groq"
            activeProvider == "openai" -> "OpenAI"
            else -> "Google Gemini"
        }
        val hasCloudCredentials = rawSetupSnapshot.credentialState == AiCredentialState.CONFIGURED ||
            rawSetupSnapshot.credentialState == AiCredentialState.OPTIONAL_LOCAL
        val setupSnapshot = rawSetupSnapshot.copy(
            providerLabel = providerLabel,
            credentialSummary = when (rawSetupSnapshot.credentialState) {
                AiCredentialState.CONFIGURED -> stringResource(
                    MR.strings.shinku_ai_credential_saved,
                    AiSetupHelper.maskApiKey(activeKey),
                )
                AiCredentialState.MISSING_KEY -> stringResource(MR.strings.shinku_ai_credential_missing_key)
                AiCredentialState.MISSING_BASE_URL -> stringResource(MR.strings.shinku_ai_credential_missing_base_url)
                AiCredentialState.OPTIONAL_LOCAL -> stringResource(MR.strings.shinku_ai_credential_local)
            },
            modelSummary = if (rawSetupSnapshot.modelSummary.equals("Auto", ignoreCase = true)) {
                stringResource(MR.strings.shinku_ai_model_auto)
            } else {
                rawSetupSnapshot.modelSummary
            },
            discoverySummary = if (hasCloudCredentials) {
                stringResource(MR.strings.shinku_ai_discovery_ready)
            } else {
                stringResource(MR.strings.shinku_ai_discovery_inactive)
            },
            translationSummary = when (translationEngine) {
                "mlkit" -> stringResource(MR.strings.shinku_ai_translation_mlkit)
                "gemini_cloud" -> if (hasCloudCredentials) {
                    stringResource(MR.strings.shinku_ai_translation_cloud_ready)
                } else {
                    stringResource(MR.strings.shinku_ai_translation_cloud_missing)
                }
                else -> if (hasCloudCredentials) {
                    stringResource(MR.strings.shinku_ai_translation_auto_ready)
                } else {
                    stringResource(MR.strings.shinku_ai_translation_auto_no_key)
                }
            },
        )

        val autoProviderLabel = stringResource(MR.strings.shinku_ai_provider_auto)
        val geminiProviderLabel = stringResource(MR.strings.shinku_ai_provider_gemini)
        val openRouterProviderLabel = stringResource(MR.strings.shinku_ai_provider_openrouter)
        val deepSeekProviderLabel = stringResource(MR.strings.shinku_ai_provider_deepseek)
        val groqProviderLabel = stringResource(MR.strings.shinku_ai_provider_groq)
        val openAiProviderLabel = stringResource(MR.strings.shinku_ai_provider_openai)
        val customProviderLabel = stringResource(MR.strings.shinku_ai_provider_custom)
        val addCustomProviderLabel = "+ " + stringResource(MR.strings.shinku_custom_provider_add)
        val providerEntries = buildMap<String, String> {
            put("auto", autoProviderLabel)
            put("cloud", geminiProviderLabel)
            put("openrouter", openRouterProviderLabel)
            put("deepseek", deepSeekProviderLabel)
            put("groq", groqProviderLabel)
            put("openai", openAiProviderLabel)
            customProviders.forEach { provider ->
                put(provider.providerKey, provider.name.trim().ifBlank { customFallbackLabel })
            }
            put(ADD_CUSTOM_PROVIDER_ENTRY, addCustomProviderLabel)
            if (rawProvider == "custom") {
                put("custom", customProviderLabel)
            }
            if (
                rawProvider.startsWith(CustomAiProvider.PROVIDER_PREFIX) &&
                activeCustomProvider == null
            ) {
                put(rawProvider, customProviderLabel)
            }
        }.toImmutableMap()
        val fetchModels: suspend (String, String) -> Result<List<String>> = { baseUrl, apiKey ->
            openAiEngine?.listModels(baseUrl, apiKey)
                ?: Result.failure(IllegalStateException("OpenAI-compatible engine is unavailable"))
        }

        val items = buildList<Preference.PreferenceItem<out Any, out Any>> {
            add(
                Preference.PreferenceItem.ListPreference(
                    preference = aiEngineProviderPref,
                    title = stringResource(MR.strings.shinku_ai_engine_provider),
                    subtitle = stringResource(MR.strings.shinku_ai_engine_provider_summary),
                    entries = providerEntries,
                    onValueChanged = { value ->
                        if (value == ADD_CUSTOM_PROVIDER_ENTRY) {
                            addCustomProviderVisible = true
                            false
                        } else {
                            true
                        }
                    },
                ),
            )

            when {
                activeProvider == "openrouter" -> {
                    add(
                        Preference.PreferenceItem.EditTextPreference(
                            preference = shinkuPreferences.openRouterApiKey(),
                            isSensitive = true,
                            title = stringResource(MR.strings.shinku_openrouter_api_key),
                            subtitle = stringResource(MR.strings.shinku_openrouter_api_key_summary),
                        ),
                    )
                    add(
                        Preference.PreferenceItem.ListPreference(
                            preference = shinkuPreferences.openRouterModel(),
                            title = stringResource(MR.strings.shinku_openrouter_model),
                            subtitle = stringResource(MR.strings.shinku_openrouter_model_summary),
                            entries = persistentMapOf(
                                "auto" to stringResource(MR.strings.shinku_or_model_auto),
                                "google/gemini-2.0-flash-001" to stringResource(MR.strings.shinku_or_model_gemini_flash),
                                "anthropic/claude-3.5-sonnet" to stringResource(MR.strings.shinku_or_model_claude_sonnet),
                                "anthropic/claude-3-haiku" to stringResource(MR.strings.shinku_or_model_claude_haiku),
                                "deepseek/deepseek-chat" to stringResource(MR.strings.shinku_or_model_deepseek_v3),
                                "deepseek/deepseek-r1" to stringResource(MR.strings.shinku_or_model_deepseek_r1),
                                "openai/gpt-4o-mini" to stringResource(MR.strings.shinku_or_model_gpt4o_mini),
                                "openai/gpt-4o" to stringResource(MR.strings.shinku_or_model_gpt4o),
                                "meta-llama/llama-3.3-70b-instruct" to "Llama 3.3 70B",
                                "meta-llama/llama-3.3-70b-instruct:free" to stringResource(MR.strings.shinku_or_model_llama_free),
                            ),
                        ),
                    )
                }
                activeProvider == "deepseek" -> {
                    add(
                        Preference.PreferenceItem.EditTextPreference(
                            preference = shinkuPreferences.deepSeekApiKey(),
                            isSensitive = true,
                            title = stringResource(MR.strings.shinku_deepseek_api_key),
                            subtitle = stringResource(MR.strings.shinku_deepseek_api_key_summary),
                        ),
                    )
                    add(
                        Preference.PreferenceItem.ListPreference(
                            preference = shinkuPreferences.deepSeekModel(),
                            title = stringResource(MR.strings.shinku_deepseek_model),
                            subtitle = stringResource(MR.strings.shinku_deepseek_model_summary),
                            entries = persistentMapOf(
                                "auto" to stringResource(MR.strings.shinku_deepseek_model_auto),
                                "deepseek-chat" to "DeepSeek Chat (V3)",
                                "deepseek-reasoner" to "DeepSeek Reasoner (R1)",
                            ),
                        ),
                    )
                }
                activeProvider == "groq" -> {
                    add(
                        Preference.PreferenceItem.EditTextPreference(
                            preference = shinkuPreferences.groqApiKey(),
                            isSensitive = true,
                            title = stringResource(MR.strings.shinku_groq_api_key),
                            subtitle = stringResource(MR.strings.shinku_groq_api_key_summary),
                        ),
                    )
                    add(
                        Preference.PreferenceItem.ListPreference(
                            preference = shinkuPreferences.groqModel(),
                            title = stringResource(MR.strings.shinku_groq_model),
                            subtitle = stringResource(MR.strings.shinku_groq_model_summary),
                            entries = persistentMapOf(
                                "auto" to stringResource(MR.strings.shinku_groq_model_auto),
                                "llama-3.3-70b-versatile" to "Llama 3.3 70B Versatile",
                                "llama-3.1-8b-instant" to "Llama 3.1 8B Instant (Instant)",
                                "mixtral-8x7b-32768" to "Mixtral 8x7B",
                            ),
                        ),
                    )
                }
                activeProvider == "openai" -> {
                    add(
                        Preference.PreferenceItem.EditTextPreference(
                            preference = shinkuPreferences.openAiApiKey(),
                            isSensitive = true,
                            title = stringResource(MR.strings.shinku_openai_api_key),
                            subtitle = stringResource(MR.strings.shinku_openai_api_key_summary),
                        ),
                    )
                    add(
                        Preference.PreferenceItem.ListPreference(
                            preference = shinkuPreferences.openAiModel(),
                            title = stringResource(MR.strings.shinku_openai_model),
                            subtitle = stringResource(MR.strings.shinku_openai_model_summary),
                            entries = persistentMapOf(
                                "auto" to stringResource(MR.strings.shinku_openai_model_auto),
                                "gpt-4o-mini" to stringResource(MR.strings.shinku_openai_model_gpt4o_mini),
                                "gpt-4o" to stringResource(MR.strings.shinku_openai_model_gpt4o),
                            ),
                        ),
                    )
                }
                isCustomProvider -> {
                    val customProvider = activeCustomProvider
                    if (customProvider != null) {
                        val customIndex = customProviders.indexOfFirst { it.id == customProvider.id }
                        add(
                            Preference.PreferenceItem.CustomPreference(title = "") {
                                ActiveCustomAiProviderPreferences(
                                    provider = customProvider,
                                    canMoveUp = customIndex > 0,
                                    canMoveDown = customIndex >= 0 && customIndex < customProviders.lastIndex,
                                    onUpdate = { shinkuPreferences.upsertCustomAiProvider(it) },
                                    onMoveUp = { shinkuPreferences.moveCustomAiProvider(customProvider.id, -1) },
                                    onMoveDown = { shinkuPreferences.moveCustomAiProvider(customProvider.id, 1) },
                                    onDelete = { shinkuPreferences.deleteCustomAiProvider(customProvider.id) },
                                    fetchModels = fetchModels,
                                )
                            },
                        )
                    } else {
                        add(
                            Preference.PreferenceItem.InfoPreference(
                                stringResource(MR.strings.shinku_custom_provider_no_providers),
                            ),
                        )
                    }
                }
                else -> {
                    // "cloud" or "auto" (Gemini)
                    add(
                        Preference.PreferenceItem.EditTextPreference(
                            preference = shinkuPreferences.geminiApiKey(),
                            isSensitive = true,
                            title = stringResource(MR.strings.pref_gemini_api_key),
                            subtitle = stringResource(MR.strings.pref_gemini_api_key_summary),
                        ),
                    )
                    addAll(
                        com.shinku.reader.presentation.more.settings.widget.geminiModelPreferences(
                            modelPreference = shinkuPreferences.geminiModel(),
                            apiKey = activeKey,
                            autoLoad = LocalNavigator.current?.lastItem == ShinKuSettingsSectionScreen(ShinKuSettingsSection.AI),
                            loadModels = { key, refresh ->
                                withIOContext {
                                    com.shinku.reader.domain.ai.GeminiApi(networkHelper.client).listTextModels(key, refresh)
                                }
                            },
                        ),
                    )
                }
            }

            if (!isCustomProvider || activeCustomProvider != null) {
                add(
                    Preference.PreferenceItem.CustomPreference(
                        title = stringResource(MR.strings.connection_test),
                    ) {
                        AiConnectionStatusCard(
                            snapshot = setupSnapshot,
                            testState = testState,
                            testDetail = testDetail,
                            onTestConnection = {
                                if (testState == AiTestState.TESTING) return@AiConnectionStatusCard
                                val hasAutoOpenAiFallback =
                                    aiEngineProvider == "auto" &&
                                        activeKey.isBlank() &&
                                        (
                                            shinkuPreferences.openRouterApiKey().get().isNotBlank() ||
                                                shinkuPreferences.openAiApiKey().get().isNotBlank() ||
                                                shinkuPreferences.deepSeekApiKey().get().isNotBlank() ||
                                                shinkuPreferences.groqApiKey().get().isNotBlank()
                                            )
                                when (setupSnapshot.credentialState) {
                                    AiCredentialState.MISSING_BASE_URL -> {
                                        val msg = context.stringResource(MR.strings.shinku_ai_missing_base_url_for_test)
                                        testState = AiTestState.FAILED
                                        testDetail = msg
                                        context.toast(msg)
                                        return@AiConnectionStatusCard
                                    }
                                    AiCredentialState.MISSING_KEY -> {
                                        if (!hasAutoOpenAiFallback) {
                                            val msg = context.stringResource(
                                                MR.strings.shinku_ai_missing_key_for_test,
                                                setupSnapshot.providerLabel,
                                            )
                                            testState = AiTestState.FAILED
                                            testDetail = msg
                                            context.toast(msg)
                                            return@AiConnectionStatusCard
                                        }
                                    }
                                    AiCredentialState.CONFIGURED, AiCredentialState.OPTIONAL_LOCAL -> Unit
                                }

                                testState = AiTestState.TESTING
                                testDetail = null
                                scope.launch {
                                    try {
                                        val startTime = System.currentTimeMillis()
                                        if (isOpenAiCompatibleProvider || hasAutoOpenAiFallback) {
                                            val result = withIOContext {
                                                val engine = aiEngineRegistry.getActiveEngine()
                                                engine.generateText("Respond with 'OK'")
                                            }
                                            val latency = System.currentTimeMillis() - startTime
                                            if (result.isSuccess) {
                                                val detail = context.stringResource(
                                                    MR.strings.shinku_ai_test_success,
                                                    setupSnapshot.providerLabel,
                                                    setupSnapshot.modelSummary,
                                                    latency,
                                                )
                                                testState = AiTestState.CONNECTED
                                                testDetail = detail
                                                context.toast(detail)
                                            } else {
                                                val detail = formatAiActionableError(
                                                    context,
                                                    result.exceptionOrNull()?.message,
                                                    activeKey,
                                                    activeProvider,
                                                    setupSnapshot.providerLabel,
                                                )
                                                testState = AiTestState.FAILED
                                                testDetail = detail
                                                context.toast(context.stringResource(MR.strings.api_key_test_failed, detail))
                                            }
                                        } else {
                                            val apiKey = shinkuPreferences.geminiApiKey().get().trim()
                                            val (isSuccess, rawDetail) = testGeminiConnection(
                                                context,
                                                networkHelper,
                                                apiKey,
                                                shinkuPreferences.geminiModel().get().trim(),
                                                setupSnapshot.providerLabel,
                                            )
                                            if (isSuccess) {
                                                val detail = AiSetupHelper.redactSecret(rawDetail, apiKey)
                                                testState = AiTestState.CONNECTED
                                                testDetail = detail
                                                context.toast(detail)
                                            } else {
                                                val detail = formatAiActionableError(
                                                    context,
                                                    rawDetail,
                                                    apiKey,
                                                    activeProvider,
                                                    setupSnapshot.providerLabel,
                                                )
                                                testState = AiTestState.FAILED
                                                testDetail = detail
                                                context.toast(context.stringResource(MR.strings.api_key_test_failed, detail))
                                            }
                                        }
                                    } catch (e: kotlinx.coroutines.CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        val detail = formatAiActionableError(
                                            context,
                                            e.message,
                                            activeKey,
                                            activeProvider,
                                            setupSnapshot.providerLabel,
                                        )
                                        testState = AiTestState.FAILED
                                        testDetail = detail
                                        context.toast(context.stringResource(MR.strings.api_key_test_failed, detail))
                                    }
                                }
                            },
                        )
                    },
                )
            }
        }

        if (addCustomProviderVisible) {
            AddCustomAiProviderDialog(
                fetchModels = fetchModels,
                onDismiss = { addCustomProviderVisible = false },
                onSave = { provider ->
                    shinkuPreferences.upsertCustomAiProvider(provider)
                    aiEngineProviderPref.set(provider.providerKey)
                    addCustomProviderVisible = false
                },
            )
        }

        return Preference.PreferenceGroup(
            title = stringResource(MR.strings.shinku_settings_ai_title),
            preferenceItems = items.toPersistentList(),
        )
    }

    private suspend fun testGeminiConnection(
        context: android.content.Context,
        networkHelper: NetworkHelper,
        apiKey: String,
        rawModel: String,
        providerLabel: String,
    ): Pair<Boolean, String> = withIOContext {
        val startTime = System.currentTimeMillis()
        try {
            val result = com.shinku.reader.domain.ai.GeminiApi(networkHelper.client).testConnection(apiKey, rawModel)
            Pair(
                true,
                context.stringResource(
                    MR.strings.shinku_ai_test_success,
                    providerLabel,
                    result.model,
                    System.currentTimeMillis() - startTime,
                ),
            )
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Pair(false, e.message.orEmpty())
        }
    }

    private fun formatAiActionableError(
        context: android.content.Context,
        rawMessage: String?,
        secret: String,
        provider: String,
        providerLabel: String,
    ): String {
        val sanitized = AiSetupHelper.redactSecret(rawMessage.orEmpty(), secret)
        val lower = sanitized.lowercase()
        val isCustom = AiSetupHelper.isCustomProvider(provider)
        return when {
            "401" in lower ||
                "403" in lower ||
                "unauthorized" in lower ||
                "invalid api key" in lower ||
                "api_key_invalid" in lower ||
                "incorrect api key" in lower -> {
                context.stringResource(MR.strings.shinku_ai_error_auth, providerLabel)
            }

            "429" in lower ||
                "rate limit" in lower ||
                "quota" in lower ||
                "resource_exhausted" in lower -> {
                context.stringResource(MR.strings.shinku_ai_error_rate_limit)
            }

            "404" in lower || ("model" in lower && "not found" in lower) -> {
                context.stringResource(
                    if (isCustom) {
                        MR.strings.shinku_ai_error_model_not_found_custom
                    } else {
                        MR.strings.shinku_ai_error_model_not_found
                    },
                )
            }

            "timeout" in lower ||
                "timed out" in lower ||
                "unknownhost" in lower ||
                "unable to resolve host" in lower ||
                "failed to connect" in lower ||
                "connectexception" in lower -> {
                context.stringResource(
                    if (isCustom) {
                        MR.strings.shinku_ai_error_network_custom
                    } else {
                        MR.strings.shinku_ai_error_network
                    },
                    providerLabel,
                )
            }

            else -> sanitized.ifBlank {
                context.stringResource(MR.strings.shinku_ai_error_connection_failed)
            }
        }
    }

    @Composable
    private fun getTranslationGroup(shinkuPreferences: ShinKuPreferences): Preference.PreferenceGroup {
        val scope = rememberCoroutineScope()
        val context = LocalContext.current
        return Preference.PreferenceGroup(
            title = stringResource(MR.strings.shinku_settings_translation_title),
            preferenceItems = persistentListOf(
                Preference.PreferenceItem.SwitchPreference(
                    preference = shinkuPreferences.liveTranslation(),
                    title = stringResource(MR.strings.pref_live_translation),
                    subtitle = stringResource(MR.strings.pref_live_translation_summary),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = shinkuPreferences.translationConsentRequired(),
                    title = stringResource(MR.strings.shinku_translation_consent_required_title),
                    subtitle = stringResource(MR.strings.shinku_translation_consent_required_summary),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = shinkuPreferences.contextAwareTranslation(),
                    title = stringResource(MR.strings.shinku_context_translation_title),
                    subtitle = stringResource(MR.strings.shinku_context_translation_summary),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = shinkuPreferences.preTranslateNextChapter(),
                    title = stringResource(MR.strings.shinku_pre_translate_next_chapter_title),
                    subtitle = stringResource(MR.strings.shinku_pre_translate_next_chapter_summary),
                ),
                Preference.PreferenceItem.ListPreference(
                    preference = shinkuPreferences.preTranslateNextChapterThreshold(),
                    title = stringResource(MR.strings.shinku_pre_translate_next_chapter_threshold),
                    subtitle = stringResource(MR.strings.shinku_pre_translate_next_chapter_threshold_summary, "%s"),
                    entries = persistentMapOf(
                        50 to "50%",
                        60 to "60%",
                        70 to "70%",
                        80 to "80%",
                        90 to "90%",
                        95 to "95%",
                    ),
                ),
                Preference.PreferenceItem.ListPreference(
                    preference = shinkuPreferences.translationSourceLanguage(),
                    title = stringResource(MR.strings.shinku_translation_source_language),
                    subtitle = stringResource(MR.strings.shinku_translation_source_language_summary),
                    entries = persistentMapOf(
                        "Auto-Detect" to stringResource(MR.strings.lang_auto_detect),
                        "Japanese" to stringResource(MR.strings.lang_japanese),
                        "Chinese" to stringResource(MR.strings.lang_chinese),
                        "Korean" to stringResource(MR.strings.lang_korean),
                        "English" to stringResource(MR.strings.lang_english),
                        "Spanish" to stringResource(MR.strings.lang_spanish),
                        "French" to stringResource(MR.strings.lang_french),
                        "German" to stringResource(MR.strings.lang_german),
                        "Portuguese" to stringResource(MR.strings.lang_portuguese),
                        "Italian" to stringResource(MR.strings.lang_italian),
                        "Russian" to stringResource(MR.strings.lang_russian),
                        "Indonesian" to stringResource(MR.strings.lang_indonesian),
                        "Vietnamese" to stringResource(MR.strings.lang_vietnamese),
                        "Thai" to stringResource(MR.strings.lang_thai),
                        "Tagalog" to stringResource(MR.strings.lang_tagalog),
                        "Arabic" to stringResource(MR.strings.lang_arabic),
                    ),
                ),
                Preference.PreferenceItem.ListPreference(
                    preference = shinkuPreferences.translationTargetLanguage(),
                    title = stringResource(MR.strings.shinku_translation_target_language),
                    subtitle = stringResource(MR.strings.shinku_translation_target_language_summary),
                    entries = persistentMapOf(
                        "English" to stringResource(MR.strings.lang_english),
                        "Japanese" to stringResource(MR.strings.lang_japanese),
                        "Chinese (Simplified)" to stringResource(MR.strings.lang_chinese_simplified),
                        "Chinese (Traditional)" to stringResource(MR.strings.lang_chinese_traditional),
                        "Korean" to stringResource(MR.strings.lang_korean),
                        "Spanish" to stringResource(MR.strings.lang_spanish),
                        "French" to stringResource(MR.strings.lang_french),
                        "German" to stringResource(MR.strings.lang_german),
                        "Portuguese" to stringResource(MR.strings.lang_portuguese),
                        "Italian" to stringResource(MR.strings.lang_italian),
                        "Russian" to stringResource(MR.strings.lang_russian),
                        "Indonesian" to stringResource(MR.strings.lang_indonesian),
                        "Vietnamese" to stringResource(MR.strings.lang_vietnamese),
                        "Thai" to stringResource(MR.strings.lang_thai),
                        "Tagalog" to stringResource(MR.strings.lang_tagalog),
                        "Arabic" to stringResource(MR.strings.lang_arabic),
                    ),
                ),
                Preference.PreferenceItem.ListPreference(
                    preference = shinkuPreferences.translationEngine(),
                    title = stringResource(MR.strings.shinku_translation_engine),
                    subtitle = stringResource(MR.strings.shinku_translation_engine_summary),
                    entries = persistentMapOf(
                        "auto" to stringResource(MR.strings.shinku_translation_engine_auto),
                        "gemini_cloud" to stringResource(MR.strings.shinku_translation_engine_cloud),
                        "mlkit" to stringResource(MR.strings.shinku_translation_engine_mlkit),
                    ),
                ),
                Preference.PreferenceItem.TextPreference(
                    title = stringResource(MR.strings.shinku_clear_translation_cache),
                    subtitle = stringResource(MR.strings.shinku_clear_translation_cache_summary),
                    onClick = {
                        scope.launch {
                            withContext(Dispatchers.IO) { com.shinku.reader.ui.reader.model.TranslationCache.clear() }
                            context.toast(context.stringResource(MR.strings.shinku_translation_cache_cleared))
                        }
                    },
                ),
            ),
        )
    }

    @Composable
    private fun getImmersionGroup(
        shinkuPreferences: ShinKuPreferences,
        readerPreferences: ReaderPreferences,
    ): Preference.PreferenceGroup {
        val context = LocalContext.current
        val navigator = LocalNavigator.currentOrThrow
        val scope = rememberCoroutineScope()
        val atmosphericAudioManager = remember { Injekt.get<com.shinku.reader.ui.reader.audio.AtmosphericAudioManager>() }
        val atmosphericAudioEnabled by shinkuPreferences.atmosphericAudio().collectAsState()
        val atmosphericAudioVolume by shinkuPreferences.atmosphericAudioVolume().collectAsState()
        var cacheSizeText by remember { mutableStateOf(atmosphericAudioManager.getFormattedCacheSize()) }

        return Preference.PreferenceGroup(
            title = stringResource(MR.strings.pref_category_immersion_reader),
            preferenceItems = persistentListOf(
                Preference.PreferenceItem.SwitchPreference(
                    preference = shinkuPreferences.atmosphericAudio(),
                    title = stringResource(SYMR.strings.pref_atmospheric_audio),
                    subtitle = stringResource(SYMR.strings.pref_atmospheric_audio_summary),
                ),
                Preference.PreferenceItem.SliderPreference(
                    value = atmosphericAudioVolume,
                    valueRange = 0..100,
                    steps = 19,
                    title = stringResource(SYMR.strings.pref_atmospheric_audio_volume),
                    valueString = "$atmosphericAudioVolume%",
                    enabled = atmosphericAudioEnabled,
                    onValueChanged = {
                        shinkuPreferences.atmosphericAudioVolume().set(it)
                    },
                ),
                Preference.PreferenceItem.ListPreference(
                    preference = shinkuPreferences.atmosphericAudioOverride(),
                    entries = persistentMapOf(
                        "auto" to stringResource(SYMR.strings.pref_atmospheric_audio_vibe_auto),
                        "action" to stringResource(MR.strings.shinku_audio_vibe_action),
                        "historical" to stringResource(MR.strings.shinku_audio_vibe_martial),
                        "horror" to stringResource(MR.strings.shinku_audio_vibe_horror),
                        "mystery" to stringResource(MR.strings.shinku_audio_vibe_mystery),
                        "cyberpunk" to stringResource(MR.strings.shinku_audio_vibe_cyberpunk),
                        "cafe" to stringResource(MR.strings.shinku_audio_vibe_cafe),
                        "rain" to stringResource(MR.strings.shinku_audio_vibe_romance),
                        "forest" to stringResource(MR.strings.shinku_audio_vibe_fantasy),
                    ),
                    title = stringResource(SYMR.strings.pref_atmospheric_audio_vibe),
                    enabled = atmosphericAudioEnabled,
                ),
                Preference.PreferenceItem.TextPreference(
                    title = stringResource(SYMR.strings.pref_atmospheric_audio_download_all),
                    subtitle = stringResource(SYMR.strings.pref_atmospheric_audio_download_all_summary),
                    enabled = atmosphericAudioEnabled,
                    onClick = {
                        context.toast(SYMR.strings.pref_atmospheric_audio_downloading)
                        scope.launch {
                            val success = atmosphericAudioManager.downloadAllSoundscapes()
                            cacheSizeText = atmosphericAudioManager.getFormattedCacheSize()
                            if (success) {
                                context.toast(SYMR.strings.pref_atmospheric_audio_downloaded)
                            } else {
                                context.toast(SYMR.strings.pref_atmospheric_audio_download_failed)
                            }
                        }
                    },
                ),
                Preference.PreferenceItem.TextPreference(
                    title = stringResource(SYMR.strings.pref_atmospheric_audio_clear_cache),
                    subtitle = stringResource(MR.strings.shinku_cached_soundscapes, cacheSizeText),
                    enabled = atmosphericAudioEnabled && cacheSizeText != "0.0 KB",
                    onClick = {
                        atmosphericAudioManager.clearCache()
                        cacheSizeText = atmosphericAudioManager.getFormattedCacheSize()
                        context.toast(context.stringResource(MR.strings.shinku_soundscape_cache_cleared))
                    },
                ),
                Preference.PreferenceItem.TextPreference(
                    title = stringResource(MR.strings.shinku_audio_sources_title),
                    subtitle = stringResource(MR.strings.shinku_audio_sources_summary),
                    onClick = {
                        try {
                            val intent = android.content.Intent(
                                android.content.Intent.ACTION_VIEW,
                                android.net.Uri.parse("https://github.com/Harrys-HQ/ShinKu-Assets#audio-sources--attribution"),
                            )
                            context.startActivity(intent)
                        } catch (e: Exception) {
                            context.toast(context.stringResource(MR.strings.shinku_could_not_open_browser))
                        }
                    },
                ),
                Preference.PreferenceItem.TextPreference(
                    title = stringResource(MR.strings.reader_mood_lighting),
                    subtitle = stringResource(MR.strings.reader_mood_lighting_summary),
                    onClick = { navigator.push(SettingsColorEffectsScreen) },
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = shinkuPreferences.backdropBlur(),
                    title = stringResource(MR.strings.shinku_backdrop_blur),
                    subtitle = stringResource(MR.strings.shinku_backdrop_blur_summary),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = shinkuPreferences.hapticFeedback(),
                    title = stringResource(MR.strings.shinku_haptic_feedback),
                    subtitle = stringResource(MR.strings.shinku_haptic_feedback_summary),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = shinkuPreferences.adaptiveNightRead(),
                    title = stringResource(MR.strings.shinku_ambient_adaptive_night_read),
                    subtitle = stringResource(MR.strings.shinku_ambient_adaptive_night_read_summary),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = readerPreferences.guidedView(),
                    title = stringResource(MR.strings.shinku_guided_view),
                    subtitle = stringResource(MR.strings.shinku_guided_view_summary),
                    onValueChanged = { enabled ->
                        if (enabled) {
                            readerPreferences.splitPanels().set(false)
                        }
                        true
                    },
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = readerPreferences.splitPanels(),
                    title = stringResource(MR.strings.shinku_split_panels),
                    subtitle = stringResource(MR.strings.shinku_split_panels_summary),
                    onValueChanged = { enabled ->
                        if (enabled) {
                            readerPreferences.guidedView().set(false)
                        }
                        true
                    },
                ),
            ),
        )
    }

    @Composable
    private fun getReaderEnhancementsGroup(readerPreferences: ReaderPreferences): Preference.PreferenceGroup {
        val pageLayout by readerPreferences.pageLayout().collectAsState()
        return Preference.PreferenceGroup(
            title = stringResource(MR.strings.shinku_reader_enhancements_title),
            preferenceItems = persistentListOf(
                Preference.PreferenceItem.SwitchPreference(
                    preference = readerPreferences.readerInstantRetry(),
                    title = stringResource(SYMR.strings.skip_queue_on_retry),
                    subtitle = stringResource(SYMR.strings.skip_queue_on_retry_summary),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = readerPreferences.preserveReadingPosition(),
                    title = stringResource(SYMR.strings.preserve_reading_position),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = readerPreferences.useAutoWebtoon(),
                    title = stringResource(SYMR.strings.auto_webtoon_mode),
                    subtitle = stringResource(SYMR.strings.auto_webtoon_mode_summary),
                ),
                Preference.PreferenceItem.MultiSelectListPreference(
                    preference = readerPreferences.readerBottomButtons(),
                    title = stringResource(SYMR.strings.reader_bottom_buttons),
                    subtitle = stringResource(SYMR.strings.reader_bottom_buttons_summary),
                    entries = ReaderBottomButton.entries
                        .associate { it.value to stringResource(it.stringRes) }
                        .toImmutableMap(),
                ),
                Preference.PreferenceItem.ListPreference(
                    preference = readerPreferences.pageLayout(),
                    title = stringResource(SYMR.strings.page_layout),
                    subtitle = stringResource(SYMR.strings.automatic_can_still_switch),
                    entries = ReaderPreferences.PageLayouts
                        .mapIndexed { index, it -> index to stringResource(it) }
                        .toMap()
                        .toImmutableMap(),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = readerPreferences.invertDoublePages(),
                    title = stringResource(SYMR.strings.invert_double_pages),
                    enabled = pageLayout != PagerConfig.PageLayout.SINGLE_PAGE,
                ),
                Preference.PreferenceItem.ListPreference(
                    preference = readerPreferences.centerMarginType(),
                    title = stringResource(SYMR.strings.center_margin),
                    subtitle = stringResource(SYMR.strings.pref_center_margin_summary),
                    entries = ReaderPreferences.CenterMarginTypes
                        .mapIndexed { index, it -> index + 1 to stringResource(it) }
                        .toMap()
                        .toImmutableMap(),
                ),
                Preference.PreferenceItem.ListPreference(
                    preference = readerPreferences.archiveReaderMode(),
                    title = stringResource(SYMR.strings.pref_archive_reader_mode),
                    subtitle = stringResource(SYMR.strings.pref_archive_reader_mode_summary),
                    entries = ReaderPreferences.archiveModeTypes
                        .mapIndexed { index, it -> index to stringResource(it) }
                        .toMap()
                        .toImmutableMap(),
                ),
            ),
        )
    }

    @Composable
    private fun getBrowsingGroup(sourcePreferences: SourcePreferences, uiPreferences: UiPreferences): Preference.PreferenceGroup {
        val hideFeedTab by uiPreferences.hideFeedTab().collectAsState()
        return Preference.PreferenceGroup(
            title = stringResource(MR.strings.shinku_browsing_feed_title),
            preferenceItems = persistentListOf(
                Preference.PreferenceItem.SwitchPreference(
                    preference = sourcePreferences.sourcesTabCategoriesFilter(),
                    title = stringResource(SYMR.strings.pref_source_source_filtering),
                    subtitle = stringResource(SYMR.strings.pref_source_source_filtering_summery),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = uiPreferences.useNewSourceNavigation(),
                    title = stringResource(SYMR.strings.pref_source_navigation),
                    subtitle = stringResource(SYMR.strings.pref_source_navigation_summery),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = sourcePreferences.allowLocalSourceHiddenFolders(),
                    title = stringResource(SYMR.strings.pref_local_source_hidden_folders),
                    subtitle = stringResource(SYMR.strings.pref_local_source_hidden_folders_summery),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = uiPreferences.hideFeedTab(),
                    title = stringResource(SYMR.strings.pref_hide_feed),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = uiPreferences.feedTabInFront(),
                    title = stringResource(SYMR.strings.pref_feed_position),
                    subtitle = stringResource(SYMR.strings.pref_feed_position_summery),
                    enabled = hideFeedTab.not(),
                ),
            ),
        )
    }

    @Composable
    private fun getLibraryGroup(
        libraryPreferences: LibraryPreferences,
        shinkuPreferences: ShinKuPreferences,
    ): Preference.PreferenceGroup {
        val navigator = LocalNavigator.currentOrThrow
        return Preference.PreferenceGroup(
            title = stringResource(MR.strings.label_library),
            preferenceItems = persistentListOf(
                Preference.PreferenceItem.TextPreference(
                    title = stringResource(MR.strings.library_category_cadence_title),
                    subtitle = stringResource(MR.strings.library_category_cadence_summary),
                    onClick = { navigator.push(CategoryUpdateScheduleScreen()) },
                ),
                Preference.PreferenceItem.TextPreference(
                    title = stringResource(MR.strings.cover_based_app_theme),
                    subtitle = stringResource(MR.strings.cover_based_app_theme_summary),
                    onClick = { navigator.push(SettingsColorEffectsScreen) },
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = shinkuPreferences.showHeroJumpBack(),
                    title = stringResource(MR.strings.shinku_show_continue_reading_deck),
                    subtitle = stringResource(MR.strings.shinku_show_continue_reading_deck_summary),
                ),
                Preference.PreferenceItem.ListPreference(
                    preference = libraryPreferences.libraryUpdateSpeed(),
                    title = stringResource(MR.strings.pref_library_update_speed),
                    entries = persistentMapOf(
                        0 to stringResource(MR.strings.update_speed_standard),
                        1 to stringResource(MR.strings.update_speed_boost),
                        2 to stringResource(MR.strings.update_speed_extreme),
                    ),
                ),
            ),
        )
    }

    @Composable
    private fun getNavigationGroup(
        uiPreferences: UiPreferences,
        shinkuPreferences: ShinKuPreferences,
    ): Preference.PreferenceGroup {
        return Preference.PreferenceGroup(
            stringResource(SYMR.strings.pref_category_navbar),
            preferenceItems = persistentListOf(
                Preference.PreferenceItem.SwitchPreference(
                    preference = uiPreferences.showNavUpdates(),
                    title = stringResource(SYMR.strings.pref_hide_updates_button),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = uiPreferences.showNavHistory(),
                    title = stringResource(SYMR.strings.pref_hide_history_button),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = uiPreferences.bottomBarLabels(),
                    title = stringResource(SYMR.strings.pref_show_bottom_bar_labels),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = shinkuPreferences.autoHideBottomBar(),
                    title = stringResource(MR.strings.shinku_auto_hide_nav_dock),
                    subtitle = stringResource(MR.strings.shinku_auto_hide_nav_dock_summary),
                ),
            ),
        )
    }

    @Composable
    private fun getInterfaceGroup(
        uiPreferences: UiPreferences,
        shinkuPreferences: com.shinku.reader.exh.source.ShinKuPreferences,
    ): Preference.PreferenceGroup {
        val previewsRowCount by uiPreferences.previewsRowCount().collectAsState()
        val nickname by shinkuPreferences.readerNickname().collectAsState()
        val equippedTitle by shinkuPreferences.equippedBadgeTitle().collectAsState()
        var showIdentityDialog by remember { mutableStateOf(false) }

        if (showIdentityDialog) {
            ReaderIdentityDialog(
                onDismiss = { showIdentityDialog = false },
            )
        }

        val defaultReaderName = stringResource(MR.strings.shinku_default_reader_name)
        val identitySubtitle = buildString {
            append(nickname.ifBlank { defaultReaderName })
            if (equippedTitle.isNotBlank()) {
                append(" • ")
                append(badgeDisplayName(equippedTitle))
            }
            append(stringResource(MR.strings.shinku_identity_customize_hint))
        }

        return Preference.PreferenceGroup(
            stringResource(MR.strings.shinku_interface_enhancements_title),
            preferenceItems = persistentListOf(
                Preference.PreferenceItem.TextPreference(
                    title = stringResource(MR.strings.shinku_reader_identity_title),
                    subtitle = identitySubtitle,
                    onClick = { showIdentityDialog = true },
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = uiPreferences.expandFilters(),
                    title = stringResource(SYMR.strings.toggle_expand_search_filters),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = uiPreferences.recommendsInOverflow(),
                    title = stringResource(SYMR.strings.put_recommends_in_overflow),
                    subtitle = stringResource(SYMR.strings.put_recommends_in_overflow_summary),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = uiPreferences.mergeInOverflow(),
                    title = stringResource(SYMR.strings.put_merge_in_overflow),
                    subtitle = stringResource(SYMR.strings.put_merge_in_overflow_summary),
                ),
                Preference.PreferenceItem.SliderPreference(
                    value = previewsRowCount,
                    title = stringResource(SYMR.strings.pref_previews_row_count),
                    subtitle = if (previewsRowCount > 0) {
                        pluralStringResource(
                            SYMR.plurals.row_count,
                            previewsRowCount,
                            previewsRowCount,
                        )
                    } else {
                        stringResource(MR.strings.disabled)
                    },
                    valueRange = 0..10,
                    onValueChanged = {
                        uiPreferences.previewsRowCount().set(it)
                        true
                    },
                ),
            ),
        )
    }

    @Composable
    private fun getSecurityDebugGroup(
        securityPreferences: SecurityPreferences,
        sourcePreferences: SourcePreferences,
        delegateSourcePreferences: DelegateSourcePreferences,
    ): Preference.PreferenceGroup {
        val context = LocalContext.current
        val navigator = LocalNavigator.currentOrThrow
        var enableEncryptDatabase by remember { mutableStateOf(false) }

        return Preference.PreferenceGroup(
            title = stringResource(MR.strings.shinku_security_dev_tools_title),
            preferenceItems = persistentListOf(
                Preference.PreferenceItem.SwitchPreference(
                    preference = delegateSourcePreferences.delegateSources(),
                    title = stringResource(SYMR.strings.toggle_delegated_sources),
                    subtitle = stringResource(
                        SYMR.strings.toggle_delegated_sources_summary,
                        stringResource(MR.strings.app_name),
                        AndroidSourceManager.DELEGATED_SOURCES.values.map { it.sourceName }.distinct()
                            .joinToString(),
                    ),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = sourcePreferences.enableSourceBlacklist(),
                    title = stringResource(SYMR.strings.enable_source_blacklist),
                    subtitle = stringResource(
                        SYMR.strings.enable_source_blacklist_summary,
                        stringResource(MR.strings.app_name),
                    ),
                ),
                Preference.PreferenceItem.CustomPreference(
                    title = stringResource(SYMR.strings.encrypt_database),
                ) {
                    if (enableEncryptDatabase) {
                        val dismiss = { enableEncryptDatabase = false }
                        AlertDialog(
                            onDismissRequest = dismiss,
                            title = { Text(text = stringResource(SYMR.strings.encrypt_database)) },
                            text = {
                                Text(
                                    text = remember {
                                        HtmlCompat.fromHtml(
                                            context.stringResource(SYMR.strings.encrypt_database_message),
                                            HtmlCompat.FROM_HTML_MODE_COMPACT,
                                        ).toAnnotatedString()
                                    },
                                )
                            },
                            dismissButton = {
                                TextButton(onClick = dismiss) {
                                    Text(text = stringResource(MR.strings.action_cancel))
                                }
                            },
                            confirmButton = {
                                TextButton(
                                    onClick = {
                                        dismiss()
                                        securityPreferences.encryptDatabase().set(true)
                                    },
                                ) {
                                    Text(text = stringResource(MR.strings.action_ok))
                                }
                            },
                        )
                    }
                    Preference.PreferenceItem.SwitchPreference(
                        title = stringResource(SYMR.strings.encrypt_database),
                        preference = securityPreferences.encryptDatabase(),
                        subtitle = stringResource(SYMR.strings.encrypt_database_subtitle),
                        onValueChanged = {
                            if (it) {
                                enableEncryptDatabase = true
                                false
                            } else {
                                true
                            }
                        },
                    )
                },
                Preference.PreferenceItem.TextPreference(
                    title = stringResource(SYMR.strings.open_debug_menu),
                    subtitle = remember {
                        HtmlCompat.fromHtml(
                            context.stringResource(SYMR.strings.open_debug_menu_summary),
                            HtmlCompat.FROM_HTML_MODE_COMPACT,
                        ).toAnnotatedString()
                    },
                    onClick = { navigator.push(SettingsDebugScreen()) },
                ),
            ),
        )
    }

    @Composable
    private fun getAdvancedFeaturesGroup(

        readerPreferences: ReaderPreferences,
        sourcePreferences: SourcePreferences,
    ): Preference.PreferenceGroup {
        val context = LocalContext.current
        val navigator = LocalNavigator.currentOrThrow
        return Preference.PreferenceGroup(
            title = stringResource(MR.strings.shinku_advanced_options_title),
            preferenceItems = persistentListOf(
                Preference.PreferenceItem.TextPreference(
                    title = stringResource(SYMR.strings.batch_add),
                    subtitle = stringResource(MR.strings.batch_add_scope_hint),
                    onClick = { navigator.push(com.shinku.reader.exh.ui.batchadd.BatchAddScreen()) },
                ),
                Preference.PreferenceItem.TextPreference(
                    title = stringResource(MR.strings.source_categories_title),
                    subtitle = stringResource(MR.strings.source_categories_summary),
                    onClick = { navigator.push(com.shinku.reader.ui.category.sources.SourceCategoryScreen()) },
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = readerPreferences.flashOnPageChange(),
                    title = stringResource(MR.strings.pref_flash_page),
                    subtitle = stringResource(MR.strings.pref_flash_page_summ),
                ),
                Preference.PreferenceItem.SwitchPreference(
                    preference = sourcePreferences.dataSaverImageFormatJpeg(),
                    title = stringResource(MR.strings.shinku_transcode_to_webp),
                    subtitle = stringResource(MR.strings.shinku_transcode_to_webp_summary),
                    onValueChanged = { !it }, // Invert since true means Jpeg in source prefs
                ),
                Preference.PreferenceItem.TextPreference(
                    title = stringResource(MR.strings.shinku_migrate_legacy_downloads),
                    subtitle = stringResource(MR.strings.shinku_migrate_legacy_downloads_summary),
                    onClick = {
                        com.shinku.reader.data.download.DownloadMigrationJob.startNow(context)
                        context.toast(context.stringResource(MR.strings.shinku_migration_started_background))
                    },
                ),
            ),
        )
    }
}
