package com.shinku.reader.ui

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cafe.adriel.voyager.navigator.Navigator
import com.shinku.reader.core.common.i18n.stringResource
import com.shinku.reader.domain.ai.CustomAiProvider
import com.shinku.reader.domain.base.BasePreferences
import com.shinku.reader.domain.manga.model.Manga
import com.shinku.reader.domain.manga.repository.MangaRepository
import com.shinku.reader.domain.source.interactor.RemoteAiContext
import com.shinku.reader.domain.source.interactor.RemoteAiPrompt
import com.shinku.reader.domain.source.interactor.TranslationGlossary
import com.shinku.reader.exh.source.ShinKuPreferences
import com.shinku.reader.i18n.MR
import com.shinku.reader.i18n.sy.SYMR
import com.shinku.reader.presentation.components.SelectRemoteAiContextDialog
import com.shinku.reader.presentation.more.settings.Preference
import com.shinku.reader.presentation.more.settings.PreferenceScreen
import com.shinku.reader.presentation.more.settings.widget.activeCustomAiProviderPreferences
import com.shinku.reader.presentation.reader.appbars.ReaderBottomBar
import com.shinku.reader.presentation.reader.dialog.AreaOcrCropOverlay
import com.shinku.reader.presentation.reader.dialog.AreaTranslationResultDialog
import com.shinku.reader.presentation.reader.dialog.BatchTranslationProgressDialog
import com.shinku.reader.presentation.reader.dialog.ReaderRemoteTranslationDialog
import com.shinku.reader.presentation.reader.dialog.TranslationGlossaryDialog
import com.shinku.reader.presentation.reader.dialog.TranslationOptionsDialog
import com.shinku.reader.presentation.theme.TachiyomiTheme
import com.shinku.reader.ui.main.MainActivity
import com.shinku.reader.ui.manga.MangaScreen
import com.shinku.reader.ui.reader.setting.ReaderOrientation
import com.shinku.reader.ui.reader.setting.ReadingMode
import kotlinx.collections.immutable.persistentSetOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class ReaderTranslationAuditTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private lateinit var activity: MainActivity
    private var previousNightMode: Int? = null

    @Before fun setup() {
        check(context.packageName.endsWith(".debug"))
        if (InstrumentationRegistry.getArguments().getString("reviewLight") == "true") {
            previousNightMode = androidx.appcompat.app.AppCompatDelegate.getDefaultNightMode()
            instrumentation.runOnMainSync { androidx.appcompat.app.AppCompatDelegate.setDefaultNightMode(androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_NO) }
        }
        Injekt.get<BasePreferences>().shownOnboardingFlow().set(true)
        activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        // Let startup side effects finish before replacing the activity's composition.
        await {
            var startupComplete = false
            instrumentation.runOnMainSync { startupComplete = activity.ready && activity.migrationDone }
            startupComplete
        }
        if (previousNightMode != null) assertEquals(android.content.res.Configuration.UI_MODE_NIGHT_NO, activity.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK)
    }

    @After fun cleanup() {
        if (::activity.isInitialized) instrumentation.runOnMainSync { activity.finish() }
        previousNightMode?.let { mode -> instrumentation.runOnMainSync { androidx.appcompat.app.AppCompatDelegate.setDefaultNightMode(mode) } }
    }
    private fun show(content: @Composable () -> Unit) = instrumentation.runOnMainSync {
        activity.setContent { TachiyomiTheme { Surface(Modifier.fillMaxSize()) { content() } } }
    }

    @Test
    fun bottomTranslationButtonTogglesOnceAndLongPressOnlyOpensOptions() {
        val visible = mutableStateOf(false)
        val options = AtomicInteger()
        val label = activity.stringResource(MR.strings.action_live_translation)
        show {
            ReaderBottomBar(
                enabledButtons = persistentSetOf(),
                readingMode = ReadingMode.LEFT_TO_RIGHT,
                onClickReadingMode = {},
                orientation = ReaderOrientation.DEFAULT,
                onClickOrientation = {},
                cropEnabled = false,
                onClickCropBorder = {},
                onClickSettings = {},
                currentReadingMode = ReadingMode.LEFT_TO_RIGHT,
                dualPageSplitEnabled = false,
                doublePages = false,
                onClickChapterList = {},
                onClickWebView = null,
                onClickBrowser = null,
                onClickShare = null,
                onClickPageLayout = {},
                onClickShiftPage = {},
                onClickTranslate = { visible.value = !visible.value },
                onLongClickTranslate = { options.incrementAndGet() },
                isTranslationActive = visible.value,
            )
        }
        await { has(label) && target(label).isCheckable }
        click(label)
        await { visible.value && target(label).isChecked }
        assertEquals(0, options.get())
        assertTrue(target(label).performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK))
        await { options.get() == 1 }
        assertTrue(visible.value)
        click(label)
        await { !visible.value && !target(label).isChecked }
    }

    @Test
    fun customProviderFieldsDoNotOverlapAndThePickerOnlyUpdatesTheSelectedProfile() {
        val first = CustomAiProvider(
            id = "first",
            name = "Reader test provider",
            baseUrl = "https://example.invalid/reader/v1",
            model = "a-very-long-model-name-for-the-narrow-phone-layout",
        )
        val active = mutableStateOf(first)
        val labels = listOf(
            MR.strings.shinku_custom_provider_name,
            MR.strings.shinku_custom_api_base_url,
            MR.strings.shinku_custom_api_key,
            MR.strings.shinku_custom_model_name,
            MR.strings.shinku_custom_provider_fetch_models,
        ).map { activity.stringResource(it) }
        show {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 1.4f)) {
                val rows = activeCustomAiProviderPreferences(
                    provider = active.value,
                    canMoveUp = false,
                    canMoveDown = true,
                    onUpdate = { active.value = it },
                    onMoveUp = {},
                    onMoveDown = {},
                    onDelete = {},
                    fetchModels = { _, _ -> Result.success(listOf("auto", "choice-b", " choice-b ", "")) },
                )
                Box(Modifier.fillMaxSize()) {
                    PreferenceScreen(
                        items = listOf(Preference.PreferenceGroup(title = "AI", preferenceItems = rows.toImmutableList())),
                        modifier = Modifier.width(300.dp),
                    )
                }
            }
        }
        await { has(labels.first()) }
        for (label in labels) {
            scrollTo(label)
            val rows = labels.filter(::has).map { Rect().also(target(it)::getBoundsInScreen) }
            assertTrue(rows.zipWithNext().all { (upper, lower) -> upper.bottom <= lower.top })
        }
        click(labels.last())
        scrollTo("choice-b")
        click("choice-b")
        click(activity.stringResource(MR.strings.action_ok))
        await { active.value == first.copy(model = "choice-b") }
        scrollTo(labels.last())
        click(labels.last())
        await { has("auto") }
        val second = CustomAiProvider(id = "second", name = "Another provider", model = "another-model")
        instrumentation.runOnMainSync { active.value = second }
        await { !has("auto") && has(labels.last()) }
        assertEquals(second, active.value)
    }

    @Test fun seriesGlossaryRemovesAnEntryAndSavesHonorificSetting() {
        val initial = TranslationGlossary(listOf(TranslationGlossary.Entry("Hana", "Hanaa")), preserveHonorifics = true)
        val saved = java.util.concurrent.atomic.AtomicReference<TranslationGlossary>()
        show {
            TranslationGlossaryDialog(
                glossary = initial,
                onSave = saved::set,
                onDismissRequest = {},
            )
        }
        await { has(activity.stringResource(MR.strings.reader_translation_glossary)) && has(activity.stringResource(MR.strings.action_remove)) }
        click(activity.stringResource(MR.strings.action_remove))
        click(activity.stringResource(MR.strings.action_save))
        assertEquals(TranslationGlossary(preserveHonorifics = true), saved.get())
    }

    @Test fun remoteTranslationPreviewShowsDestinationAndKeepsSendAndCancelDistinct() {
        val sent = AtomicInteger()
        val cancelled = AtomicInteger()
        val prompt = "Translate this OCR fixture. Authorization: [redacted]"
        show {
            ReaderRemoteTranslationDialog(
                destination = "fixture.example",
                prompt = prompt,
                onConfirm = { sent.incrementAndGet() },
                onDismissRequest = { cancelled.incrementAndGet() },
            )
        }
        await { has(activity.stringResource(MR.strings.reader_remote_translation_destination, "fixture.example")) && has(prompt) }
        click(activity.stringResource(MR.strings.action_cancel))
        assertEquals(1, cancelled.get())
        assertEquals(0, sent.get())
        click(activity.stringResource(MR.strings.reader_remote_translation_send))
        assertEquals(1, sent.get())
    }

    @Test fun chapterConsentExplainsItsScopeAndNeedsExplicitApproval() {
        val approved = java.util.concurrent.atomic.AtomicReference<Set<RemoteAiContext>?>()
        val prompt = RemoteAiPrompt("Translate dialogue", mapOf(RemoteAiContext.TRANSLATION_INPUT to "Example dialogue"))
        val destination = "fixture.example"
        val chapter = "Test chapter"
        val scope = activity.stringResource(MR.strings.reader_remote_chapter_destination, chapter, destination)
        val allow = activity.stringResource(MR.strings.reader_remote_chapter_input)
        val send = activity.stringResource(MR.strings.reader_remote_chapter_send)
        show {
            SelectRemoteAiContextDialog(
                destination = destination,
                prompt = prompt,
                title = activity.stringResource(MR.strings.reader_remote_chapter_title),
                chapterName = chapter,
                onDecision = approved::set,
            )
        }
        await { has(scope) && has(send) && !target(send).isEnabled }
        scrollTo(allow)
        click(allow)
        click(send)
        await { approved.get() == setOf(RemoteAiContext.TRANSLATION_INPUT) }
    }

    @Test fun optionalContextStartsDeselectedAndOnlyApprovedSectionsAppearInThePreview() {
        val approved = java.util.concurrent.atomic.AtomicReference<Set<RemoteAiContext>?>()
        val prompt = RemoteAiPrompt(
            "Build suggestions",
            mapOf(RemoteAiContext.READING_HISTORY to "History fixture", RemoteAiContext.GENRE_PREFERENCES to "Genre fixture"),
        )
        show {
            SelectRemoteAiContextDialog(
                destination = "fixture.example",
                prompt = prompt,
                title = "Fixture consent",
                onDecision = approved::set,
            )
        }
        await { has(activity.stringResource(MR.strings.reader_remote_translation_send)) && !target(activity.stringResource(MR.strings.reader_remote_translation_send)).isEnabled && has(activity.stringResource(MR.strings.remote_ai_context_genres)) }
        assertTrue(nodes().none { it.text?.contains("History fixture") == true || it.text?.contains("Genre fixture") == true })
        click(activity.stringResource(MR.strings.remote_ai_context_genres))
        await { nodes().any { it.text?.contains("Genre fixture") == true } }
        assertTrue(nodes().none { it.text?.contains("History fixture") == true })
        click(activity.stringResource(MR.strings.reader_remote_translation_send))
        await { approved.get() == setOf(RemoteAiContext.GENRE_PREFERENCES) }
    }

    @Test fun fixWithAiShowsConsentBeforeProgressAndReturnsToEditOnCancel() {
        val preferences = Injekt.get<ShinKuPreferences>()
        val previousProvider = preferences.aiEngineProvider().get()
        val previousKey = preferences.geminiApiKey().get()
        val repository = Injekt.get<MangaRepository>()
        val manga = runBlocking {
            repository.insertNetworkManga(
                listOf(
                    Manga.create().copy(
                        source = 0,
                        url = "consent-fixture-${SystemClock.uptimeMillis()}",
                        ogTitle = "Metadata consent fixture",
                        favorite = true,
                        initialized = true,
                    ),
                ),
            ).single()
        }
        try {
            preferences.aiEngineProvider().set("cloud")
            preferences.geminiApiKey().set("fixture")
            show { Navigator(MangaScreen(manga.id)) }
            click(activity.stringResource(MR.strings.action_menu_overflow_description))
            click(activity.stringResource(SYMR.strings.action_edit_info))
            click(activity.stringResource(SYMR.strings.action_ai_fix))
            await { has(activity.stringResource(MR.strings.remote_ai_metadata_title)) && has(activity.stringResource(MR.strings.reader_remote_translation_send)) }
            assertTrue(!target(activity.stringResource(MR.strings.reader_remote_translation_send)).isEnabled)
            click(activity.stringResource(MR.strings.remote_ai_context_series))
            await { target(activity.stringResource(MR.strings.reader_remote_translation_send)).isEnabled }
            click(activity.stringResource(MR.strings.action_cancel))
            await { has(activity.stringResource(SYMR.strings.action_ai_fix)) && has(activity.stringResource(MR.strings.action_save)) && !has(activity.stringResource(MR.strings.remote_ai_metadata_title)) }
        } finally {
            show {}
            instrumentation.waitForIdleSync()
            await { !has(activity.stringResource(MR.strings.action_menu_overflow_description)) && !has(activity.stringResource(SYMR.strings.action_ai_fix)) }
            preferences.aiEngineProvider().set(previousProvider)
            preferences.geminiApiKey().set(previousKey)
            runBlocking { repository.deleteManga(manga.id) }
        }
    }

    @Test fun cloudChapterProgressKeepsCancelAvailableWithoutBackgroundAction() {
        val cancelled = AtomicInteger()
        show {
            BatchTranslationProgressDialog(
                processedPages = 1,
                totalPages = 4,
                translatedCount = 0,
                targetLanguage = "Spanish",
                onRunInBackground = null,
                onCancel = { cancelled.incrementAndGet() },
            )
        }
        val cancel = activity.stringResource(MR.strings.action_cancel)
        await { has(cancel) }
        assertTrue(!has(activity.stringResource(MR.strings.shinku_run_in_background)))
        click(cancel)
        assertEquals(1, cancelled.get())
    }

    @Test fun areaResultRetainsBothTextsAndExplicitActions() {
        val applied = AtomicInteger()
        val reselected = AtomicInteger()
        val closed = AtomicInteger()
        show { AreaTranslationResultDialog("Original fixture dialogue. ".repeat(50), "Translated fixture dialogue. ".repeat(50), "A deliberately long language name for wrapping", { closed.incrementAndGet() }, { reselected.incrementAndGet() }, { applied.incrementAndGet() }) }
        await { has(activity.stringResource(MR.strings.shinku_overlay_button)) && has(activity.stringResource(MR.strings.shinku_reselect_area)) }
        await { has(activity.stringResource(MR.strings.shinku_copy_translation)) }
        screenshot("reader-result-long")
        scrollTo(activity.stringResource(MR.strings.shinku_copy_original_text), activity.stringResource(MR.strings.shinku_overlay_button))
        screenshot("reader-result-original")
        click(activity.stringResource(MR.strings.shinku_reselect_area))
        click(activity.stringResource(MR.strings.shinku_overlay_button))
        click(activity.stringResource(MR.strings.action_close))
        assertEquals(1, reselected.get())
        assertEquals(1, applied.get())
        assertEquals(1, closed.get())
    }

    @Test
    fun nextChapterProgressExplainsHowToUseTheCacheWithoutSwitchingTheCurrentChapter() {
        show {
            BatchTranslationProgressDialog(
                processedPages = 2,
                totalPages = 5,
                translatedCount = 2,
                cachedPages = 1,
                targetLanguage = "Chinese (Simplified)",
                isBackgroundPreTranslate = true,
                onRunInBackground = null,
                onCancel = {},
            )
        }
        await { has(activity.stringResource(MR.strings.shinku_page_of, 2, 5)) }
        scrollTo(activity.stringResource(MR.strings.shinku_batch_cached_pages, 1))
        scrollTo(activity.stringResource(MR.strings.shinku_next_chapter_cache_hint))
        assertTrue(!has(activity.stringResource(MR.strings.reader_show_translation_overlays)))
    }

    @Test fun chapterProgressKeepsBackgroundAndCancellationDistinct() {
        val cancelled = AtomicInteger()
        val background = AtomicInteger()
        val overlay = mutableStateOf(true)
        val runInBackground = activity.stringResource(MR.strings.shinku_run_in_background)
        val showText = activity.stringResource(MR.strings.reader_show_translation_overlays)
        show {
            BatchTranslationProgressDialog(
                processedPages = 123456,
                totalPages = 999999,
                translatedCount = 123450,
                targetLanguage = "A deliberately long language name for wrapping",
                isOverlayVisible = overlay.value,
                onToggleOverlay = { overlay.value = !overlay.value },
                onRunInBackground = { background.incrementAndGet() },
                onCancel = { cancelled.incrementAndGet() },
            )
        }
        await { has(runInBackground) }
        screenshot("reader-batch-progress")
        scrollTo(showText)
        click(showText)
        await { !overlay.value }
        screenshot("reader-batch-overlay")
        click(showText)
        await { overlay.value }
        click(runInBackground)
        click(activity.stringResource(MR.strings.action_cancel))
        assertEquals(1, background.get())
        assertEquals(1, cancelled.get())
    }

    @Test fun cropToolsKeepDetailsTranslateResetAndCancelReachable() {
        val snapshot = Bitmap.createBitmap(800, 1200, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.LTGRAY) }
        var translated: Rect? = null
        var inspected: Rect? = null
        val closed = AtomicInteger()
        show { AreaOcrCropOverlay(snapshot, 7, { closed.incrementAndGet() }, { translated = it }, { inspected = it }) }
        await { has(activity.stringResource(MR.strings.shinku_translate_button)) && has(activity.stringResource(MR.strings.library_open_details)) }
        screenshot("reader-crop-tools")
        click(activity.stringResource(MR.strings.shinku_reset_selection))
        click(activity.stringResource(MR.strings.library_open_details))
        click(activity.stringResource(MR.strings.shinku_translate_button))
        click(activity.stringResource(MR.strings.action_cancel))
        await { translated != null && inspected != null }
        assertEquals(inspected, translated)
        assertTrue(checkNotNull(translated).let { it.left >= 0 && it.top >= 0 && it.right <= 800 && it.bottom <= 1200 && it.width() > 0 && it.height() > 0 })
        assertEquals(1, closed.get())
        instrumentation.runOnMainSync { activity.setContent {} }
        snapshot.recycle()
    }

    @Test fun translationOptionsRetainCurrentPageAndChapterCallbacks() {
        val page = AtomicInteger()
        val chapter = AtomicInteger()
        val closed = AtomicInteger()
        show { TranslationOptionsDialog(999999, "A deliberately long language name for wrapping", false, onDismissRequest = { closed.incrementAndGet() }, onTranslateCurrentPage = { page.incrementAndGet() }, onTranslateEntireChapter = { chapter.incrementAndGet() }, onChangeLanguages = {}, onClearTranslations = {}) }
        val currentPage = activity.stringResource(MR.strings.shinku_translate_current_page)
        val entireChapter = activity.stringResource(MR.strings.shinku_pre_translate_chapter)
        await { has(currentPage) }
        screenshot("reader-translation-options")
        click(currentPage)
        scrollTo(entireChapter)
        click(entireChapter)
        assertEquals(1, page.get())
        assertEquals(1, chapter.get())
        assertEquals(2, closed.get())
    }

    @Test
    fun contextualMenuSeparatesFirstTranslationRepairAndFullRefresh() {
        val translated = mutableStateOf(false)
        val fills = AtomicInteger()
        val refreshes = AtomicInteger()
        show {
            TranslationOptionsDialog(
                totalPages = 8,
                targetLanguage = "Chinese (Simplified)",
                hasCachedTranslations = translated.value,
                currentPageBlockCount = if (translated.value) 2 else 0,
                currentPageComplete = translated.value,
                contextAware = true,
                onDismissRequest = {},
                onTranslateCurrentPage = {
                    fills.incrementAndGet()
                    translated.value = true
                },
                onRetranslateCurrentPage = { refreshes.incrementAndGet() },
                onTranslateEntireChapter = {},
                onChangeLanguages = {},
                onClearTranslations = {},
            )
        }
        val first = activity.stringResource(MR.strings.shinku_context_translation_title)
        val repair = activity.stringResource(MR.strings.shinku_translate_missing)
        val refresh = activity.stringResource(MR.strings.shinku_context_retranslate_title)
        await { has(activity.stringResource(MR.strings.reader_show_translation_overlays)) }
        scrollTo(first)
        assertTrue(!has(refresh))
        click(first)
        await { translated.value && !has(first) }
        scrollTo(repair)
        click(repair)
        assertEquals(2, fills.get())
        assertEquals(0, refreshes.get())
        scrollTo(refresh)
        assertTrue(!has(activity.stringResource(MR.strings.reader_inspect_retry)))
        click(refresh)
        assertEquals(1, refreshes.get())
    }

    @Test
    fun incompletePageOffersRepairInsteadOfFullRefresh() {
        val repair = AtomicInteger()
        val refresh = AtomicInteger()
        val visible = mutableStateOf(true)
        show {
            TranslationOptionsDialog(
                8,
                "Chinese (Simplified)",
                true,
                currentPageBlockCount = 1,
                currentPageComplete = false,
                contextAware = true,
                isOverlayVisible = visible.value,
                onToggleOverlay = { visible.value = !visible.value },
                onDismissRequest = {},
                onTranslateCurrentPage = { repair.incrementAndGet() },
                onRetranslateCurrentPage = { refresh.incrementAndGet() },
                onTranslateEntireChapter = {},
                onChangeLanguages = {},
                onClearTranslations = {},
            )
        }
        val toggle = activity.stringResource(MR.strings.reader_show_translation_overlays)
        val repairText = activity.stringResource(MR.strings.shinku_translate_missing)
        await { has(toggle) }
        click(toggle)
        await { !visible.value }
        scrollTo(repairText)
        assertTrue(!has(activity.stringResource(MR.strings.shinku_context_retranslate_title)))
        click(repairText)
        assertEquals(1, repair.get())
        assertEquals(0, refresh.get())
    }

    @Test fun languageChangesRemainDraftUntilConfirmed() {
        val open = mutableStateOf(true)
        var confirmed: Pair<String, String>? = null
        show {
            if (open.value) {
                com.shinku.reader.presentation.reader.dialog.ReaderTranslationLanguageDialog(
                    "Japanese", "Chinese (Traditional)", { source, target -> confirmed = source to target }, { open.value = false },
                )
            } else {
                androidx.compose.material3.Text("Closed fixture")
            }
        }
        await { has(activity.stringResource(MR.strings.shinku_swap_languages)) }
        screenshot("reader-language-pair")
        val targetName = activity.stringResource(MR.strings.lang_chinese_traditional)
        scrollTo(targetName)
        screenshot("reader-language-target")
        click(targetName)
        await { has(activity.stringResource(MR.strings.lang_english)) }
        instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        assertTrue(open.value)
        scrollTo(activity.stringResource(MR.strings.shinku_swap_languages))
        click(activity.stringResource(MR.strings.shinku_swap_languages))
        click(activity.stringResource(MR.strings.action_cancel))
        await { has("Closed fixture") }
        assertEquals(null, confirmed)
        instrumentation.runOnMainSync { open.value = true }
        scrollTo(activity.stringResource(MR.strings.shinku_swap_languages))
        click(activity.stringResource(MR.strings.shinku_swap_languages))
        click(activity.stringResource(MR.strings.action_ok))
        await { has("Closed fixture") }
        assertEquals("Chinese" to "Japanese", confirmed)
    }

    @Test fun processingCanBeDismissedAndLongErrorsRemainReadable() {
        val open = mutableStateOf(true)
        show {
            if (open.value) {
                com.shinku.reader.presentation.reader.dialog.ReaderAiProcessingDialog { open.value = false }
            } else {
                androidx.compose.material3.Text("Closed fixture")
            }
        }
        await { has(activity.stringResource(MR.strings.shinku_analyzing_page_title)) }
        screenshot("reader-ai-processing")
        instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        await { has("Closed fixture") }
        show { com.shinku.reader.presentation.reader.dialog.ReaderAiInsightDialog("Translation Error", "Fixture provider error details. ".repeat(100), { open.value = true }) }
        await { has("Translation Error") }
        screenshot("reader-ai-error")
        click(activity.stringResource(MR.strings.action_ok))
        await { open.value }
    }
    private fun nodes(): List<AccessibilityNodeInfo> {
        // Android 14+ can retain stale virtual descendants after a Compose scroll.
        if (android.os.Build.VERSION.SDK_INT >= 34) instrumentation.uiAutomation.clearCache()
        val result = mutableListOf<AccessibilityNodeInfo>()
        fun visit(node: AccessibilityNodeInfo) {
            result.add(node)
            for (i in 0 until node.childCount) node.getChild(i)?.let(::visit)
        }
        instrumentation.uiAutomation.rootInActiveWindow?.let(::visit)
        // Optional physical-device review only: acknowledge the known debug warning without
        // selecting its persistent "Don't Show Again" option or treating compatibility as passed.
        if (InstrumentationRegistry.getArguments().getString("reviewCompatibilityWarning") == "true" &&
            result.any { it.text?.toString() == "Android App Compatibility" } &&
            result.any { it.text?.toString()?.contains("debuggable app") == true }
        ) {
            val confirm = result.firstOrNull { it.text?.toString() == "OK" && it.isClickable }
            if (confirm?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) {
                val directory = checkNotNull(context.getExternalFilesDir("reader-translation-review")).apply { mkdirs() }
                File(directory, "debug-compatibility-warning.txt").appendText("Acknowledged debug compatibility warning with OK; native compatibility remains unverified.\n")
            }
            return emptyList()
        }
        return result.filter { it.packageName?.toString() == context.packageName }
    }
    private fun AccessibilityNodeInfo.matchesLabel(label: String): Boolean {
        if (!isVisibleToUser) return false
        return text?.toString()?.lineSequence()?.any { it.trim() == label } == true || contentDescription?.toString() == label
    }
    private fun has(label: String) = nodes().any { it.matchesLabel(label) }
    private fun target(label: String): AccessibilityNodeInfo {
        var node = nodes().first { it.matchesLabel(label) }
        while (!node.isClickable && node.parent != null) node = node.parent
        return node
    }
    private fun click(label: String) {
        await { has(label) && target(label).isEnabled }
        assertTrue("Click $label", target(label).performAction(AccessibilityNodeInfo.ACTION_CLICK))
    }
    private fun scrollTo(label: String, aboveLabel: String? = null) {
        fun visible(): Boolean {
            if (!has(label)) return false
            val item = target(label)
            val bounds = Rect().also(item::getBoundsInScreen)
            var top = 0
            var bottom = aboveLabel?.let { Rect().also(target(it)::getBoundsInScreen).top } ?: context.resources.displayMetrics.heightPixels
            var ancestor = item.parent
            while (ancestor != null) {
                if (ancestor.isScrollable) {
                    val viewport = Rect().also(ancestor::getBoundsInScreen)
                    top = maxOf(top, viewport.top)
                    bottom = minOf(bottom, viewport.bottom)
                }
                ancestor = ancestor.parent
            }
            if (InstrumentationRegistry.getArguments().getString("debugScroll") == "true") File(checkNotNull(context.getExternalFilesDir("reader-translation-review")), "reader-visible.txt").appendText("$label bounds=$bounds footer=$bottom\n")
            return bounds.height() > 0 && bounds.top >= top && bounds.bottom <= bottom
        }
        for (direction in listOf(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)) {
            repeat(20) {
                if (InstrumentationRegistry.getArguments().getString("debugScroll") == "true") {
                    screenshot("reader-step-$direction-$it")
                    val info = nodes().filter { node -> node.text != null || node.contentDescription != null }.joinToString(" | ") { node -> "${node.text?.take(35) ?: node.contentDescription}:${Rect().also(node::getBoundsInScreen)}" }
                    File(checkNotNull(context.getExternalFilesDir("reader-translation-review")), "reader-steps.txt").appendText("$direction-$it has=${has(label)} $info\n")
                }
                if (visible()) return
                val scroll = nodes().lastOrNull { it.isScrollable && it.actionList.any { action -> action.id == direction } }
                if (scroll != null) {
                    val bounds = Rect().also(scroll::getBoundsInScreen)
                    val low = bounds.top + bounds.height() / 4
                    val high = bounds.top + bounds.height() * 3 / 4
                    val start = if (direction == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) high else low
                    val end = if (direction == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) low else high
                    val command = "input swipe ${bounds.centerX()} $start ${bounds.centerX()} $end 800"
                    android.os.ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).use { it.readBytes() }
                    // Let the swipe/fling and accessibility-tree updates settle before checking a narrow header.
                    instrumentation.waitForIdleSync()
                    SystemClock.sleep(1200)
                }
            }
        }
        if (!visible()) {
            screenshot("reader-scroll-failed")
            File(checkNotNull(context.getExternalFilesDir("reader-translation-review")), "reader-scroll-failed.txt").writeText(
                nodes().joinToString("\n") { node ->
                    val bounds = Rect().also(node::getBoundsInScreen)
                    "${node.text ?: node.contentDescription} bounds=$bounds visible=${node.isVisibleToUser} scroll=${node.isScrollable} clickable=${node.isClickable} actions=${node.actionList}"
                },
            )
        }
        await { visible() }
    }
    private fun await(condition: () -> Boolean) {
        val until = SystemClock.uptimeMillis() + 15000
        while (SystemClock.uptimeMillis() < until) {
            if (condition()) return
            SystemClock.sleep(100)
        }
        assertTrue("UI condition timed out", condition())
    }
    private fun screenshot(name: String) {
        SystemClock.sleep(500)
        val bitmap = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
        val directory = checkNotNull(context.getExternalFilesDir("reader-translation-review")).apply { mkdirs() }
        File(directory, "$name.png").outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }
}
