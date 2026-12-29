package com.shinku.reader.ui.reader

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.annotation.ColorInt
import androidx.annotation.IntRange
import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.palette.graphics.Palette
import coil3.asDrawable
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import com.shinku.reader.core.common.i18n.stringResource
import com.shinku.reader.core.common.preference.toggle
import com.shinku.reader.core.common.storage.UniFileTempFileManager
import com.shinku.reader.core.common.util.lang.launchIO
import com.shinku.reader.core.common.util.lang.launchNonCancellable
import com.shinku.reader.core.common.util.lang.withIOContext
import com.shinku.reader.core.common.util.lang.withUIContext
import com.shinku.reader.core.common.util.system.ImageUtil
import com.shinku.reader.core.common.util.system.logcat
import com.shinku.reader.data.database.models.toDomainChapter
import com.shinku.reader.data.download.DownloadManager
import com.shinku.reader.data.download.DownloadProvider
import com.shinku.reader.data.download.model.Download
import com.shinku.reader.data.notification.WebhookEvent
import com.shinku.reader.data.notification.WebhookNotifications
import com.shinku.reader.data.saver.Image
import com.shinku.reader.data.saver.ImageSaver
import com.shinku.reader.data.saver.Location
import com.shinku.reader.data.sync.SyncDataJob
import com.shinku.reader.domain.base.BasePreferences
import com.shinku.reader.domain.chapter.interactor.GetChaptersByMangaId
import com.shinku.reader.domain.chapter.interactor.GetMergedChaptersByMangaId
import com.shinku.reader.domain.chapter.interactor.SetReadStatus
import com.shinku.reader.domain.chapter.interactor.UpdateChapter
import com.shinku.reader.domain.chapter.model.Chapter
import com.shinku.reader.domain.chapter.model.ChapterUpdate
import com.shinku.reader.domain.chapter.model.toDbChapter
import com.shinku.reader.domain.chapter.service.getChapterSort
import com.shinku.reader.domain.download.service.DownloadPreferences
import com.shinku.reader.domain.history.interactor.GetNextChapters
import com.shinku.reader.domain.history.interactor.UpsertHistory
import com.shinku.reader.domain.history.model.HistoryUpdate
import com.shinku.reader.domain.library.service.LibraryPreferences
import com.shinku.reader.domain.manga.interactor.GetFlatMetadataById
import com.shinku.reader.domain.manga.interactor.GetManga
import com.shinku.reader.domain.manga.interactor.GetMergedMangaById
import com.shinku.reader.domain.manga.interactor.GetMergedReferencesById
import com.shinku.reader.domain.manga.interactor.SetMangaViewerFlags
import com.shinku.reader.domain.manga.model.Manga
import com.shinku.reader.domain.manga.model.readerOrientation
import com.shinku.reader.domain.manga.model.readingMode
import com.shinku.reader.domain.manga.model.toSManga
import com.shinku.reader.domain.source.interactor.AuthorizeAiContext
import com.shinku.reader.domain.source.interactor.GeminiVibeSearch
import com.shinku.reader.domain.source.interactor.GetIncognitoState
import com.shinku.reader.domain.source.interactor.OcrWatermarkFilter
import com.shinku.reader.domain.source.interactor.ReaderTranslationContextFormatter
import com.shinku.reader.domain.source.interactor.ReaderTranslationDeclined
import com.shinku.reader.domain.source.interactor.RemoteAiContext
import com.shinku.reader.domain.source.interactor.RemoteAiPrompt
import com.shinku.reader.domain.source.interactor.TranslationGlossary
import com.shinku.reader.domain.source.interactor.cleanTranslation
import com.shinku.reader.domain.source.interactor.isUsableTranslation
import com.shinku.reader.domain.source.interactor.translateLocally
import com.shinku.reader.domain.source.interactor.translationCacheKey
import com.shinku.reader.domain.source.service.SourceManager
import com.shinku.reader.domain.sync.SyncPreferences
import com.shinku.reader.domain.track.interactor.SyncTrack
import com.shinku.reader.domain.track.service.TrackPreferences
import com.shinku.reader.domain.ui.UiPreferences
import com.shinku.reader.exh.metadata.metadata.RaisedSearchMetadata
import com.shinku.reader.exh.source.MERGED_SOURCE_ID
import com.shinku.reader.exh.source.getMainSource
import com.shinku.reader.exh.source.isEhBasedManga
import com.shinku.reader.exh.util.defaultReaderType
import com.shinku.reader.exh.util.mangaType
import com.shinku.reader.i18n.MR
import com.shinku.reader.i18n.sy.SYMR
import com.shinku.reader.ui.reader.chapter.ReaderChapterItem
import com.shinku.reader.ui.reader.loader.ChapterLoader
import com.shinku.reader.ui.reader.loader.DownloadPageLoader
import com.shinku.reader.ui.reader.loader.HttpPageLoader
import com.shinku.reader.ui.reader.model.InsertPage
import com.shinku.reader.ui.reader.model.PageTranslationStatus
import com.shinku.reader.ui.reader.model.ReaderChapter
import com.shinku.reader.ui.reader.model.ReaderPage
import com.shinku.reader.ui.reader.model.TranslatedBlock
import com.shinku.reader.ui.reader.model.TranslationCache
import com.shinku.reader.ui.reader.model.ViewerChapters
import com.shinku.reader.ui.reader.model.samePage
import com.shinku.reader.ui.reader.model.translationOwner
import com.shinku.reader.ui.reader.setting.ReaderOrientation
import com.shinku.reader.ui.reader.setting.ReaderPreferences
import com.shinku.reader.ui.reader.setting.ReadingMode
import com.shinku.reader.ui.reader.viewer.HORIZONTAL_MASK_PADDING
import com.shinku.reader.ui.reader.viewer.OverlayBox
import com.shinku.reader.ui.reader.viewer.VERTICAL_MASK_PADDING
import com.shinku.reader.ui.reader.viewer.Viewer
import com.shinku.reader.ui.reader.viewer.pager.PagerViewer
import com.shinku.reader.ui.reader.viewer.pager.R2LPagerViewer
import com.shinku.reader.util.chapter.filterDownloaded
import com.shinku.reader.util.chapter.removeDuplicates
import com.shinku.reader.util.editCover
import com.shinku.reader.util.lang.byteSize
import com.shinku.reader.util.lang.takeBytes
import com.shinku.reader.util.storage.DiskUtil
import com.shinku.reader.util.storage.DiskUtil.MAX_FILE_NAME_BYTES
import com.shinku.reader.util.storage.cacheImageDir
import com.shinku.reader.util.system.activeNetworkState
import com.shinku.reader.util.system.getBitmapOrNull
import dev.icerock.moko.resources.StringResource
import eu.kanade.tachiyomi.source.local.isLocal
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.source.online.MetadataSource
import eu.kanade.tachiyomi.source.online.all.MergedSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import logcat.LogPriority
import tachiyomi.decoder.ImageDecoder
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.Date
import java.util.concurrent.ConcurrentHashMap

private const val AUTO_PRETRANSLATE_RETRY_DELAY_MS = 10_000L
private const val AUTO_PRETRANSLATE_MAX_ATTEMPTS = 3

/**
 * Presenter used by the activity to perform background operations.
 */
class ReaderViewModel(
    private val app: Application,
    savedState: SavedStateHandle,
    private val sourceManager: SourceManager,
    private val downloadManager: DownloadManager,
    private val downloadProvider: DownloadProvider,
    private val tempFileManager: UniFileTempFileManager,
    private val imageSaver: ImageSaver,
    val readerPreferences: ReaderPreferences,
    private val basePreferences: BasePreferences,
    private val downloadPreferences: DownloadPreferences,
    private val trackPreferences: TrackPreferences,
    private val syncTrack: SyncTrack,
    private val getManga: GetManga,
    private val getChaptersByMangaId: GetChaptersByMangaId,
    private val getNextChapters: GetNextChapters,
    private val upsertHistory: UpsertHistory,
    private val updateChapter: UpdateChapter,
    private val setMangaViewerFlags: SetMangaViewerFlags,
    private val getIncognitoState: GetIncognitoState,
    private val libraryPreferences: LibraryPreferences,
    // SY -->
    private val syncPreferences: SyncPreferences,
    private val uiPreferences: UiPreferences,
    private val getFlatMetadataById: GetFlatMetadataById,
    private val getMergedMangaById: GetMergedMangaById,
    private val getMergedReferencesById: GetMergedReferencesById,
    private val getMergedChaptersByMangaId: GetMergedChaptersByMangaId,
    private val setReadStatus: SetReadStatus,
    private val geminiVibeSearch: com.shinku.reader.domain.source.interactor.GeminiVibeSearch,
    private val textRecognitionInteractor: com.shinku.reader.domain.source.interactor.TextRecognitionInteractor,
    private val panelDetectionInteractor: com.shinku.reader.domain.source.interactor.PanelDetectionInteractor,
    private val shinkuPreferences: com.shinku.reader.exh.source.ShinKuPreferences,
    private val atmosphericAudioManager: com.shinku.reader.ui.reader.audio.AtmosphericAudioManager = Injekt.get(),
    private val mlKitTranslationInteractor: com.shinku.reader.domain.source.interactor.MlKitTranslationInteractor = Injekt.get(),
    private val aiEngineRegistry: com.shinku.reader.domain.ai.AiEngineRegistry = Injekt.get(),
    private val chapterCache: com.shinku.reader.data.cache.ChapterCache = Injekt.get(),
    // SY <--
) : ViewModel() {

    private val mutableState = MutableStateFlow(State(translationVisible = shinkuPreferences.liveTranslation().get()))
    val state = mutableState.asStateFlow()

    private val eventChannel = Channel<Event>()
    val eventFlow = eventChannel.receiveAsFlow()

    private fun localized(resource: StringResource, vararg args: Any): String = app.stringResource(resource, *args)

    /**
     * The manga loaded in the reader. It can be null when instantiated for a short time.
     */
    val manga: Manga?
        get() = state.value.manga

    private val readerPosition = ReaderPosition(savedState)
    private val chapterId get() = readerPosition.chapterId
    private val progressWriter = ReaderProgressWriter(viewModelScope)

    /**
     * The chapter loader for the loaded manga. It'll be null until [manga] is set.
     */
    private var loader: ChapterLoader? = null

    /**
     * The time the chapter was started reading
     */
    private var chapterReadStartTime: kotlin.time.TimeMark? = null

    private var lastPageChangeTime: Long = System.currentTimeMillis()
    private val pageTurnTimes = mutableListOf<Long>()

    private var sampledMangaId: Long? = null
    private val pageAspectRatios = mutableListOf<Float>()

    private var chapterToDownload: Download? = null

    private val unfilteredChapterList by lazy {
        val manga = manga!!
        runBlocking {
            if (manga.source == MERGED_SOURCE_ID) {
                getMergedChaptersByMangaId.await(manga.id, applyScanlatorFilter = false)
            } else {
                getChaptersByMangaId.await(manga.id, applyScanlatorFilter = false)
            }
        }
    }

    /**
     * Chapter list for the active manga. It's retrieved lazily and should be accessed for the first
     * time in a background thread to avoid blocking the UI.
     */
    private val chapterList by lazy {
        val manga = manga!!
        // SY -->
        val (chapters, mangaMap) = runBlocking {
            if (manga.source == MERGED_SOURCE_ID) {
                getMergedChaptersByMangaId.await(manga.id, applyScanlatorFilter = true) to
                    getMergedMangaById.await(manga.id)
                        .associateBy { it.id }
            } else {
                getChaptersByMangaId.await(manga.id, applyScanlatorFilter = true) to null
            }
        }
        fun isChapterDownloaded(chapter: Chapter): Boolean {
            val chapterManga = mangaMap?.get(chapter.mangaId) ?: manga
            return downloadManager.isChapterDownloaded(
                chapterName = chapter.name,
                chapterScanlator = chapter.scanlator,
                chapterUrl = chapter.url,
                mangaTitle = chapterManga.ogTitle,
                sourceId = chapterManga.source,
            )
        }
        // SY <--

        val selectedChapter = chapters.find { it.id == chapterId }
            ?: error(localized(MR.strings.chapter_not_found))

        val chaptersForReader = when {
            (readerPreferences.skipRead().get() || readerPreferences.skipFiltered().get()) -> {
                val filteredChapters = chapters.filterNot {
                    when {
                        readerPreferences.skipRead().get() && it.read -> true
                        readerPreferences.skipFiltered().get() -> {
                            (manga.unreadFilterRaw == Manga.CHAPTER_SHOW_READ && !it.read) ||
                                (manga.unreadFilterRaw == Manga.CHAPTER_SHOW_UNREAD && it.read) ||
                                // SY -->
                                (
                                    manga.downloadedFilterRaw == Manga.CHAPTER_SHOW_DOWNLOADED &&
                                        !isChapterDownloaded(it)
                                    ) ||
                                (
                                    manga.downloadedFilterRaw == Manga.CHAPTER_SHOW_NOT_DOWNLOADED &&
                                        isChapterDownloaded(it)
                                    ) ||
                                // SY <--
                                (manga.bookmarkedFilterRaw == Manga.CHAPTER_SHOW_BOOKMARKED && !it.bookmark) ||
                                (manga.bookmarkedFilterRaw == Manga.CHAPTER_SHOW_NOT_BOOKMARKED && it.bookmark)
                        }
                        else -> false
                    }
                }

                if (filteredChapters.any { it.id == chapterId }) {
                    filteredChapters
                } else {
                    filteredChapters + listOf(selectedChapter)
                }
            }
            else -> chapters
        }

        chaptersForReader
            .sortedWith(getChapterSort(manga, sortDescending = false))
            .run {
                if (readerPreferences.skipDupe().get()) {
                    removeDuplicates(selectedChapter)
                } else {
                    this
                }
            }
            .run {
                if (basePreferences.downloadedOnly().get()) {
                    filterDownloaded(manga, mangaMap)
                } else {
                    this
                }
            }
            .map { it.toDbChapter() }
            .map { ReaderChapter(it, mangaMap?.get(it.manga_id) ?: manga) }
    }

    private val incognitoMode: Boolean by lazy { getIncognitoState.await(manga?.source) }
    private val downloadAheadAmount = downloadPreferences.autoDownloadWhileReading().get()

    init {
        // SY -->
        state.map { it.manga }
            .distinctUntilChanged()
            .filterNotNull()
            .onEach { manga ->
                val request = ImageRequest.Builder(app)
                    .data(manga)
                    .build()
                val result = app.imageLoader.execute(request)
                if (result is SuccessResult) {
                    val bitmap = result.image.asDrawable(app.resources).getBitmapOrNull()
                    if (bitmap != null) {
                        val paletteBitmap = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O && bitmap.config == android.graphics.Bitmap.Config.HARDWARE) {
                            bitmap.copy(android.graphics.Bitmap.Config.ARGB_8888, false)
                        } else {
                            bitmap
                        }
                        if (paletteBitmap != null) {
                            val palette = Palette.from(paletteBitmap).generate()
                            val color = palette.getVibrantColor(
                                palette.getDominantColor(0),
                            )
                            if (color != 0) {
                                mutableState.update { it.copy(coverColor = color) }
                            }
                        }
                    }
                }
            }
            .launchIn(viewModelScope)

        state.mapLatest { it.ehAutoscrollFreq }
            .distinctUntilChanged()
            .drop(1)
            .onEach { text ->
                val parsed = text.toDoubleOrNull()

                if (parsed == null || parsed <= 0 || parsed > 9999) {
                    readerPreferences.autoscrollInterval().set(-1f)
                    mutableState.update { it.copy(isAutoScrollEnabled = false) }
                } else {
                    readerPreferences.autoscrollInterval().set(parsed.toFloat())
                    mutableState.update { it.copy(isAutoScrollEnabled = true) }
                }
            }
            .launchIn(viewModelScope)

        combine(
            state.map { it.manga }.distinctUntilChanged(),
            shinkuPreferences.atmosphericAudio().changes(),
            shinkuPreferences.atmosphericAudioVolume().changes(),
            shinkuPreferences.atmosphericAudioOverride().changes(),
        ) { manga, enabled, volume, override ->
            listOf(manga, enabled, volume, override)
        }
            .distinctUntilChanged()
            .onEach {
                val manga = state.value.manga
                val enabled = shinkuPreferences.atmosphericAudio().get()
                val volume = shinkuPreferences.atmosphericAudioVolume().get()
                if (enabled && manga != null) {
                    atmosphericAudioManager.play(manga.genre ?: emptyList(), volume)
                } else {
                    atmosphericAudioManager.stop()
                }
            }
            .launchIn(viewModelScope)
        // SY <--
    }

    fun pauseAtmosphericAudio() {
        atmosphericAudioManager.pause()
    }

    fun resumeAtmosphericAudio() {
        atmosphericAudioManager.resume()
    }

    fun stopAtmosphericAudio() {
        atmosphericAudioManager.stop()
    }

    override fun onCleared() {
        mlKitTranslationInteractor.close()
        atmosphericAudioManager.stop()
        val currentChapters = state.value.viewerChapters
        if (currentChapters != null) {
            currentChapters.unref()
            chapterToDownload?.let {
                downloadManager.addDownloadsToStartOfQueue(listOf(it))
            }
        }
    }

    /**
     * Called when the user pressed the back button and is going to leave the reader. Used to
     * trigger deletion of the downloaded chapters.
     */
    fun onActivityFinish() {
        deletePendingChapters()
    }

    /**
     * Whether this presenter is initialized yet.
     */
    fun needsInit(): Boolean {
        return manga == null
    }

    /**
     * Initializes this presenter with the given [mangaId] and [initialChapterId]. This method will
     * fetch the manga from the database and initialize the initial chapter.
     */
    suspend fun init(mangaId: Long, initialChapterId: Long /* SY --> */, page: Int?/* SY <-- */): Result<Boolean> {
        if (!needsInit()) return Result.success(true)
        return withIOContext {
            try {
                val manga = getManga.await(mangaId)
                if (manga != null) {
                    // SY -->
                    sourceManager.isInitialized.first { it }
                    val source = sourceManager.getOrStub(manga.source)
                    val metadataSource = source.getMainSource<MetadataSource<*, *>>()
                    val metadata = if (metadataSource != null) {
                        getFlatMetadataById.await(mangaId)?.raise(metadataSource.metaClass)
                    } else {
                        null
                    }
                    val mergedReferences = if (source is MergedSource) {
                        runBlocking {
                            getMergedReferencesById.await(manga.id)
                        }
                    } else {
                        emptyList()
                    }
                    val mergedManga = if (source is MergedSource) {
                        runBlocking {
                            getMergedMangaById.await(manga.id)
                        }.associateBy { it.id }
                    } else {
                        emptyMap()
                    }
                    val relativeTime = uiPreferences.relativeTime().get()
                    val autoScrollFreq = readerPreferences.autoscrollInterval().get()
                    // SY <--
                    mutableState.update {
                        it.copy(
                            manga = manga,
                            /* SY --> */
                            meta = metadata,
                            mergedManga = mergedManga,
                            dateRelativeTime = relativeTime,
                            ehAutoscrollFreq = if (autoScrollFreq == -1f) {
                                ""
                            } else {
                                autoScrollFreq.toString()
                            },
                            isAutoScrollEnabled = autoScrollFreq != -1f,
                            /* SY <-- */
                        )
                    }
                    val requestedPage = withUIContext {
                        readerPosition.initialPage(initialChapterId, page).also { initialPage ->
                            readerPosition.save(chapterId ?: initialChapterId, initialPage)
                        }
                    }

                    val context = app
                    // val source = sourceManager.getOrStub(manga.source)
                    loader = ChapterLoader(
                        context = context,
                        downloadManager = downloadManager,
                        downloadProvider = downloadProvider,
                        manga = manga,
                        source = source, /* SY --> */
                        sourceManager = sourceManager,
                        readerPrefs = readerPreferences,
                        mergedReferences = mergedReferences,
                        mergedManga = mergedManga,
                        avgPageTimeProvider = { state.value.avgPageTime },
                        canLoadAhead = ::canLoadAhead, /* SY <-- */
                    )

                    loadChapter(
                        loader!!,
                        chapterList.first { chapterId == it.chapter.id },
                        /* SY --> */requestedPage, /* SY <-- */
                    )
                    Result.success(true)
                } else {
                    // Unlikely but okay
                    Result.success(false)
                }
            } catch (e: Throwable) {
                if (e is CancellationException) {
                    throw e
                }
                Result.failure(e)
            }
        }
    }

    // SY -->
    fun getChapters(): List<ReaderChapterItem> {
        val manga = manga ?: return emptyList()
        val mangaList = state.value.mergedManga?.takeIf { it.isNotEmpty() } ?: mapOf(manga.id to manga)
        val currentChapter = getCurrentChapter()

        return chapterList.map {
            ReaderChapterItem(
                chapter = it.chapter.toDomainChapter()!!,
                manga = mangaList[it.chapter.manga_id] ?: manga,
                isCurrent = it.chapter.id == currentChapter?.chapter?.id,
                dateFormat = UiPreferences.dateFormat(uiPreferences.dateFormat().get()),
            )
        }
    }
    // SY <--

    /**
     * Loads the given [chapter] with this [loader] and updates the currently active chapters.
     * Callers must handle errors.
     */
    private suspend fun loadChapter(
        loader: ChapterLoader,
        chapter: ReaderChapter,
        // SY -->
        page: Int? = null,
        // SY <--
    ): ViewerChapters {
        loader.loadChapter(chapter /* SY --> */, page/* SY <-- */)

        val chapterPos = chapterList.indexOf(chapter)
        val newChapters = ViewerChapters(
            chapter,
            chapterList.getOrNull(chapterPos - 1),
            chapterList.getOrNull(chapterPos + 1),
        )
        preloadNextChapterAfter(newChapters)

        withUIContext {
            readerPosition.save(chapter.chapter.id!!, chapter.requestedPage)
            mutableState.update {
                // Add new references first to avoid unnecessary recycling
                newChapters.ref()
                it.viewerChapters?.unref()

                chapterToDownload = cancelQueuedDownloads(newChapters.currChapter)
                it.copy(
                    viewerChapters = newChapters,
                    bookmarked = newChapters.currChapter.chapter.bookmark,
                )
            }
        }
        return newChapters
    }

    private var nextChapterPreloadJob: Job? = null

    /**
     * Preloads the next chapter of [chapters] once the current one has loaded, so it doesn't take bandwidth from the
     * pages being read. Skipped when loading ahead isn't allowed on this network.
     */
    private fun preloadNextChapterAfter(chapters: ViewerChapters) {
        val nextChapter = chapters.nextChapter ?: return
        nextChapterPreloadJob?.cancel()
        nextChapterPreloadJob = viewModelScope.launch(Dispatchers.IO) {
            if (!canLoadAhead()) return@launch
            val current = chapters.currChapter
            // Only online pages load in the background; other loaders load a page once it's shown
            if (current.pageLoader is HttpPageLoader) {
                current.pages.orEmpty().forEach { page ->
                    page.statusFlow.first { it == Page.State.Ready || it is Page.State.Error }
                }
            }
            preload(nextChapter)
        }
    }

    /**
     * Whether online chapters may load past the pages near the one being read.
     */
    private fun canLoadAhead(): Boolean =
        !readerPreferences.loadAheadOnlyOverWifi().get() || app.activeNetworkState().isWifi

    /**
     * Called when the user changed to the given [chapter] when changing pages from the viewer.
     * It's used only to set this chapter as active.
     */
    private fun loadNewChapter(chapter: ReaderChapter) {
        val loader = loader ?: return

        viewModelScope.launchIO {
            logcat { "Loading ${chapter.chapter.url}" }

            updateHistory()
            restartReadTimer()

            try {
                loadChapter(loader, chapter)
            } catch (e: Throwable) {
                if (e is CancellationException) {
                    throw e
                }
                logcat(LogPriority.ERROR, e)
            }
        }
    }

    fun loadNewChapterFromDialog(chapter: Chapter) {
        viewModelScope.launchIO {
            val newChapter = chapterList.firstOrNull { it.chapter.id == chapter.id } ?: return@launchIO
            loadAdjacent(newChapter)
        }
    }

    /**
     * Called when the user is going to load the prev/next chapter through the toolbar buttons.
     */
    private suspend fun loadAdjacent(chapter: ReaderChapter) {
        val loader = loader ?: return

        logcat { "Loading adjacent ${chapter.chapter.url}" }

        mutableState.update { it.copy(isLoadingAdjacentChapter = true) }
        try {
            withIOContext {
                loadChapter(loader, chapter)
            }
        } catch (e: Throwable) {
            if (e is CancellationException) {
                throw e
            }
            logcat(LogPriority.ERROR, e)
        } finally {
            mutableState.update { it.copy(isLoadingAdjacentChapter = false) }
        }
    }

    /**
     * Called when the viewers decide it's a good time to preload a [chapter] and improve the UX so
     * that the user doesn't have to wait too long to continue reading.
     */
    suspend fun preload(chapter: ReaderChapter) {
        if (chapter.state is ReaderChapter.State.Loaded || chapter.state == ReaderChapter.State.Loading) {
            return
        }

        if (chapter.pageLoader?.isLocal == false) {
            val manga = /* SY --> */ state.value.mergedManga?.get(chapter.chapter.manga_id) ?: /* SY <-- */ manga ?: return
            val dbChapter = chapter.chapter
            val isDownloaded = downloadManager.isChapterDownloaded(
                dbChapter.name,
                dbChapter.scanlator,
                dbChapter.url,
                /* SY --> */ manga.ogTitle /* SY <-- */,
                manga.source,
                skipCache = true,
            )
            if (isDownloaded) {
                chapter.state = ReaderChapter.State.Wait
            }
        }

        if (chapter.state != ReaderChapter.State.Wait && chapter.state !is ReaderChapter.State.Error) {
            return
        }

        val loader = loader ?: return
        try {
            logcat { "Preloading ${chapter.chapter.url}" }
            loader.loadChapter(chapter)
        } catch (e: Throwable) {
            if (e is CancellationException) {
                throw e
            }
            return
        }
        eventChannel.trySend(Event.ReloadViewerChapters)
    }

    fun onViewerLoaded(viewer: Viewer?) {
        mutableState.update {
            it.copy(viewer = viewer)
        }
    }

    /**
     * Called from the viewer whenever a [page] has its dimensions loaded.
     */
    fun onPageDimensionsLoaded(page: ReaderPage, width: Int, height: Int) {
        val manga = manga ?: return
        if (readerPreferences.useAutoWebtoon().get() &&
            manga.readingMode.toInt() == ReadingMode.DEFAULT.flagValue
        ) {
            val mangaId = manga?.id
            if (mangaId != null) {
                if (sampledMangaId != mangaId) {
                    sampledMangaId = mangaId
                    pageAspectRatios.clear()
                }

                if (pageAspectRatios.size < 5) {
                    if (width > 0 && height > 0) {
                        pageAspectRatios.add(height.toFloat() / width.toFloat())
                    }

                    if (pageAspectRatios.size == 5) {
                        val webtoonCount = pageAspectRatios.count { it > 2.0f }
                        if (webtoonCount >= 3) {
                            setMangaReadingMode(ReadingMode.WEBTOON)
                            eventChannel.trySend(Event.ShowSnackbar(SYMR.strings.eh_auto_webtoon_snack))
                        }
                    }
                }
            }
        }
    }

    /**
     * Called every time a page changes on the reader. Used to mark the flag of chapters being
     * read, update tracking services, enqueue downloaded chapter deletion, and updating the active chapter if this
     * [page]'s chapter is different from the currently active.
     */
    fun onPageSelected(
        page: ReaderPage,
        currentPageText: String,
        /* SY --> */
        hasExtraPage: Boolean,
        /* SY <-- */
        panelProgress: Pair<Int, Int>? = null,
        chapterProgress: Float? = null,
    ) {
        mutableState.update {
            it.copy(
                activePage = page,
                currentPanelIndex = panelProgress?.first ?: 0,
                currentPanelCount = panelProgress?.second ?: 0,
            )
        }
        // InsertPage doesn't change page progress
        if (page is InsertPage) {
            mutableState.update { it.copy(currentPageText = currentPageText) }
            schedulePageTranslation(page.translationOwner)
            return
        }

        // SY -->
        val now = System.currentTimeMillis()
        val duration = now - lastPageChangeTime
        lastPageChangeTime = now

        // Filter out durations that are too short (< 500ms) or too long (> 2 mins)
        if (duration in 500..120_000) {
            pageTurnTimes.add(duration)
            if (pageTurnTimes.size > 10) {
                pageTurnTimes.removeAt(0)
            }
            val avg = if (pageTurnTimes.isNotEmpty()) pageTurnTimes.average().toLong() else 0L
            mutableState.update { it.copy(currentPageText = currentPageText, avgPageTime = avg) }
        } else {
            mutableState.update { it.copy(currentPageText = currentPageText) }
        }
        // SY <--

        val selectedChapter = page.chapter
        val pages = selectedChapter.pages ?: return
        val pageIndex = page.index
        val changedChapter = selectedChapter != getCurrentChapter()
        selectedChapter.requestedPage = pageIndex
        readerPosition.save(selectedChapter.chapter.id!!, pageIndex)
        mutableState.update { it.copy(currentPage = pageIndex + 1) }

        // Save last page read and mark as read if needed
        progressWriter.enqueue {
            updateChapterProgress(selectedChapter, page/* SY --> */, hasExtraPage/* SY <-- */)
        }

        if (changedChapter) {
            logcat { "Setting ${selectedChapter.chapter.url} as active" }
            loadNewChapter(selectedChapter)
        }

        val inDownloadRange = page.number.toDouble() / pages.size > 0.25
        if (inDownloadRange) {
            downloadNextChapters()
        }

        scheduleVisibleTranslations(page)
        if (shinkuPreferences.preTranslateNextChapter().get()) {
            maybePreTranslateNextChapter(selectedChapter, page, chapterProgress)
        }

        eventChannel.trySend(Event.PageChanged)
    }

    fun onReadingProgress(progress: Float) {
        if (!shinkuPreferences.preTranslateNextChapter().get()) return
        val chapter = state.value.currentChapter ?: return
        val page = state.value.activePage ?: return
        if (chapter.chapter.id != page.chapter.chapter.id) return
        maybePreTranslateNextChapter(chapter, page, progress)
    }

    private fun downloadNextChapters() {
        if (downloadAheadAmount == 0) return
        val manga = manga ?: return

        // Only download ahead if current + next chapter is already downloaded too to avoid jank
        if (getCurrentChapter()?.pageLoader !is DownloadPageLoader) return
        val nextChapter = state.value.viewerChapters?.nextChapter?.chapter ?: return

        // SY -->
        val mangas = state.value.mergedManga ?: mapOf(manga.id to manga)
        val nextChapterManga = mangas[nextChapter.manga_id] ?: return
        // SY <--

        viewModelScope.launchIO {
            val isNextChapterDownloaded = downloadManager.isChapterDownloaded(
                nextChapter.name,
                nextChapter.scanlator,
                nextChapter.url,
                // SY -->
                nextChapterManga.ogTitle,
                nextChapterManga.source,
                // SY <--
            )
            if (!isNextChapterDownloaded) return@launchIO

            val chaptersToDownload = getNextChapters.await(manga.id, nextChapter.id!!).run {
                if (readerPreferences.skipDupe().get()) {
                    removeDuplicates(nextChapter.toDomainChapter()!!)
                } else {
                    this
                }
            }.take(downloadAheadAmount)

            // SY -->
            chaptersToDownload.groupBy { it.mangaId }.forEach { (mangaId, chapters) ->
                val chapterManga = mangas[mangaId] ?: return@forEach
                downloadManager.downloadChapters(
                    chapterManga,
                    chapters,
                )
            }
            // SY <--
        }
    }

    /**
     * Removes [currentChapter] from download queue
     * if setting is enabled and [currentChapter] is queued for download
     */
    private fun cancelQueuedDownloads(currentChapter: ReaderChapter): Download? {
        return downloadManager.getQueuedDownloadOrNull(currentChapter.chapter.id!!.toLong())?.also {
            downloadManager.cancelQueuedDownloads(listOf(it))
        }
    }

    /**
     * Determines if deleting option is enabled and nth to last chapter actually exists.
     * If both conditions are satisfied enqueues chapter for delete
     * @param currentChapter current chapter, which is going to be marked as read.
     */
    private fun deleteChapterIfNeeded(currentChapter: ReaderChapter) {
        val removeAfterReadSlots = downloadPreferences.removeAfterReadSlots().get()
        if (removeAfterReadSlots == -1) return

        // Determine which chapter should be deleted and enqueue
        val currentChapterPosition = chapterList.indexOf(currentChapter)
        val chapterToDelete = chapterList.getOrNull(currentChapterPosition - removeAfterReadSlots)

        // If chapter is completely read, no need to download it
        chapterToDownload = null

        if (chapterToDelete == null || !chapterToDelete.chapter.read) return

        val markDuplicateAsRead = libraryPreferences.markDuplicateReadChapterAsRead().get()
            .contains(LibraryPreferences.MARK_DUPLICATE_CHAPTER_READ_EXISTING)
        val duplicateChapters = if (markDuplicateAsRead) {
            unfilteredChapterList
                .filter {
                    it.id != chapterToDelete.chapter.id &&
                        it.isRecognizedNumber &&
                        it.chapterNumber.toFloat() == chapterToDelete.chapter.chapter_number
                }
                .map { it.copy(read = true) }
        } else {
            emptyList()
        }
        enqueueDeleteReadChapters(listOf(chapterToDelete.chapter.toDomainChapter()!!) + duplicateChapters, chapterToDelete)
    }

    /**
     * Saves the chapter progress (last read page and whether it's read)
     * if incognito mode isn't on.
     */
    private suspend fun updateChapterProgress(
        readerChapter: ReaderChapter,
        page: Page/* SY --> */,
        hasExtraPage: Boolean, /* SY <-- */
    ) {
        val pageIndex = page.index
        val syncTriggerOpt = syncPreferences.getSyncTriggerOptions()
        val isSyncEnabled = syncPreferences.isSyncEnabled()

        if (!incognitoMode && page.status !is Page.State.Error) {
            readerChapter.chapter.last_page_read = pageIndex
            val wasRead = readerChapter.chapter.read

            // SY -->
            if (
                readerChapter.pages?.lastIndex == pageIndex ||
                (hasExtraPage && readerChapter.pages?.lastIndex?.minus(1) == page.index)
            ) {
                // SY <--
                updateChapterProgressOnComplete(readerChapter)

                // Check if syncing is enabled for chapter read:
                if (isSyncEnabled && syncTriggerOpt.syncOnChapterRead) {
                    SyncDataJob.startNow(app)
                }
            }

            updateChapter.await(
                ChapterUpdate(
                    id = readerChapter.chapter.id!!,
                    read = readerChapter.chapter.read,
                    lastPageRead = pageIndex.toLong(),
                ),
            )
            if (!wasRead && readerChapter.chapter.read) {
                notifyChapterRead(readerChapter)
            }

            // SY -->
            // Check if syncing is enabled for chapter open:
            if (isSyncEnabled && syncTriggerOpt.syncOnChapterOpen && readerChapter.chapter.last_page_read == 0) {
                SyncDataJob.startNow(app)
            }
            // SY <--
        }
    }

    private suspend fun notifyChapterRead(readerChapter: ReaderChapter) {
        val webhooks = WebhookNotifications(app)
        if (!webhooks.enabled) return
        val mangaId = readerChapter.chapter.manga_id ?: return
        val series = getManga.await(mangaId) ?: return
        val chapters = try {
            getChaptersByMangaId.await(series.id, applyScanlatorFilter = true)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return
        }
        if (chapters.none { it.id == readerChapter.chapter.id && it.read }) return
        webhooks.notify(WebhookEvent.CHAPTER_READ, series.title)
        val completed = series.status.toInt() in setOf(SManga.COMPLETED, SManga.PUBLISHING_FINISHED)
        if (completed && chapters.all { it.read }) webhooks.notify(WebhookEvent.SERIES_FINISHED, series.title)
    }

    private suspend fun updateChapterProgressOnComplete(readerChapter: ReaderChapter) {
        readerChapter.chapter.read = true
        // SY -->
        if (manga?.isEhBasedManga() == true) {
            viewModelScope.launchNonCancellable {
                val chapterUpdates = unfilteredChapterList
                    .filter { it.sourceOrder > readerChapter.chapter.source_order }
                    .map { chapter ->
                        ChapterUpdate(
                            id = chapter.id,
                            read = true,
                        )
                    }
                updateChapter.awaitAll(chapterUpdates)
            }
        }
        // SY <--

        updateTrackChapterRead(readerChapter)
        deleteChapterIfNeeded(readerChapter)

        val markDuplicateAsRead = libraryPreferences.markDuplicateReadChapterAsRead().get()
            .contains(LibraryPreferences.MARK_DUPLICATE_CHAPTER_READ_EXISTING)
        if (!markDuplicateAsRead) return

        val duplicateUnreadChapters = unfilteredChapterList
            .mapNotNull { chapter ->
                if (
                    !chapter.read &&
                    chapter.isRecognizedNumber &&
                    chapter.chapterNumber.toFloat() == readerChapter.chapter.chapter_number
                ) {
                    ChapterUpdate(id = chapter.id, read = true)
                } else {
                    null
                }
            }
        updateChapter.awaitAll(duplicateUnreadChapters)
        // SY -->
        duplicateUnreadChapters.forEach { chapterUpdate ->
            val chapter = unfilteredChapterList.first { it.id == chapterUpdate.id }
            deleteChapterIfNeeded(ReaderChapter(chapter))
        }
        // SY <--
    }

    fun restartReadTimer() {
        chapterReadStartTime = kotlin.time.TimeSource.Monotonic.markNow()
    }

    /**
     * Saves the chapter last read history if incognito mode isn't on.
     */
    suspend fun updateHistory() {
        getCurrentChapter()?.let { readerChapter ->
            if (incognitoMode) return@let

            val chapterId = readerChapter.chapter.id!!
            val endTime = Date()
            val sessionReadDuration = chapterReadStartTime?.elapsedNow()?.inWholeMilliseconds ?: 0L

            upsertHistory.await(HistoryUpdate(chapterId, endTime, sessionReadDuration))
            chapterReadStartTime = null
        }
    }

    /**
     * Called from the activity to load and set the next chapter as active.
     */
    suspend fun loadNextChapter() {
        val nextChapter = state.value.viewerChapters?.nextChapter ?: return
        loadAdjacent(nextChapter)
    }

    /**
     * Called from the activity to load and set the previous chapter as active.
     */
    suspend fun loadPreviousChapter() {
        val prevChapter = state.value.viewerChapters?.prevChapter ?: return
        loadAdjacent(prevChapter)
    }

    /**
     * Returns the currently active chapter.
     */
    private fun getCurrentChapter(): ReaderChapter? {
        return state.value.currentChapter
    }

    fun getSource() = manga?.source?.let { sourceManager.getOrStub(it) } as? HttpSource

    fun getChapterUrl(): String? {
        val current = getCurrentChapter() ?: return null
        val sChapter = current.chapter
        val source = getSource() ?: return null
        val currentManga = current.manga ?: manga

        eu.kanade.tachiyomi.source.online.ChapterMemoCache.ensureChapterMemo(
            sourceId = source.id,
            chapter = sChapter,
            mangaUrl = currentManga?.url,
            mangaTitle = currentManga?.ogTitle,
            mangaMemo = currentManga?.toSManga()?.memo,
        )

        return try {
            source.getChapterUrl(sChapter)
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e)
            null
        }
    }

    /**
     * Bookmarks the currently active chapter.
     */
    fun toggleChapterBookmark() {
        val chapter = getCurrentChapter()?.chapter ?: return
        val bookmarked = !chapter.bookmark
        chapter.bookmark = bookmarked

        viewModelScope.launchNonCancellable {
            updateChapter.await(
                ChapterUpdate(
                    id = chapter.id!!.toLong(),
                    bookmark = bookmarked,
                ),
            )
        }

        mutableState.update {
            it.copy(
                bookmarked = bookmarked,
            )
        }
    }

    // SY -->
    fun toggleBookmark(chapterId: Long, bookmarked: Boolean) {
        val chapter = chapterList.find { it.chapter.id == chapterId }?.chapter ?: return
        chapter.bookmark = bookmarked
        viewModelScope.launchNonCancellable {
            updateChapter.await(
                ChapterUpdate(
                    id = chapterId,
                    bookmark = bookmarked,
                ),
            )
        }
    }
    // SY <--

    /**
     * Returns the viewer position used by this manga or the default one.
     */
    fun getMangaReadingMode(resolveDefault: Boolean = true): Int {
        val default = readerPreferences.defaultReadingMode().get()
        val manga = manga ?: return default
        val readingMode = ReadingMode.fromPreference(manga.readingMode.toInt())
        // SY -->
        return when {
            resolveDefault && readingMode == ReadingMode.DEFAULT && readerPreferences.useAutoWebtoon().get() -> {
                manga.defaultReaderType(manga.mangaType(sourceName = sourceManager.get(manga.source)?.name))
                    ?: default
            }
            resolveDefault && readingMode == ReadingMode.DEFAULT -> default
            else -> manga.readingMode.toInt()
        }
        // SY <--
    }

    /**
     * Updates the viewer position for the open manga.
     */
    fun setMangaReadingMode(readingMode: ReadingMode) {
        val manga = manga ?: return
        runBlocking(Dispatchers.IO) {
            setMangaViewerFlags.awaitSetReadingMode(manga.id, readingMode.flagValue.toLong())
            val currChapters = state.value.viewerChapters
            if (currChapters != null) {
                // Save current page
                val currChapter = currChapters.currChapter
                currChapter.requestedPage = currChapter.chapter.last_page_read

                mutableState.update {
                    it.copy(
                        manga = getManga.await(manga.id),
                        viewerChapters = currChapters,
                    )
                }
                eventChannel.send(Event.ReloadViewerChapters)
            }
        }
    }

    /**
     * Returns the orientation type used by this manga or the default one.
     */
    fun getMangaOrientation(resolveDefault: Boolean = true): Int {
        val default = readerPreferences.defaultOrientationType().get()
        val orientation = ReaderOrientation.fromPreference(manga?.readerOrientation?.toInt())
        return when {
            resolveDefault && orientation == ReaderOrientation.DEFAULT -> default
            else -> manga?.readerOrientation?.toInt() ?: default
        }
    }

    /**
     * Updates the orientation type for the open manga.
     */
    fun setMangaOrientationType(orientation: ReaderOrientation) {
        val manga = manga ?: return
        viewModelScope.launchIO {
            setMangaViewerFlags.awaitSetOrientation(manga.id, orientation.flagValue.toLong())
            val currChapters = state.value.viewerChapters
            if (currChapters != null) {
                // Save current page
                val currChapter = currChapters.currChapter
                currChapter.requestedPage = currChapter.chapter.last_page_read

                mutableState.update {
                    it.copy(
                        manga = getManga.await(manga.id),
                        viewerChapters = currChapters,
                    )
                }
                eventChannel.send(Event.SetOrientation(getMangaOrientation()))
                eventChannel.send(Event.ReloadViewerChapters)
            }
        }
    }

    // SY -->
    fun toggleCropBorders(): Boolean {
        val readingMode = getMangaReadingMode()
        val isPagerType = ReadingMode.isPagerType(readingMode)
        val isWebtoon = ReadingMode.WEBTOON.flagValue == readingMode
        return if (isPagerType) {
            readerPreferences.cropBorders().toggle()
        } else if (isWebtoon) {
            readerPreferences.cropBordersWebtoon().toggle()
        } else {
            readerPreferences.cropBordersContinuousVertical().toggle()
        }
    }
    // SY <--

    /**
     * Generate a filename for the given [manga] and [page]
     */
    private fun generateFilename(
        manga: Manga,
        page: ReaderPage,
    ): String {
        val chapter = page.chapter.chapter
        val filenameSuffix = " - ${page.number}"
        return DiskUtil.buildValidFilename(
            "${manga.title} - ${chapter.name}",
            DiskUtil.MAX_FILE_NAME_BYTES - filenameSuffix.byteSize(),
        ) + filenameSuffix
    }

    fun showMenus(visible: Boolean) {
        mutableState.update { it.copy(menuVisible = visible) }
    }

    // SY -->
    fun showEhUtils(visible: Boolean) {
        mutableState.update { it.copy(ehUtilsVisible = visible) }
    }

    fun setIndexChapterToShift(index: Long?) {
        mutableState.update { it.copy(indexChapterToShift = index) }
    }

    fun setIndexPageToShift(index: Int?) {
        mutableState.update { it.copy(indexPageToShift = index) }
    }

    fun openChapterListDialog() {
        mutableState.update { it.copy(dialog = Dialog.ChapterList) }
    }

    fun setDoublePages(doublePages: Boolean) {
        mutableState.update { it.copy(doublePages = doublePages) }
    }

    fun openAutoScrollHelpDialog() {
        mutableState.update { it.copy(dialog = Dialog.AutoScrollHelp) }
    }

    fun openBoostPageHelp() {
        mutableState.update { it.copy(dialog = Dialog.BoostPageHelp) }
    }

    fun openRetryAllHelp() {
        mutableState.update { it.copy(dialog = Dialog.RetryAllHelp) }
    }

    fun toggleAutoScroll(enabled: Boolean) {
        mutableState.update { it.copy(autoScroll = enabled) }
    }

    fun setAutoScrollFrequency(frequency: String) {
        mutableState.update { it.copy(ehAutoscrollFreq = frequency) }
    }
    // SY <--

    fun showLoadingDialog() {
        mutableState.update { it.copy(dialog = Dialog.Loading) }
    }

    fun openReadingModeSelectDialog() {
        mutableState.update { it.copy(dialog = Dialog.ReadingModeSelect) }
    }

    fun openOrientationModeSelectDialog() {
        mutableState.update { it.copy(dialog = Dialog.OrientationModeSelect) }
    }

    fun openPageDialog(page: ReaderPage/* SY --> */, extraPage: ReaderPage? = null/* SY <-- */) {
        mutableState.update { it.copy(dialog = Dialog.PageActions(page, extraPage)) }
    }

    fun openSettingsDialog() {
        mutableState.update { it.copy(dialog = Dialog.Settings) }
    }

    fun openTranslationLanguageSelectDialog() {
        mutableState.update { it.copy(dialog = Dialog.TranslationLanguageSelect) }
    }

    fun openTranslationGlossary() {
        val mangaId = manga?.id ?: return
        mutableState.update { it.copy(dialog = Dialog.SeriesGlossary(mangaId, readTranslationGlossary(mangaId))) }
    }

    fun saveTranslationGlossary(mangaId: Long, glossary: TranslationGlossary) {
        if (manga?.id != mangaId) return
        shinkuPreferences.translationGlossary(mangaId).set(kotlinx.serialization.json.Json.encodeToString(glossary.normalized()))
        resetTranslationOverlays()
        closeDialog()
    }

    private fun readTranslationGlossary(mangaId: Long): TranslationGlossary {
        val stored = shinkuPreferences.translationGlossary(mangaId).get()
        if (stored.isBlank()) return TranslationGlossary()
        return runCatching { kotlinx.serialization.json.Json.decodeFromString<TranslationGlossary>(stored).normalized() }
            .getOrDefault(TranslationGlossary())
    }

    private data class TranslationConfiguration(val engine: String, val preferredKey: String, val consentRequired: Boolean)

    private class ReaderTranslationProfile(
        val sourceLanguage: String,
        val targetLanguage: String,
        val engine: String,
        val glossary: TranslationGlossary,
        val provider: GeminiVibeSearch.ReaderTranslationProvider?,
        val useContext: Boolean,
        val consentRequired: Boolean,
    ) {
        val deviceKey = translationCacheKey(sourceLanguage, targetLanguage, "mlkit", glossary)
        val remoteKey = provider?.let { translationCacheKey(sourceLanguage, targetLanguage, it.cacheIdentity, glossary, useContext) }
        val localKey = remoteKey?.let { "${it}local" } ?: deviceKey
        val preferredKey = remoteKey ?: localKey
        val configuration = TranslationConfiguration(engine, preferredKey, consentRequired)
        val cloudOnly = engine == "cloud" || engine == "gemini_cloud"
        val fallbackKey = remoteKey?.takeUnless { cloudOnly }?.let { "${it}fallback" }
        private val legacyLocalKey = deviceKey.takeIf { !cloudOnly && remoteKey != null && consentRequired }
        val cacheKeys = listOfNotNull(remoteKey, fallbackKey, localKey.takeUnless { cloudOnly }, legacyLocalKey)

        fun route(interactive: Boolean) = readerTranslationRoute(engine, provider != null, consentRequired, interactive)

        fun pageCache(chapterId: Long, pageIndex: Int, identity: String) =
            ReaderTranslationCache(
                chapterId, pageIndex, identity, cacheKeys, targetLanguage, glossary,
                localAlternative = legacyLocalKey,
                mixedKey = fallbackKey,
                sourceLanguage = sourceLanguage,
            )
    }

    private fun ensureCurrentProfile(profile: ReaderTranslationProfile) {
        if (profile.configuration != translationProfile().configuration) throw ReaderTranslationDeclined()
    }

    private fun translationProfile(): ReaderTranslationProfile {
        val engine = shinkuPreferences.translationEngine().get()
        val provider = if (engine == "mlkit" || engine == "aicore") {
            null
        } else {
            geminiVibeSearch.readerTranslationProvider(shinkuPreferences.geminiApiKey().get().trim(), shinkuPreferences.geminiModel().get())
        }
        return ReaderTranslationProfile(
            sourceLanguage = shinkuPreferences.translationSourceLanguage().get(),
            targetLanguage = shinkuPreferences.translationTargetLanguage().get(),
            engine = engine,
            glossary = manga?.id?.let(::readTranslationGlossary) ?: TranslationGlossary(),
            provider = provider,
            useContext = shinkuPreferences.contextAwareTranslation().get(),
            consentRequired = shinkuPreferences.translationConsentRequired().get(),
        )
    }

    private fun batchEngineLabel(profile: ReaderTranslationProfile): String {
        val localLabel = localized(MR.strings.shinku_translation_engine_short_local)
        if (profile.engine == "mlkit" || profile.engine == "aicore") return localLabel
        val provider = profile.provider ?: return if (profile.cloudOnly) localized(MR.strings.shinku_not_configured) else localLabel
        val providerName = when (provider.providerId) {
            "openrouter" -> "OpenRouter"
            "deepseek" -> "DeepSeek"
            "groq" -> "Groq"
            "openai" -> "OpenAI"
            else -> if (provider.providerId == "custom" || provider.providerId.startsWith("custom:")) {
                shinkuPreferences.customAiProviderByKey(provider.providerId)?.name?.trim()?.takeIf { it.isNotEmpty() }
                    ?: localized(MR.strings.shinku_translation_provider_custom_short)
            } else {
                "Gemini"
            }
        }
        return localized(MR.strings.shinku_translation_engine_short_cloud, providerName)
    }

    fun translationEngineLabel(): String = batchEngineLabel(translationProfile())

    fun translationStatusLabel(page: ReaderPage?): String {
        val owner = page?.translationOwner ?: return ""
        val status = owner.translationStatus
        val label = when (status) {
            PageTranslationStatus.IDLE -> return ""
            PageTranslationStatus.WORKING -> localized(MR.strings.shinku_page_translation_working)
            PageTranslationStatus.NO_TEXT -> localized(MR.strings.shinku_no_text_detected_on_page)
            PageTranslationStatus.FAILED -> localized(MR.strings.shinku_translation_error_message)
            PageTranslationStatus.NEEDS_CONSENT -> localized(MR.strings.shinku_live_cloud_requires_no_consent)
            PageTranslationStatus.NOT_CONFIGURED -> localized(MR.strings.shinku_ai_translation_cloud_missing)
            PageTranslationStatus.PARTIAL -> localized(MR.strings.shinku_translation_partial)
            else -> {
                val profile = translationProfile()
                val engine = when (owner.translationCacheKey) {
                    profile.localKey, profile.deviceKey -> if (profile.provider != null && profile.consentRequired) {
                        localized(MR.strings.shinku_page_translation_local_consent)
                    } else {
                        localized(MR.strings.shinku_translation_engine_short_local)
                    }
                    profile.fallbackKey -> localized(MR.strings.shinku_translation_engine_short_fallback)
                    else -> batchEngineLabel(profile)
                }
                if (status == PageTranslationStatus.CACHED) localized(MR.strings.shinku_page_translation_cached, engine) else engine
            }
        }
        return localized(MR.strings.shinku_page_translation_status, owner.number, label)
    }

    private fun ReaderPage.showTranslationBlocks(
        profile: ReaderTranslationProfile,
        key: String,
        blocks: List<TranslatedBlock>,
        visible: Boolean,
        sourceIdentity: String? = null,
        complete: Boolean = true,
        cached: Boolean = false,
    ) {
        translationBlocks = blocks.mapNotNull { it.cleanedForDisplay(profile.glossary) }
        translationComplete = complete && !translationBlocks.isNullOrEmpty()
        translationStatus = when {
            !translationComplete -> PageTranslationStatus.PARTIAL
            cached -> PageTranslationStatus.CACHED
            key == profile.localKey || key == profile.deviceKey -> PageTranslationStatus.LOCAL
            key == profile.fallbackKey -> PageTranslationStatus.FALLBACK
            else -> PageTranslationStatus.CLOUD
        }
        translationLanguage = profile.targetLanguage
        translationCacheKey = key
        translationSourceIdentity = sourceIdentity
        translationStream = stream
        showTranslation = visible && !translationBlocks.isNullOrEmpty()
    }

    fun hasCompatibleChapterTranslations(chapterId: Long): Boolean =
        translationProfile().cacheKeys.any { key ->
            TranslationCache.hasChapter(chapterId, key) || TranslationCache.hasChapter(chapterId, key + "areas")
        }

    fun hasOlderChapterTranslations(chapterId: Long): Boolean {
        val profile = translationProfile()
        return (profile.cacheKeys + profile.targetLanguage).any {
            com.shinku.reader.data.cache.TranslationDiskCache.hasOlderChapterTranslation(chapterId, it)
        }
    }

    private suspend fun imageIdentity(stream: () -> InputStream): String? {
        val digest = MessageDigest.getInstance("SHA-256")
        val context = kotlinx.coroutines.currentCoroutineContext()
        try {
            stream().use { input ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    context.ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            }
        } catch (_: IOException) {
            return null
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun showPreviouslySavedTranslation() {
        val chapter = state.value.currentChapter ?: return
        val chapterId = chapter.chapter.id ?: return
        val profile = translationProfile()
        setTranslationVisible(true)
        viewModelScope.launchIO {
            val olderKeys = profile.cacheKeys + profile.targetLanguage
            val previous = olderKeys.mapNotNull { key -> TranslationCache.getChapter(chapterId, key)?.let { key to it } }
            withUIContext {
                if (profile.preferredKey != translationProfile().preferredKey || !state.value.translationVisible) return@withUIContext
                chapter.pages?.filter { it.translationBlocks.isNullOrEmpty() }?.forEach { page ->
                    previous.firstNotNullOfOrNull { (key, pages) -> pages[page.index]?.let { key to it } }
                        ?.takeIf { it.second.isNotEmpty() }
                        ?.let { (key, blocks) -> page.showTranslationBlocks(profile, key, blocks, true, complete = false) }
                }
                refreshOverlays()
                scheduleVisibleTranslations(state.value.activePage)
            }
        }
    }

    fun changeTranslationLanguage(lang: String) {
        shinkuPreferences.translationTargetLanguage().set(lang)
        resetTranslationOverlays()
        closeDialog()
    }

    fun changeTranslationSourceLanguage(lang: String) {
        shinkuPreferences.translationSourceLanguage().set(lang)
        resetTranslationOverlays()
    }

    fun changeTranslationTargetLanguage(lang: String) {
        shinkuPreferences.translationTargetLanguage().set(lang)
        resetTranslationOverlays()
    }

    private fun resetTranslationOverlays() {
        activeTranslationConfiguration = translationProfile().configuration
        if (manualPageTranslationJob?.isActive == true || areaTranslationJob?.isActive == true) {
            mutableState.update { if (it.dialog == Dialog.AiProcessing) it.copy(dialog = null) else it }
        }
        manualPageTranslationJob?.cancel()
        areaTranslationJob?.cancel()
        cancelPageTasks()
        pageTranslations.clearRetryDelays()
        autoNextChapterTriggeredFrom = null
        clearAreaOverlayHiddenState()
        stopPreTranslateTask(showNotice = false)
        if (batchTranslationJob?.isActive == true) cancelBatchChapterTranslation(retriggerLive = false)
        loadedTranslationPages().forEach { it.clearTranslation() }
        refreshOverlays()
        scheduleVisibleTranslations(state.value.activePage)
    }

    fun closeDialog() {
        val dialog = state.value.dialog
        if (dialog is Dialog.RemoteTranslationConsent) {
            answerRemoteTranslation(dialog, null)
            return
        }
        val hadHiddenAreaOverlay = areaHiddenOverlayPage != null
        if (dialog == Dialog.AiProcessing) {
            manualPageTranslationJob?.cancel()
            areaTranslationJob?.cancel()
        }
        mutableState.update { it.copy(dialog = null) }
        if (hadHiddenAreaOverlay) {
            restoreAreaOverlayIfNeeded()
        }
    }

    private var readerForeground = false
    private var activeTranslationConfiguration: TranslationConfiguration? = null

    fun setReaderForeground(foreground: Boolean) {
        readerForeground = foreground
        if (foreground) {
            val visible = shinkuPreferences.liveTranslation().get()
            val profile = translationProfile()
            val outdated = activeTranslationConfiguration?.let { it != profile.configuration } == true || loadedChapters().any { chapter ->
                chapter.pages.orEmpty().any { it.translationCacheKey != null && it.translationCacheKey !in profile.cacheKeys }
            }
            activeTranslationConfiguration = profile.configuration
            if (visible != state.value.translationVisible) setTranslationVisible(visible)
            if (outdated) {
                resetTranslationOverlays()
            } else if (visible) {
                scheduleVisibleTranslations(state.value.activePage)
            }
        } else {
            (state.value.dialog as? Dialog.RemoteTranslationConsent)?.decision?.complete(null)
        }
    }

    fun answerRemoteTranslation(request: Dialog.RemoteTranslationConsent, selected: Set<RemoteAiContext>?) {
        if (state.value.dialog === request) {
            request.decision.complete(selected?.takeIf { readerForeground && request.prompt.canSend(it) })
        }
    }

    private suspend fun authorizeRemoteTranslation(destination: String, prompt: RemoteAiPrompt): Set<RemoteAiContext>? {
        if (!shinkuPreferences.translationConsentRequired().get()) {
            return prompt.categories
        }
        return authorizeRemoteContext(destination, prompt, MR.strings.reader_remote_translation_title)
    }

    private suspend fun authorizeRemoteContext(
        destination: String,
        prompt: RemoteAiPrompt,
        title: dev.icerock.moko.resources.StringResource,
        chapterName: String? = null,
    ): Set<RemoteAiContext>? {
        val request = Dialog.RemoteTranslationConsent(destination, prompt, title, chapterName)
        var previous: Dialog? = null
        var presented = false
        var approved: Set<RemoteAiContext>? = null
        try {
            withUIContext {
                val dialog = state.value.dialog
                val ownsDialog = if (chapterName == null) {
                    dialog == Dialog.AiProcessing
                } else {
                    state.value.batchTranslationProgress?.chapterName == chapterName &&
                        (dialog == null || (dialog is Dialog.BatchTranslation && !dialog.background))
                }
                if (readerForeground && ownsDialog) {
                    previous = dialog
                    presented = true
                    mutableState.update { it.copy(dialog = request) }
                }
            }
            if (!presented) return null
            approved = kotlinx.coroutines.coroutineScope {
                val observeDismissal = launch {
                    state.first { it.dialog !== request }
                    request.decision.complete(null)
                }
                try {
                    request.decision.await()
                } finally {
                    observeDismissal.cancel()
                }
            }
            return approved
        } finally {
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable + Dispatchers.Main.immediate) {
                mutableState.update {
                    if (it.dialog === request) it.copy(dialog = previous.takeIf { approved != null }) else it
                }
            }
        }
    }

    fun setBrightnessOverlayValue(value: Int) {
        mutableState.update { it.copy(brightnessOverlayValue = value) }
    }

    /**
     * Saves the image of the selected page on the pictures directory and notifies the UI of the result.
     * There's also a notification to allow sharing the image somewhere else or deleting it.
     */
    fun saveImage(useExtraPage: Boolean) {
        // SY -->
        val page = if (useExtraPage) {
            (state.value.dialog as? Dialog.PageActions)?.extraPage
        } else {
            (state.value.dialog as? Dialog.PageActions)?.page
        }
        // SY <--
        if (page?.status != Page.State.Ready) return
        val manga = manga ?: return

        val context = Injekt.get<Application>()
        val notifier = SaveImageNotifier(context)
        notifier.onClear()

        val filename = generateFilename(manga, page)

        // Pictures directory.
        val relativePath = if (readerPreferences.folderPerManga().get()) {
            DiskUtil.buildValidFilename(manga.title)
        } else {
            ""
        }

        // Copy file in background.
        viewModelScope.launchNonCancellable {
            try {
                val uri = imageSaver.save(
                    image = Image.Page(
                        inputStream = page.stream!!,
                        name = filename,
                        location = Location.Pictures.create(relativePath),
                    ),
                )
                withUIContext {
                    notifier.onComplete(uri)
                    eventChannel.send(Event.SavedImage(SaveImageResult.Success(uri)))
                }
            } catch (e: Throwable) {
                notifier.onError(e.message)
                eventChannel.send(Event.SavedImage(SaveImageResult.Error(e)))
            }
        }
    }

    // SY -->
    fun saveImages() {
        val (firstPage, secondPage) = (state.value.dialog as? Dialog.PageActions ?: return)
        val viewer = state.value.viewer as? PagerViewer ?: return
        val isLTR = (viewer !is R2LPagerViewer) xor (viewer.config.invertDoublePages)
        val bg = viewer.config.pageCanvasColor

        if (firstPage.status != Page.State.Ready) return
        if (secondPage?.status != Page.State.Ready) return

        val manga = manga ?: return

        val context = Injekt.get<Application>()
        val notifier = SaveImageNotifier(context)
        notifier.onClear()

        // Copy file in background.
        viewModelScope.launchNonCancellable {
            try {
                val uri = saveImages(
                    page1 = firstPage,
                    page2 = secondPage,
                    isLTR = isLTR,
                    bg = bg,
                    location = Location.Pictures.create(DiskUtil.buildValidFilename(manga.title)),
                    manga = manga,
                )
                eventChannel.send(Event.SavedImage(SaveImageResult.Success(uri)))
            } catch (e: Throwable) {
                notifier.onError(e.message)
                eventChannel.send(Event.SavedImage(SaveImageResult.Error(e)))
            }
        }
    }

    private fun saveImages(
        page1: ReaderPage,
        page2: ReaderPage,
        isLTR: Boolean,
        @ColorInt bg: Int,
        location: Location,
        manga: Manga,
    ): Uri {
        val stream1 = page1.stream!!
        ImageUtil.findImageType(stream1) ?: throw Exception(localized(MR.strings.shinku_not_an_image))
        val stream2 = page2.stream!!
        ImageUtil.findImageType(stream2) ?: throw Exception(localized(MR.strings.shinku_not_an_image))
        val imageBitmap = ImageDecoder.newInstance(stream1())?.decode()!!
        val imageBitmap2 = ImageDecoder.newInstance(stream2())?.decode()!!

        val chapter = page1.chapter.chapter

        // Build destination file.
        val filenameSuffix = " - ${page1.number}-${page2.number}.jpg"
        val filename = DiskUtil.buildValidFilename(
            "${manga.title} - ${chapter.name}".takeBytes(MAX_FILE_NAME_BYTES - filenameSuffix.byteSize()),
        ) + filenameSuffix

        return imageSaver.save(
            image = Image.Page(
                inputStream = { ImageUtil.mergeBitmaps(imageBitmap, imageBitmap2, isLTR, 0, bg).inputStream() },
                name = filename,
                location = location,
            ),
        )
    }
    // SY <--

    /**
     * Shares the image of the selected page and notifies the UI with the path of the file to share.
     * The image must be first copied to the internal partition because there are many possible
     * formats it can come from, like a zipped chapter, in which case it's not possible to directly
     * get a path to the file and it has to be decompressed somewhere first. Only the last shared
     * image will be kept so it won't be taking lots of internal disk space.
     */
    fun shareImage(copyToClipboard: Boolean, useExtraPage: Boolean) {
        // SY -->
        val page = if (useExtraPage) {
            (state.value.dialog as? Dialog.PageActions)?.extraPage
        } else {
            (state.value.dialog as? Dialog.PageActions)?.page
        }
        // SY <--
        if (page?.status != Page.State.Ready) return
        val manga = manga ?: return

        val context = Injekt.get<Application>()
        val destDir = context.cacheImageDir

        val filename = generateFilename(manga, page)

        try {
            viewModelScope.launchNonCancellable {
                destDir.deleteRecursively()
                val uri = imageSaver.save(
                    image = Image.Page(
                        inputStream = page.stream!!,
                        name = filename,
                        location = Location.Cache,
                    ),
                )
                eventChannel.send(if (copyToClipboard) Event.CopyImage(uri) else Event.ShareImage(uri, page))
            }
        } catch (e: Throwable) {
            logcat(LogPriority.ERROR, e)
        }
    }

    // SY -->
    fun shareImages(copyToClipboard: Boolean) {
        val (firstPage, secondPage) = (state.value.dialog as? Dialog.PageActions ?: return)
        val viewer = state.value.viewer as? PagerViewer ?: return
        val isLTR = (viewer !is R2LPagerViewer) xor (viewer.config.invertDoublePages)
        val bg = viewer.config.pageCanvasColor

        if (firstPage.status != Page.State.Ready) return
        if (secondPage?.status != Page.State.Ready) return
        val manga = manga ?: return

        val context = Injekt.get<Application>()
        val destDir = context.cacheImageDir

        try {
            viewModelScope.launchNonCancellable {
                destDir.deleteRecursively()
                val uri = saveImages(
                    page1 = firstPage,
                    page2 = secondPage,
                    isLTR = isLTR,
                    bg = bg,
                    location = Location.Cache,
                    manga = manga,
                )
                eventChannel.send(if (copyToClipboard) Event.CopyImage(uri) else Event.ShareImage(uri, firstPage, secondPage))
            }
        } catch (e: Throwable) {
            logcat(LogPriority.ERROR, e)
        }
    }
    // SY <--

    // SY -->
    private fun refreshOverlays() {
        mutableState.update { it.copy(translationRevision = it.translationRevision + 1) }
    }

    private fun loadedChapters(): List<ReaderChapter> = state.value.viewerChapters?.let {
        listOfNotNull(it.currChapter, it.prevChapter, it.nextChapter)
    }.orEmpty()

    private fun loadedTranslationPages(): Set<ReaderPage> = buildSet {
        loadedChapters().forEach { chapter -> chapter.pages?.forEach { add(it.translationOwner) } }
        state.value.activePage?.let { add(it.translationOwner) }
        addAll(visiblePages())
    }

    private fun ReaderPage.clearTranslation() {
        translationBlocks = null
        translationComplete = false
        translationLanguage = null
        translationCacheKey = null
        translationSourceIdentity = null
        translationStream = null
        translationStatus = PageTranslationStatus.IDLE
        showTranslation = false
        suppressTranslationOverlay = false
    }

    private fun setTranslationVisible(visible: Boolean) {
        shinkuPreferences.liveTranslation().set(visible)
        val profile = if (visible) translationProfile() else null
        loadedTranslationPages().forEach { page ->
            val wasVisible = page.showTranslation
            page.showTranslation = profile != null && !page.translationBlocks.isNullOrEmpty() &&
                page.translationStream === page.stream && page.translationLanguage == profile.targetLanguage &&
                (page.translationCacheKey in profile.cacheKeys || (page.translationSourceIdentity == null && page.translationCacheKey == profile.targetLanguage))
            if (!wasVisible && page.showTranslation && page.translationComplete &&
                page.translationStatus != PageTranslationStatus.WORKING
            ) {
                page.translationStatus = PageTranslationStatus.CACHED
            }
        }
        mutableState.update { it.copy(translationVisible = visible, translationRevision = it.translationRevision + 1) }
    }

    fun toggleTranslation() {
        val visible = !state.value.translationVisible
        setTranslationVisible(visible)
        if (visible) scheduleVisibleTranslations(state.value.activePage, retryIncomplete = true)
    }

    fun onTranslation(forceRefresh: Boolean = false, rescan: Boolean = false) {
        val page = ((state.value.dialog as? Dialog.PageActions)?.page ?: state.value.activePage)?.translationOwner
        if (page == null) {
            eventChannel.trySend(Event.ShowSnackbar(MR.strings.shinku_no_active_page_selected))
            return
        }
        val profile = translationProfile()
        if (profile.route(interactive = true) == ReaderTranslationRoute.CACHE_ONLY) {
            mutableState.update { it.copy(dialog = Dialog.AiInsight(localized(MR.strings.shinku_translation_error), localized(MR.strings.shinku_ai_translation_cloud_missing))) }
            return
        }
        areaTranslationJob?.cancel()
        clearAreaOverlayHiddenState()
        manualPageTranslationJob?.cancel()
        setTranslationVisible(true)
        mutableState.update { it.copy(dialog = Dialog.AiProcessing) }
        val otherPages = visiblePages().filterNot { it.samePage(page) }
        otherPages.forEach { schedulePageTranslation(it) }
        manualPageTranslationJob = viewModelScope.launchIO {
            fun finish(dialog: Dialog?) {
                if (isActive) mutableState.update { if (it.dialog == Dialog.AiProcessing) it.copy(dialog = dialog) else it }
            }
            try {
                val result = translatePage(page, profile, interactive = true, refresh = forceRefresh, rescan = rescan)
                when {
                    result == null -> finish(Dialog.AiInsight(localized(MR.strings.shinku_translation_error), localized(MR.strings.shinku_page_image_not_available_translation)))
                    result.count == 0 && otherPages.isEmpty() -> {
                        finish(Dialog.AiInsight(localized(MR.strings.translation_result), localized(MR.strings.shinku_no_text_detected_on_page)))
                    }
                    else -> {
                        finish(null)
                        if (!result.complete) eventChannel.send(Event.ShowSnackbar(MR.strings.shinku_translation_partial))
                    }
                }
            } catch (declined: ReaderTranslationDeclined) {
                finish(null)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: ReaderTranslationFailure) {
                finish(Dialog.AiInsight(localized(MR.strings.shinku_translation_failed_original_text), failure.originalText))
            } catch (failure: Exception) {
                logcat(LogPriority.ERROR, failure)
                finish(Dialog.AiInsight(localized(MR.strings.shinku_translation_error), localized(MR.strings.shinku_translation_error_message)))
            }
        }
    }

    private data class PageResult(val count: Int, val cached: Boolean, val fallback: Boolean, val complete: Boolean)

    private data class PageBlocks(
        val key: String,
        val blocks: List<TranslatedBlock>,
        val complete: Boolean,
        val reused: Boolean = false,
    )

    private val pageTranslations = ReaderPageTranslation()

    private suspend fun translatePage(
        page: ReaderPage,
        profile: ReaderTranslationProfile,
        interactive: Boolean,
        refresh: Boolean = false,
        rescan: Boolean = false,
        cacheOnly: Boolean = false,
        visibleOnly: Boolean = false,
        retryIncomplete: Boolean = false,
        background: Boolean = false,
        authorize: AuthorizeAiContext = ::authorizeRemoteTranslation,
    ): PageResult? {
        val chapter = page.chapter
        val chapterId = chapter.chapter.id?.takeIf { it > 0L } ?: return null
        val route = profile.route(interactive)
        val readOnly = cacheOnly || route == ReaderTranslationRoute.CACHE_ONLY
        val pageId = TranslationPageId(chapterId, page.index)
        return pageTranslations.onPage(pageId) {
            ensureCurrentProfile(profile)
            val stream = getPageStream(page, chapter.pageLoader, loadAhead = background) ?: return@onPage null
            val identity = imageIdentity(stream) ?: return@onPage null
            withUIContext {
                if (page.stream === stream && page.translationSourceIdentity != null && page.translationSourceIdentity != identity) {
                    page.clearTranslation()
                    refreshOverlays()
                }
            }
            suspend fun bind(saved: SavedReaderTranslation, cached: Boolean) {
                withUIContext {
                    ensureCurrentProfile(profile)
                    val visible = visiblePages()
                    val active = state.value.activePage?.translationOwner
                    val matches = buildSet {
                        add(page)
                        active?.let { add(it) }
                        addAll(visible)
                        loadedChapters().filter { it.chapter.id == chapterId }.forEach { loaded ->
                            loaded.pages?.firstOrNull { it.index == page.index }?.let { add(it.translationOwner) }
                        }
                    }.filter { it.samePage(page) }
                    var changed = false
                    for (target in matches) {
                        if (target.stream !== stream) {
                            if (target.status == Page.State.Ready && target.stream != null &&
                                (!cached || (target !== page && target.translationStream !== target.stream))
                            ) {
                                schedulePageTranslation(target, allowLive = false, verify = true)
                            }
                            continue
                        }
                        val show = state.value.translationVisible
                        if (cached && target.translationCacheKey == saved.key && target.translationSourceIdentity == identity &&
                            target.translationBlocks == saved.display && target.translationComplete == saved.complete &&
                            target.showTranslation == show && target.translationStream === stream
                        ) {
                            if (saved.complete) updatePageStatus(target, PageTranslationStatus.CACHED)
                            continue
                        }
                        val preloaded = background && target !== active && target !in visible
                        target.showTranslationBlocks(
                            profile, saved.key, saved.display, show, identity, saved.complete, cached || preloaded,
                        )
                        if (!preloaded) changed = true
                    }
                    if (changed) refreshOverlays()
                }
            }
            val cache = profile.pageCache(chapterId, page.index, identity)
            val cached = cache.read()
            if (!refresh && cached != null) {
                bind(cached, cached = true)
                if (cached.complete && !rescan) {
                    return@onPage PageResult(cached.display.size, true, cached.key == profile.fallbackKey, true)
                }
            }
            if (readOnly) return@onPage null
            val attempt = TranslationPageAttempt(pageId, identity, profile.preferredKey)
            if (!interactive && !retryIncomplete && pageTranslations.isRetryPending(attempt)) {
                return@onPage cached?.let { PageResult(it.display.size, false, false, false) }
            }
            if (visibleOnly && !retryIncomplete && cached == null && page.translationStatus == PageTranslationStatus.NO_TEXT &&
                page.translationSourceIdentity == identity && page.translationCacheKey == profile.preferredKey
            ) {
                return@onPage PageResult(0, false, false, false)
            }
            val previousStatus = withUIContext {
                if (page.stream !== stream || (visibleOnly && (!state.value.translationVisible || page.suppressTranslationOverlay))) {
                    return@withUIContext null
                }
                page.translationStatus.also { updatePageStatus(page, PageTranslationStatus.WORKING) }
            } ?: return@onPage null
            val localOnly = route == ReaderTranslationRoute.LOCAL
            var finalStatus = previousStatus
            try {
                val result = decodeBitmapUse(stream) { bitmap ->
                    translateBitmap(bitmap, profile, localOnly, identity, cached.takeUnless { refresh }, refresh || rescan, authorize) {
                        if (!localOnly && canBuildStoryContext(profile)) buildTranslationContext(page, chapter, chapterId, profile) else ""
                    }
                } ?: return@onPage null
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                if (result.blocks.isEmpty()) {
                    finalStatus = if (cached == null) PageTranslationStatus.NO_TEXT else PageTranslationStatus.PARTIAL
                    if (cached != null) pageTranslations.recordAttempt(attempt, complete = false)
                    return@onPage PageResult(cached?.display?.size ?: 0, false, false, false)
                }
                ensureCurrentProfile(profile)
                val updated = cache.writePage(result.key, result.blocks, result.complete, cached, refresh)
                pageTranslations.recordAttempt(attempt, updated.complete)
                val reused = updated.complete && result.reused
                bind(updated, cached = reused)
                PageResult(updated.display.size, reused, result.key == profile.fallbackKey, updated.complete)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                pageTranslations.recordAttempt(attempt, complete = false)
                finalStatus = PageTranslationStatus.FAILED
                throw failure
            } finally {
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable + Dispatchers.Main.immediate) {
                    if (page.translationStatus == PageTranslationStatus.WORKING) {
                        if (finalStatus == PageTranslationStatus.NO_TEXT && page.stream === stream) {
                            page.translationStream = stream
                            page.translationSourceIdentity = identity
                            page.translationCacheKey = profile.preferredKey
                        }
                        updatePageStatus(page, finalStatus)
                    }
                }
            }
        }
    }

    private fun updatePageStatus(page: ReaderPage, status: PageTranslationStatus) {
        if (page.translationStatus == status) return
        page.translationStatus = status
        if (state.value.activePage?.translationOwner === page) {
            mutableState.update { it.copy(translationStatusRevision = it.translationStatusRevision + 1) }
        }
    }

    private suspend fun translateBitmap(
        bitmap: Bitmap,
        profile: ReaderTranslationProfile,
        localOnly: Boolean,
        sourceIdentity: String,
        saved: SavedReaderTranslation?,
        forceRefresh: Boolean,
        authorize: AuthorizeAiContext,
        storyContext: suspend () -> String,
    ): PageBlocks {
        val recognition = textRecognitionInteractor.recognizePage(
            bitmap, profile.sourceLanguage, sourceIdentity, forceRefresh = forceRefresh,
        )
        val ocrResults = recognition.blocks
            .mapNotNull { result ->
                val cleaned = OcrWatermarkFilter.cleanText(result.text)
                if (cleaned.isEmpty() || result.boundingBox?.isEmpty != false) null else result.copy(text = cleaned)
            }
        if (ocrResults.isEmpty()) {
            if (!recognition.complete) throw ReaderTranslationFailure("")
            return PageBlocks(profile.preferredKey, emptyList(), true)
        }

        val translationMap = mutableMapOf<Int, String>()
        val inputs = ocrResults.mapIndexedNotNull { index, result ->
            val existing = saved?.find(result.text, result.boundingBox, bitmap.width, bitmap.height)
            if (existing == null) {
                GeminiVibeSearch.TranslationBlockInput(id = index, text = result.text)
            } else {
                translationMap[index] = existing.translatedText
                null
            }
        }
        val (key, translated) = if (inputs.isEmpty()) {
            (saved?.key ?: if (localOnly) profile.localKey else profile.preferredKey) to emptyList()
        } else {
            translateReaderBlocks(inputs, profile, localOnly, storyContext(), authorize)
        }
        translated.forEach { translationMap[it.id] = it.text }
        if (translationMap.isEmpty()) throw ReaderTranslationFailure(inputs.joinToString("\n") { it.text })
        val rawBlocks = ocrResults.mapIndexedNotNull { index, result ->
            val translation = translationMap[index] ?: return@mapIndexedNotNull null
            val rect = result.boundingBox?.takeUnless { it.isEmpty } ?: return@mapIndexedNotNull null
            val bgColor = detectBackgroundColor(bitmap, rect)
            val textColor = if (isDarkColor(bgColor)) android.graphics.Color.WHITE else android.graphics.Color.BLACK
            val otherRects = ocrResults.mapIndexedNotNull { otherIndex, other -> other.boundingBox.takeUnless { otherIndex == index } }
            val bubbleBounds = if (result.constrainMask) rect else detectBubbleBounds(bitmap, rect, bgColor, otherRects)

            TranslatedBlock(
                originalText = result.text,
                translatedText = translation,
                boundingBox = rect,
                bubbleRect = bubbleBounds,
                sourceWidth = bitmap.width,
                sourceHeight = bitmap.height,
                bgColor = bgColor,
                textColor = textColor,
            )
        }
        val unique = rawBlocks.mapNotNull { it.cleanedForDisplay(profile.glossary) }
        val reusedKey = saved?.key?.takeIf { inputs.size < ocrResults.size }
        val storedKey = when {
            key == profile.deviceKey -> profile.localKey
            reusedKey == null || reusedKey == key -> key
            reusedKey == profile.deviceKey && key == profile.localKey -> key
            else -> profile.fallbackKey ?: key
        }
        return PageBlocks(storedKey, unique, recognition.complete && unique.size == ocrResults.size, reused = inputs.isEmpty())
    }

    private class ReaderTranslationFailure(val originalText: String) : Exception("Reader translation failed")

    private suspend fun translateReaderBlocks(
        inputs: List<GeminiVibeSearch.TranslationBlockInput>,
        profile: ReaderTranslationProfile,
        localOnly: Boolean = false,
        storyContext: String = "",
        authorize: AuthorizeAiContext = ::authorizeRemoteTranslation,
    ): Pair<String, List<GeminiVibeSearch.TranslationBlockOutput>> = try {
        suspend fun local(pending: List<GeminiVibeSearch.TranslationBlockInput>): List<GeminiVibeSearch.TranslationBlockOutput> {
            if (pending.isEmpty()) return emptyList()
            return profile.glossary.translateLocally(pending) { segments ->
                mlKitTranslationInteractor.translateBlocks(
                    segments, profile.targetLanguage, profile.sourceLanguage,
                    languageDetectionText = inputs.joinToString(" ") { it.text },
                )
            }.mapNotNull { output ->
                val source = pending.firstOrNull { it.id == output.id } ?: return@mapNotNull null
                val dialogue = profile.glossary.cleanTranslation(source.text, output.text)
                output.copy(text = dialogue).takeIf {
                    isUsableTranslation(source.text, dialogue, profile.targetLanguage, profile.glossary, profile.sourceLanguage)
                }
            }
        }
        ensureCurrentProfile(profile)
        com.shinku.reader.domain.source.interactor.translateReaderContext(
            engine = if (localOnly) "mlkit" else profile.engine,
            cloudConfigured = { profile.provider != null },
            translateLocally = {
                val key = if (localOnly) profile.localKey else profile.fallbackKey ?: profile.localKey
                key to local(inputs)
            },
            translateRemotely = {
                val remote = geminiVibeSearch.translateBlocks(
                    inputs, profile.targetLanguage, profile.sourceLanguage,
                    glossary = profile.glossary,
                    provider = checkNotNull(profile.provider),
                    authorize = authorize,
                    storyContext = storyContext,
                    ensureCurrent = { ensureCurrentProfile(profile) },
                )
                val missing = inputs.filter { input -> remote.none { it.id == input.id } }
                if (missing.isEmpty() || profile.cloudOnly) {
                    checkNotNull(profile.remoteKey) to remote
                } else {
                    val supplemental = try {
                        local(missing)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        emptyList()
                    }
                    checkNotNull(profile.fallbackKey) to (remote + supplemental)
                }
            },
        )
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        throw ReaderTranslationFailure(inputs.joinToString("\n") { it.text })
    }

    private data class ContextPageData(
        val sourcePage: ReaderTranslationContextFormatter.SourcePage,
        val hints: List<Pair<String, String>>,
    )

    private fun canBuildStoryContext(profile: ReaderTranslationProfile): Boolean = profile.useContext && profile.provider != null

    fun canRetranslateWithContext(): Boolean = canBuildStoryContext(translationProfile())

    private fun terminologyHintsFromBlocks(blocks: List<TranslatedBlock>): List<Pair<String, String>> =
        blocks.mapNotNull { block ->
            val original = block.originalText.trim()
            val translated = block.translatedText.trim()
            if (
                original.isNotEmpty() &&
                translated.isNotEmpty() &&
                !original.equals(translated, ignoreCase = true)
            ) {
                original to translated
            } else {
                null
            }
        }

    private suspend fun contextPageData(
        page: ReaderPage,
        chapter: ReaderChapter,
        chapterId: Long,
        profile: ReaderTranslationProfile,
    ): ContextPageData? = try {
        withTimeoutOrNull(5_000L) {
            val stream = getPageStream(page, chapter.pageLoader, timeoutMs = 3_000L, loadAhead = true) ?: return@withTimeoutOrNull null
            val identity = imageIdentity(stream) ?: return@withTimeoutOrNull null
            val cached = profile.pageCache(chapterId, page.index, identity).read()
            val lines = if (cached?.complete == true) {
                cached.blocks.sortedBy { it.boundingBox?.top }.map { it.originalText }
            } else {
                decodeBitmapUse(stream) { bitmap ->
                    textRecognitionInteractor.recognizeText(bitmap, profile.sourceLanguage, identity)
                        .sortedBy { it.boundingBox?.top }.map { OcrWatermarkFilter.cleanText(it.text) }
                }.orEmpty()
            }
            val text = lines.filter { it.isNotBlank() }.joinToString(" ")
            if (text.isBlank()) return@withTimeoutOrNull null
            ContextPageData(
                ReaderTranslationContextFormatter.SourcePage(page.number, text),
                terminologyHintsFromBlocks(cached?.display.orEmpty()),
            )
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    private suspend fun buildTranslationContext(
        page: ReaderPage,
        chapter: ReaderChapter,
        chapterId: Long,
        profile: ReaderTranslationProfile,
    ): String {
        val pages = chapter.pages.orEmpty()
        suspend fun adjacent(index: Int): ContextPageData? = pages.firstOrNull { it.index == index }?.let {
            contextPageData(it.translationOwner, chapter, chapterId, profile)
        }
        val previous = adjacent(page.index - 1)
        val next = adjacent(page.index + 1)
        return ReaderTranslationContextFormatter.build(
            previousPage = previous?.sourcePage,
            nextPage = next?.sourcePage,
            terminologyHints = previous?.hints.orEmpty(),
        )
    }

    private var manualPageTranslationJob: Job? = null
    private var areaTranslationJob: Job? = null
    private var batchTranslationJob: Job? = null
    private var preTranslateJob: Job? = null
    private val pageTasks = ConcurrentHashMap<Pair<ReaderPage, Boolean>, Job>()
    private var lastAutoTranslationNoticeAt = 0L
    private var autoNextChapterTriggeredFrom: Long? = null
    private var autoPreTranslateJob: Job? = null
    private var autoPreTranslateAttemptChapterId: Long? = null
    private var autoPreTranslateLastAttemptAt = 0L
    private var areaHiddenOverlayPage: ReaderPage? = null

    private fun notifyAutoTranslationNotice(resource: StringResource) {
        val now = System.currentTimeMillis()
        if (now - lastAutoTranslationNoticeAt < 30_000L) return
        lastAutoTranslationNoticeAt = now
        eventChannel.trySend(Event.ShowSnackbar(resource))
    }

    private fun hasActiveForegroundTranslation(): Boolean =
        manualPageTranslationJob?.isActive == true ||
            areaTranslationJob?.isActive == true ||
            pageTasks.any { it.key.second && it.value.isActive } ||
            batchTranslationJob?.isActive == true

    private fun cancelPageTasks(chapterId: Long? = null) {
        pageTasks.forEach { (key, job) ->
            if (chapterId == null || key.first.chapter.chapter.id == chapterId) job.cancel()
        }
    }

    private fun hideAreaOverlayFor(page: ReaderPage) {
        clearAreaOverlayHiddenState()
        val owner = page.translationOwner
        areaHiddenOverlayPage = owner
        owner.suppressTranslationOverlay = true
        refreshOverlays()
    }

    private fun restoreAreaOverlayIfNeeded() {
        if (areaHiddenOverlayPage == null) return
        clearAreaOverlayHiddenState()
        refreshOverlays()
        scheduleVisibleTranslations(state.value.activePage)
    }

    private fun clearAreaOverlayHiddenState() {
        areaHiddenOverlayPage?.suppressTranslationOverlay = false
        areaHiddenOverlayPage = null
    }

    private suspend fun retriggerCurrentPageLiveTranslation() {
        withUIContext {
            scheduleVisibleTranslations(state.value.activePage)
        }
    }

    private val automaticAuthorization: AuthorizeAiContext = { _, prompt ->
        prompt.categories.takeUnless { shinkuPreferences.translationConsentRequired().get() }
    }

    private fun visiblePages(): List<ReaderPage> = state.value.viewer?.visibleTranslationPages().orEmpty()
        .map { it.translationOwner }
        .distinctBy { it.chapter.chapter.id to it.index }

    fun onTranslationPageVisible(page: ReaderPage) {
        schedulePageTranslation(page)
    }

    private fun scheduleVisibleTranslations(page: ReaderPage?, retryIncomplete: Boolean = false) {
        if (!state.value.translationVisible) return
        (listOfNotNull(page?.translationOwner) + visiblePages()).distinct().forEach {
            schedulePageTranslation(it, retryIncomplete = retryIncomplete)
        }
    }

    private fun schedulePageTranslation(
        page: ReaderPage,
        allowLive: Boolean = true,
        verify: Boolean = false,
        retryIncomplete: Boolean = false,
    ) {
        if (!state.value.translationVisible) return
        val owner = page.translationOwner
        if (owner.suppressTranslationOverlay) return
        val chapterId = owner.chapter.chapter.id?.takeIf { it > 0L } ?: return
        val source = owner.stream
        if (source != null && source === owner.translationStream && !verify) {
            if (owner.translationComplete && !owner.translationBlocks.isNullOrEmpty() && owner.translationCacheKey in translationProfile().cacheKeys) {
                if (!owner.showTranslation) {
                    owner.showTranslation = true
                    refreshOverlays()
                }
                return
            }
            if (!retryIncomplete && owner.translationStatus == PageTranslationStatus.NO_TEXT && owner.translationCacheKey == translationProfile().preferredKey) return
        } else if (owner.translationStream != null && source !== owner.translationStream) {
            owner.clearTranslation()
            refreshOverlays()
        }
        val live = allowLive && shinkuPreferences.liveTranslation().get()
        val request = owner to live
        if (pageTasks[request]?.isActive == true) return
        if (live) {
            val visible = visiblePages().toSet()
            pageTasks.forEach { (other, job) ->
                val running = other.first
                if (other.second && running !in visible && running.translationStatus != PageTranslationStatus.WORKING &&
                    (running.chapter.chapter.id != chapterId || kotlin.math.abs(running.index - owner.index) > 2)
                ) {
                    job.cancel()
                }
            }
        }
        val job = viewModelScope.launch(Dispatchers.IO, start = kotlinx.coroutines.CoroutineStart.LAZY) {
            try {
                val profile = translationProfile()
                val sameBatch = state.value.batchTranslationProgress?.chapterId == chapterId
                val waitForApproval = sameBatch && profile.provider != null && profile.consentRequired
                val readOnly = !live || waitForApproval
                val result = translatePage(
                    owner, profile, interactive = false, cacheOnly = readOnly, visibleOnly = true, retryIncomplete = retryIncomplete,
                ) { destination, prompt ->
                    if (state.value.translationVisible && !owner.suppressTranslationOverlay) automaticAuthorization(destination, prompt) else null
                }
                if (readOnly || !state.value.translationVisible || owner.suppressTranslationOverlay) return@launch
                if (result == null) {
                    withUIContext {
                        if (owner.translationComplete || owner.translationStatus == PageTranslationStatus.WORKING) return@withUIContext
                        val status = when {
                            profile.route(interactive = false) != ReaderTranslationRoute.CACHE_ONLY -> PageTranslationStatus.FAILED
                            profile.provider == null -> PageTranslationStatus.NOT_CONFIGURED
                            else -> PageTranslationStatus.NEEDS_CONSENT
                        }
                        updatePageStatus(owner, status)
                        if (status == PageTranslationStatus.NOT_CONFIGURED) {
                            notifyAutoTranslationNotice(MR.strings.shinku_ai_translation_cloud_missing)
                        } else if (status == PageTranslationStatus.NEEDS_CONSENT) {
                            notifyAutoTranslationNotice(MR.strings.shinku_live_cloud_requires_no_consent)
                        }
                    }
                } else if (result.count > 0 && !result.complete) {
                    notifyAutoTranslationNotice(MR.strings.shinku_translation_partial)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (live && state.value.translationVisible) notifyAutoTranslationNotice(MR.strings.shinku_auto_live_translation_failed)
            }
        }
        val previous = pageTasks.putIfAbsent(request, job)
        if (previous == null || ((previous.isCompleted || previous.isCancelled) && pageTasks.replace(request, previous, job))) {
            job.invokeOnCompletion { cause ->
                pageTasks.remove(request, job)
                if (cause == null && source !== owner.stream && owner.stream != null) {
                    viewModelScope.launch {
                        if (owner.translationStream !== owner.stream) schedulePageTranslation(owner, allowLive, verify = true)
                    }
                }
            }
            job.start()
        } else {
            job.cancel()
        }
    }

    private fun maybePreTranslateNextChapter(
        chapter: ReaderChapter,
        page: ReaderPage,
        readingProgress: Float? = null,
    ) {
        if (!shinkuPreferences.preTranslateNextChapter().get()) return
        val chapterId = chapter.chapter.id ?: return
        if (chapterId <= 0L || autoNextChapterTriggeredFrom == chapterId) return
        val pages = chapter.pages ?: return
        if (pages.isEmpty()) return

        val threshold = shinkuPreferences.preTranslateNextChapterThreshold().get().coerceIn(1, 100)
        val continuousScroll = state.value.viewer is com.shinku.reader.ui.reader.viewer.webtoon.WebtoonViewer
        if (
            !PreTranslateNextChapterTrigger.shouldTrigger(
                pageIndex = page.index,
                totalPages = pages.size,
                readingProgress = readingProgress,
                thresholdPercent = threshold,
                continuousScroll = continuousScroll,
            )
        ) {
            return
        }
        if (autoPreTranslateJob?.isActive == true || preTranslateJob?.isActive == true) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (
            autoPreTranslateAttemptChapterId == chapterId &&
            now - autoPreTranslateLastAttemptAt < AUTO_PRETRANSLATE_RETRY_DELAY_MS
        ) {
            return
        }

        val nextChapter = state.value.viewerChapters?.nextChapter?.takeIf { target ->
            val targetId = target.chapter.id
            targetId != null && targetId > 0L && targetId != chapterId
        } ?: return
        val profile = translationProfile()
        if (profile.route(interactive = false) == ReaderTranslationRoute.CACHE_ONLY) {
            notifyAutoTranslationNotice(
                if (profile.provider == null) MR.strings.shinku_ai_translation_cloud_missing else MR.strings.shinku_pretranslate_cloud_requires_no_consent,
            )
            return
        }

        fun pendingChapter(): ReaderChapter? {
            if (!shinkuPreferences.preTranslateNextChapter().get()) return null
            val active = state.value.currentChapter ?: return null
            return when (active.chapter.id) {
                chapterId -> nextChapter
                nextChapter.chapter.id -> active
                else -> null
            }
        }

        autoPreTranslateAttemptChapterId = chapterId
        autoPreTranslateLastAttemptAt = now
        autoPreTranslateJob = viewModelScope.launchIO {
            var attempts = 0
            while (attempts < AUTO_PRETRANSLATE_MAX_ATTEMPTS) {
                val target = pendingChapter() ?: return@launchIO
                if (target.pages.isNullOrEmpty()) {
                    if (!canLoadChapterPagesInBackground(target)) return@launchIO
                    preload(target)
                    var waited = 0
                    while (target.pages.isNullOrEmpty() && target.state !is ReaderChapter.State.Error && waited < 20) {
                        if (pendingChapter() !== target) break
                        kotlinx.coroutines.delay(250)
                        waited++
                    }
                }
                val ready = pendingChapter() ?: return@launchIO
                if (!ready.pages.isNullOrEmpty()) {
                    if (!canLoadChapterPagesInBackground(ready)) return@launchIO
                    withUIContext {
                        if (pendingChapter() === ready) startBatchChapterTranslation(ready, background = true)
                    }
                    return@launchIO
                }
                attempts++
                if (attempts < AUTO_PRETRANSLATE_MAX_ATTEMPTS) kotlinx.coroutines.delay(AUTO_PRETRANSLATE_RETRY_DELAY_MS)
            }
        }
    }

    private fun canLoadChapterPagesInBackground(chapter: ReaderChapter): Boolean {
        if (canLoadAhead() || chapter.pageLoader?.isLocal == true) return true
        val sourceManga = state.value.mergedManga?.get(chapter.chapter.manga_id) ?: chapter.manga ?: manga
        val local = sourceManga?.isLocal() == true
        val downloaded = !local && chapter.pageLoader == null && sourceManga != null && downloadManager.isChapterDownloaded(
            chapter.chapter.name, chapter.chapter.scanlator, chapter.chapter.url,
            sourceManga.ogTitle, sourceManga.source, skipCache = true,
        )
        val pages = chapter.pages
        return PreTranslateNextChapterTrigger.canLoadPages(
            isLocal = local,
            isDownloaded = downloaded,
            pages = pages,
            cached = { it.stream != null || it.imageUrl?.let(chapterCache::isImageInCache) == true },
        )
    }

    fun startBatchChapterTranslation(targetChapter: ReaderChapter? = null, background: Boolean = false) {
        val chapter = targetChapter ?: state.value.currentChapter
        if (chapter == null) {
            if (!background) eventChannel.trySend(Event.ShowSnackbar(MR.strings.shinku_no_active_chapter))
            return
        }
        val pages = chapter.pages?.map { it.translationOwner }?.distinctBy { it.index }
        if (pages.isNullOrEmpty()) {
            if (!background) eventChannel.trySend(Event.ShowSnackbar(MR.strings.shinku_chapter_pages_not_ready))
            return
        }

        val chapterId = chapter.chapter.id ?: 0L
        if (chapterId <= 0L) {
            if (!background) eventChannel.trySend(Event.ShowSnackbar(MR.strings.shinku_chapter_id_invalid))
            return
        }

        val profile = translationProfile()
        if (profile.cloudOnly && profile.provider == null) {
            if (background) {
                notifyAutoTranslationNotice(MR.strings.shinku_ai_translation_cloud_missing)
            } else {
                mutableState.update {
                    it.copy(
                        dialog = Dialog.AiInsight(
                            localized(MR.strings.shinku_translation_error),
                            localized(MR.strings.shinku_ai_translation_cloud_missing),
                        ),
                    )
                }
            }
            return
        }
        val batchUsesCloud = profile.route(interactive = !background) in listOf(ReaderTranslationRoute.CLOUD, ReaderTranslationRoute.AUTOMATIC)
        val requiresConsent = batchUsesCloud && shinkuPreferences.translationConsentRequired().get()
        if (background && profile.cloudOnly && profile.consentRequired) {
            notifyAutoTranslationNotice(MR.strings.shinku_pretranslate_cloud_requires_no_consent)
            return
        }
        if (!background) {
            if (state.value.batchTranslationProgress?.chapterId == chapterId && batchTranslationJob?.isActive == true) {
                showBatchTranslationProgress()
                return
            }
            if (state.value.preTranslateProgress?.chapterId == chapterId && preTranslateJob?.isActive == true && !requiresConsent) {
                showPreTranslateProgress()
                return
            }
            if (state.value.preTranslateProgress?.chapterId == chapterId) stopPreTranslateTask(showNotice = false)
            setTranslationVisible(true)
        } else if (state.value.batchTranslationProgress?.chapterId == chapterId || preTranslateJob?.isActive == true) {
            return
        }
        val backgroundSourceChapterId = autoPreTranslateAttemptChapterId ?: state.value.currentChapter?.chapter?.id
        val initialEngineLabel = if (batchUsesCloud) batchEngineLabel(profile) else localized(MR.strings.shinku_translation_engine_short_local)
        val canFallbackToLocal = batchUsesCloud && !profile.cloudOnly

        if (!background) {
            clearAreaOverlayHiddenState()
            areaTranslationJob?.cancel()
            batchTranslationJob?.cancel()
        }
        val job = viewModelScope.launch {
            var approvedForChapter: Set<RemoteAiContext>? = null
            val batchAuthorize: AuthorizeAiContext = if (background) {
                automaticAuthorization
            } else {
                { destination, prompt ->
                    ensureCurrentProfile(profile)
                    when {
                        destination != profile.provider?.destination -> null
                        !profile.consentRequired -> prompt.categories
                        else -> approvedForChapter?.takeIf(prompt::canSend) ?: authorizeRemoteContext(
                            destination, prompt, MR.strings.reader_remote_chapter_title, chapter.chapter.name,
                        )?.also { approvedForChapter = it }
                    }
                }
            }
            val total = pages.size
            var translatedCount = 0
            var currentEngineLabel = initialEngineLabel
            var cachedPages = 0
            var fallbackPages = 0
            var failedPages = 0
            var visitedPages = 0

            fun publishProgress(progress: BatchTranslationProgress) {
                mutableState.update { current ->
                    if (background) {
                        val dialog = (current.dialog as? Dialog.BatchTranslation)?.takeIf { it.background }
                        current.copy(
                            preTranslateProgress = progress,
                            dialog = dialog?.copy(
                                processedPages = progress.processedPages,
                                totalPages = progress.totalPages,
                                translatedCount = progress.translatedCount,
                                engineLabel = progress.engineLabel,
                                cachedPages = progress.cachedPages,
                                fallbackPages = progress.fallbackPages,
                                failedPages = progress.failedPages,
                            ) ?: current.dialog,
                        )
                    } else {
                        val dialog = (current.dialog as? Dialog.BatchTranslation)?.takeIf { !it.background }
                        current.copy(
                            batchTranslationProgress = progress,
                            dialog = dialog?.copy(
                                processedPages = progress.processedPages,
                                totalPages = progress.totalPages,
                                translatedCount = progress.translatedCount,
                                engineLabel = progress.engineLabel,
                                cachedPages = progress.cachedPages,
                                fallbackPages = progress.fallbackPages,
                                failedPages = progress.failedPages,
                            ) ?: current.dialog,
                        )
                    }
                }
            }

            fun clearProgress() {
                mutableState.update { current ->
                    if (background) {
                        current.copy(
                            preTranslateProgress = null,
                            dialog = if ((current.dialog as? Dialog.BatchTranslation)?.background == true) {
                                null
                            } else {
                                current.dialog
                            },
                        )
                    } else {
                        current.copy(
                            batchTranslationProgress = null,
                            dialog = if ((current.dialog as? Dialog.BatchTranslation)?.background == false) {
                                null
                            } else {
                                current.dialog
                            },
                        )
                    }
                }
            }

            // Start from the user's current active page forward, then wrap around to earlier pages
            val startIdx = if (background) {
                0
            } else {
                val active = state.value.activePage?.translationOwner
                val position = pages.indexOfFirst { active != null && it.samePage(active) }
                if (position >= 0) position else (state.value.currentPage - 1).coerceIn(0, pages.lastIndex)
            }
            val orderedPages = pages.drop(startIdx) + pages.take(startIdx)

            val initialProgress = BatchTranslationProgress(
                processedPages = 0,
                totalPages = total,
                translatedCount = 0,
                requiresConsent = requiresConsent,
                engineLabel = currentEngineLabel,
                cachedPages = 0,
                fallbackPages = 0,
                failedPages = 0,
                chapterId = chapterId,
                chapterName = chapter.chapter.name,
                background = background,
            )
            mutableState.update { current ->
                if (background) {
                    current.copy(
                        preTranslateProgress = initialProgress,
                        dialog = if ((current.dialog as? Dialog.BatchTranslation)?.background == true) {
                            Dialog.BatchTranslation(
                                processedPages = 0,
                                totalPages = total,
                                translatedCount = 0,
                                requiresConsent = requiresConsent,
                                engineLabel = currentEngineLabel,
                                chapterId = chapterId,
                                chapterName = chapter.chapter.name,
                                background = true,
                            )
                        } else {
                            current.dialog
                        },
                    )
                } else {
                    current.copy(
                        batchTranslationProgress = initialProgress,
                        dialog = Dialog.BatchTranslation(
                            processedPages = 0,
                            totalPages = total,
                            translatedCount = 0,
                            requiresConsent = requiresConsent,
                            engineLabel = currentEngineLabel,
                            chapterId = chapterId,
                            chapterName = chapter.chapter.name,
                            background = false,
                        ),
                    )
                }
            }

            suspend fun canTranslatePage(): Boolean {
                fun waitingForDialog(): Boolean {
                    if (!requiresConsent || approvedForChapter != null) return false
                    val dialog = state.value.dialog ?: return false
                    return dialog !is Dialog.BatchTranslation || dialog.background
                }
                while (isActive && (
                        (background && hasActiveForegroundTranslation()) || areaHiddenOverlayPage != null ||
                            manualPageTranslationJob?.isActive == true || waitingForDialog()
                        )
                ) {
                    kotlinx.coroutines.delay(120)
                }
                if (!isActive || (background && !shinkuPreferences.preTranslateNextChapter().get())) return false
                if (background && batchUsesCloud && shinkuPreferences.translationConsentRequired().get()) {
                    notifyAutoTranslationNotice(MR.strings.shinku_pretranslate_cloud_requires_no_consent)
                    return false
                }
                return true
            }

            for (page in orderedPages) {
                if (!canTranslatePage()) break
                try {
                    val result = withIOContext {
                        translatePage(page, profile, interactive = !background, background = background, authorize = batchAuthorize)
                    }
                    if (result == null || (!result.complete && result.count > 0)) {
                        failedPages++
                    } else if (result.count > 0) {
                        translatedCount++
                    }
                    if (result?.cached == true) cachedPages++
                    if (canFallbackToLocal && result?.fallback == true && !result.cached) {
                        fallbackPages++
                        currentEngineLabel = localized(MR.strings.shinku_translation_engine_short_fallback)
                    } else {
                        currentEngineLabel = initialEngineLabel
                    }
                } catch (declined: ReaderTranslationDeclined) {
                    clearProgress()
                    refreshOverlays()
                    if (background) {
                        retriggerCurrentPageLiveTranslation()
                        notifyAutoTranslationNotice(MR.strings.shinku_pretranslate_cloud_requires_no_consent)
                    } else {
                        withUIContext {
                            (visiblePages() + listOfNotNull(state.value.activePage)).distinct().forEach { visible ->
                                schedulePageTranslation(visible, allowLive = false, verify = true)
                            }
                        }
                    }
                    return@launch
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logcat(LogPriority.WARN) { "Batch translation failed on page ${page.number}" }
                    failedPages++
                }
                visitedPages++
                publishProgress(
                    initialProgress.copy(
                        processedPages = visitedPages,
                        translatedCount = translatedCount,
                        engineLabel = currentEngineLabel,
                        cachedPages = cachedPages,
                        fallbackPages = fallbackPages,
                        failedPages = failedPages,
                    ),
                )
            }

            clearProgress()
            refreshOverlays()
            if (state.value.activePage?.chapter?.chapter?.id == chapterId) retriggerCurrentPageLiveTranslation()
            if (background) {
                if (failedPages == 0 && visitedPages == total) {
                    autoNextChapterTriggeredFrom = backgroundSourceChapterId
                } else {
                    autoPreTranslateLastAttemptAt = android.os.SystemClock.elapsedRealtime()
                }
                return@launch
            }
            when {
                failedPages > 0 -> eventChannel.send(
                    Event.ShowSnackbar(
                        MR.strings.shinku_chapter_translation_complete_failed,
                        listOf(translatedCount, failedPages, cachedPages),
                    ),
                )
                fallbackPages > 0 -> eventChannel.send(
                    Event.ShowSnackbar(
                        MR.strings.shinku_chapter_translation_complete_fallback,
                        listOf(translatedCount, fallbackPages, cachedPages),
                    ),
                )
                translatedCount == 0 -> eventChannel.send(Event.ShowSnackbar(MR.strings.shinku_chapter_no_text))
                cachedPages > 0 -> eventChannel.send(
                    Event.ShowSnackbar(MR.strings.shinku_chapter_translation_reused, listOf(translatedCount, cachedPages)),
                )
                else -> eventChannel.send(
                    Event.ShowSnackbar(MR.strings.shinku_chapter_translation_complete, listOf(translatedCount)),
                )
            }
        }
        if (background) {
            preTranslateJob = job
        } else {
            batchTranslationJob = job
        }
    }

    fun cancelBatchChapterTranslation(retriggerLive: Boolean = true) {
        batchTranslationJob?.cancel()
        batchTranslationJob = null
        mutableState.update {
            it.copy(
                batchTranslationProgress = null,
                dialog = if ((it.dialog as? Dialog.BatchTranslation)?.background == false) null else it.dialog,
            )
        }
        refreshOverlays()
        eventChannel.trySend(Event.ShowSnackbar(MR.strings.shinku_chapter_translation_cancelled))
        if (retriggerLive) {
            viewModelScope.launchIO { retriggerCurrentPageLiveTranslation() }
        }
    }

    fun cancelPreTranslateNextChapter() {
        autoNextChapterTriggeredFrom = autoPreTranslateAttemptChapterId
        stopPreTranslateTask(showNotice = true)
    }

    private fun stopPreTranslateTask(showNotice: Boolean) {
        stopPreTranslateTask(showNotice = showNotice, retriggerLive = showNotice)
    }

    private fun stopPreTranslateTask(showNotice: Boolean, retriggerLive: Boolean) {
        autoPreTranslateJob?.cancel()
        autoPreTranslateJob = null
        preTranslateJob?.cancel()
        preTranslateJob = null
        mutableState.update {
            it.copy(
                preTranslateProgress = null,
                dialog = if ((it.dialog as? Dialog.BatchTranslation)?.background == true) null else it.dialog,
            )
        }
        if (showNotice) {
            eventChannel.trySend(Event.ShowSnackbar(MR.strings.shinku_next_chapter_pretranslate_cancelled))
        }
        if (retriggerLive) {
            viewModelScope.launchIO { retriggerCurrentPageLiveTranslation() }
        }
    }

    fun showBatchTranslationProgress() {
        val progress = state.value.batchTranslationProgress ?: return
        showTranslationProgressDialog(progress, background = false)
    }

    fun showPreTranslateProgress() {
        val progress = state.value.preTranslateProgress ?: return
        showTranslationProgressDialog(progress, background = true)
    }

    private fun showTranslationProgressDialog(progress: BatchTranslationProgress, background: Boolean) {
        mutableState.update {
            if (it.dialog != null && it.dialog !is Dialog.BatchTranslation && it.dialog !is Dialog.TranslationOptions && it.dialog !is Dialog.PageActions) {
                return@update it
            }
            it.copy(
                dialog = Dialog.BatchTranslation(
                    processedPages = progress.processedPages,
                    totalPages = progress.totalPages,
                    translatedCount = progress.translatedCount,
                    requiresConsent = progress.requiresConsent,
                    engineLabel = progress.engineLabel,
                    cachedPages = progress.cachedPages,
                    fallbackPages = progress.fallbackPages,
                    failedPages = progress.failedPages,
                    chapterId = progress.chapterId,
                    chapterName = progress.chapterName,
                    background = background,
                ),
            )
        }
    }

    fun clearChapterTranslation(chapterId: Long) {
        val affected = loadedTranslationPages().filter { it.chapter.chapter.id == chapterId }
        val jobs = pageTasks.filterKeys { it.first.chapter.chapter.id == chapterId }.values.toMutableList()
        if (state.value.batchTranslationProgress?.chapterId == chapterId) {
            batchTranslationJob?.let(jobs::add)
            cancelBatchChapterTranslation(retriggerLive = false)
        }
        if (state.value.preTranslateProgress?.chapterId == chapterId) {
            preTranslateJob?.let(jobs::add)
            stopPreTranslateTask(showNotice = false)
        }
        if (state.value.currentChapter?.chapter?.id == chapterId) {
            jobs.addAll(listOfNotNull(manualPageTranslationJob, areaTranslationJob))
            clearAreaOverlayHiddenState()
        }
        jobs.forEach { it.cancel() }
        viewModelScope.launchIO {
            jobs.forEach { it.join() }
            TranslationCache.clearChapter(chapterId)
            pageTranslations.clearRetryDelays(chapterId)
            withUIContext {
                affected.forEach { it.clearTranslation() }
                refreshOverlays()
            }
            eventChannel.trySend(Event.ShowSnackbar(MR.strings.shinku_chapter_translation_cleared))
        }
    }

    fun openTranslationOptions() {
        mutableState.update { it.copy(dialog = Dialog.TranslationOptions) }
    }

    fun openBubbleInspector() {
        mutableState.update { it.copy(dialog = Dialog.BubbleInspector) }
    }

    fun retranslateCurrentPage() = onTranslation(forceRefresh = true)

    private suspend fun getPageStream(
        page: ReaderPage,
        loader: com.shinku.reader.ui.reader.loader.PageLoader?,
        timeoutMs: Long = 15_000L,
        loadAhead: Boolean = false,
    ): (() -> java.io.InputStream)? {
        page.stream?.let { return it }

        val imageUrl = page.imageUrl
        if (imageUrl != null && chapterCache.isImageInCache(imageUrl)) {
            val fn = { chapterCache.getImageFile(imageUrl).inputStream() }
            page.stream = fn
            return fn
        }

        if (loader != null && page.status != Page.State.Ready) {
            if (loadAhead && !loader.isLocal && !canLoadAhead()) return null
            val ready = try {
                kotlinx.coroutines.withTimeout(timeoutMs) {
                    kotlinx.coroutines.coroutineScope {
                        val loadJob = launch { loader.loadPage(page) }
                        try {
                            val terminal = page.statusFlow.first {
                                it == Page.State.Ready || it is Page.State.Error
                            }
                            terminal == Page.State.Ready
                        } finally {
                            loadJob.cancel()
                        }
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                if (e is kotlinx.coroutines.TimeoutCancellationException) false else throw e
            } catch (_: Exception) {
                false
            }
            if (!ready) return null
        }

        return page.stream ?: page.imageUrl?.let { url ->
            if (chapterCache.isImageInCache(url)) {
                val fn = { chapterCache.getImageFile(url).inputStream() }
                page.stream = fn
                fn
            } else {
                null
            }
        }
    }

    private fun detectBackgroundColor(bitmap: Bitmap, rect: android.graphics.Rect): Int {
        // Inflate the bounding box slightly (by 15%) to sample the actual speech balloon area rather than text glyphs
        val paddingX = (rect.width() * 0.15).toInt().coerceAtLeast(8)
        val paddingY = (rect.height() * 0.15).toInt().coerceAtLeast(8)

        val left = (rect.left - paddingX).coerceIn(0, bitmap.width - 1)
        val top = (rect.top - paddingY).coerceIn(0, bitmap.height - 1)
        val right = (rect.right + paddingX).coerceIn(0, bitmap.width - 1)
        val bottom = (rect.bottom + paddingY).coerceIn(0, bitmap.height - 1)

        val colors = mutableListOf<Int>()
        val stepX = kotlin.math.max(1, (right - left) / 12)
        val stepY = kotlin.math.max(1, (bottom - top) / 12)

        // Sample top and bottom borders
        for (x in left..right step stepX) {
            colors.add(bitmap.getPixel(x, top))
            colors.add(bitmap.getPixel(x, bottom))
        }
        // Sample left and right borders
        for (y in top..bottom step stepY) {
            colors.add(bitmap.getPixel(left, y))
            colors.add(bitmap.getPixel(right, y))
        }

        if (colors.isEmpty()) return android.graphics.Color.WHITE

        // In manga scanlation, background paper is either clean white or dark inverted panel.
        // Indiscriminately averaging black ink lines and white paper produces muddy gray.
        var lightCount = 0
        var darkCount = 0
        for (c in colors) {
            val r = android.graphics.Color.red(c)
            val g = android.graphics.Color.green(c)
            val b = android.graphics.Color.blue(c)
            val luminance = 0.299 * r + 0.587 * g + 0.114 * b
            if (luminance >= 140) lightCount++ else darkCount++
        }

        return if (lightCount >= darkCount) {
            android.graphics.Color.WHITE
        } else {
            android.graphics.Color.BLACK
        }
    }

    private fun isDarkColor(color: Int): Boolean {
        val r = android.graphics.Color.red(color)
        val g = android.graphics.Color.green(color)
        val b = android.graphics.Color.blue(color)
        val luminance = 0.299 * r + 0.587 * g + 0.114 * b
        return luminance < 128
    }

    private fun detectBubbleBounds(
        bitmap: Bitmap,
        textRect: android.graphics.Rect,
        bgColor: Int,
        otherRects: List<android.graphics.Rect>,
    ): android.graphics.Rect {
        if (textRect.width() <= 0 || textRect.height() <= 0) return textRect

        val bgR = android.graphics.Color.red(bgColor)
        val bgG = android.graphics.Color.green(bgColor)
        val bgB = android.graphics.Color.blue(bgColor)
        val bgLum = (0.299f * bgR + 0.587f * bgG + 0.114f * bgB).toInt()
        val isLightBg = bgLum >= 128

        fun isBoundaryPixel(pixelColor: Int): Boolean {
            val r = android.graphics.Color.red(pixelColor)
            val g = android.graphics.Color.green(pixelColor)
            val b = android.graphics.Color.blue(pixelColor)
            val lum = (0.299f * r + 0.587f * g + 0.114f * b).toInt()

            return if (isLightBg) {
                lum < 95 || (bgLum - lum) > 80
            } else {
                lum > 160 || (lum - bgLum) > 80
            }
        }

        val width = textRect.width()
        val height = textRect.height()
        val maxHorizontalExpansion = (width * HORIZONTAL_MASK_PADDING).toInt()
        val maxVerticalExpansion = (height * VERTICAL_MASK_PADDING).toInt()

        val minLeft = maxOf(0, textRect.left - maxHorizontalExpansion)
        val maxRight = minOf(bitmap.width - 1, textRect.right + maxHorizontalExpansion)
        val minTop = maxOf(0, textRect.top - maxVerticalExpansion)
        val maxBottom = minOf(bitmap.height - 1, textRect.bottom + maxVerticalExpansion)

        val sampleYs = intArrayOf(
            textRect.top + (height * 0.15f).toInt().coerceIn(0, height - 1),
            textRect.top + (height * 0.35f).toInt().coerceIn(0, height - 1),
            textRect.top + (height * 0.50f).toInt().coerceIn(0, height - 1),
            textRect.top + (height * 0.65f).toInt().coerceIn(0, height - 1),
            textRect.top + (height * 0.85f).toInt().coerceIn(0, height - 1),
        )

        var bubbleLeft = textRect.left
        val probeStep = 2
        for (x in textRect.left downTo minLeft step probeStep) {
            if (otherRects.any { other -> x in other.left..other.right && textRect.bottom >= other.top && textRect.top <= other.bottom }) {
                bubbleLeft = (x + probeStep).coerceAtMost(textRect.left)
                break
            }
            var edgeHitCount = 0
            for (y in sampleYs) {
                if (isBoundaryPixel(bitmap.getPixel(x, y))) {
                    edgeHitCount++
                }
            }
            if (edgeHitCount >= 2 || isBoundaryPixel(bitmap.getPixel(x, textRect.centerY()))) {
                bubbleLeft = (x + 3).coerceAtMost(textRect.left)
                break
            }
            bubbleLeft = x
        }

        var bubbleRight = textRect.right
        for (x in textRect.right..maxRight step probeStep) {
            if (otherRects.any { other -> x in other.left..other.right && textRect.bottom >= other.top && textRect.top <= other.bottom }) {
                bubbleRight = (x - probeStep).coerceAtLeast(textRect.right)
                break
            }
            var edgeHitCount = 0
            for (y in sampleYs) {
                if (isBoundaryPixel(bitmap.getPixel(x, y))) {
                    edgeHitCount++
                }
            }
            if (edgeHitCount >= 2 || isBoundaryPixel(bitmap.getPixel(x, textRect.centerY()))) {
                bubbleRight = (x - 3).coerceAtLeast(textRect.right)
                break
            }
            bubbleRight = x
        }

        val sampleXs = intArrayOf(
            bubbleLeft + ((bubbleRight - bubbleLeft) * 0.20f).toInt().coerceIn(0, maxOf(1, bubbleRight - bubbleLeft)),
            bubbleLeft + ((bubbleRight - bubbleLeft) * 0.50f).toInt().coerceIn(0, maxOf(1, bubbleRight - bubbleLeft)),
            bubbleLeft + ((bubbleRight - bubbleLeft) * 0.80f).toInt().coerceIn(0, maxOf(1, bubbleRight - bubbleLeft)),
        )

        var bubbleTop = textRect.top
        for (y in textRect.top downTo minTop step probeStep) {
            if (otherRects.any { other -> y in other.top..other.bottom && bubbleRight >= other.left && bubbleLeft <= other.right }) {
                bubbleTop = (y + probeStep).coerceAtMost(textRect.top)
                break
            }
            var edgeHitCount = 0
            for (x in sampleXs) {
                if (isBoundaryPixel(bitmap.getPixel(x, y))) {
                    edgeHitCount++
                }
            }
            if (edgeHitCount >= 2 || isBoundaryPixel(bitmap.getPixel(textRect.centerX(), y))) {
                bubbleTop = (y + 3).coerceAtMost(textRect.top)
                break
            }
            bubbleTop = y
        }

        var bubbleBottom = textRect.bottom
        for (y in textRect.bottom..maxBottom step probeStep) {
            if (otherRects.any { other -> y in other.top..other.bottom && bubbleRight >= other.left && bubbleLeft <= other.right }) {
                bubbleBottom = (y - probeStep).coerceAtLeast(textRect.bottom)
                break
            }
            var edgeHitCount = 0
            for (x in sampleXs) {
                if (isBoundaryPixel(bitmap.getPixel(x, y))) {
                    edgeHitCount++
                }
            }
            if (edgeHitCount >= 2 || isBoundaryPixel(bitmap.getPixel(textRect.centerX(), y))) {
                bubbleBottom = (y - 3).coerceAtLeast(textRect.bottom)
                break
            }
            bubbleBottom = y
        }

        return android.graphics.Rect(bubbleLeft, bubbleTop, bubbleRight, bubbleBottom)
    }

    fun onFootnotes() {
        val page = (state.value.dialog as? Dialog.PageActions)?.page ?: return
        performAiAction(page, localized(MR.strings.action_interactive_footnotes)) { text ->
            val apiKey = shinkuPreferences.geminiApiKey().get().trim()
            val model = shinkuPreferences.geminiModel().get()
            val activeEngine = aiEngineRegistry.getActiveEngine()
            if (!activeEngine.isAvailable && apiKey.isBlank()) {
                localized(MR.strings.shinku_ai_key_required_footnotes)
            } else {
                geminiVibeSearch.explainFootnotes(text, apiKey, model) { destination, prompt ->
                    authorizeRemoteContext(destination, prompt, MR.strings.remote_ai_ocr_title)
                }
            }
        }
    }

    fun onCharacterCodex() {
        val page = (state.value.dialog as? Dialog.PageActions)?.page ?: return
        val currentChapter = state.value.currentChapter
        val activeManga = currentChapter?.manga ?: manga
        performAiAction(page, localized(MR.strings.shinku_ai_codex_title)) { text ->
            val apiKey = shinkuPreferences.geminiApiKey().get().trim()
            val model = shinkuPreferences.geminiModel().get()
            val activeEngine = aiEngineRegistry.getActiveEngine()
            if (!activeEngine.isAvailable && apiKey.isBlank()) {
                localized(MR.strings.shinku_ai_key_required_codex)
            } else {
                geminiVibeSearch.explainCharacterAndLoreCodex(
                    text = text,
                    mangaTitle = activeManga?.title.orEmpty(),
                    chapterName = currentChapter?.chapter?.name.orEmpty(),
                    apiKey = apiKey,
                    model = model,
                    synopsis = activeManga?.description,
                    authorize = { destination, prompt ->
                        authorizeRemoteContext(destination, prompt, MR.strings.remote_ai_ocr_title)
                    },
                )
            }
        }
    }

    private suspend fun finishAreaDialog(page: ReaderPage, dialog: Dialog) {
        withUIContext {
            if (areaHiddenOverlayPage === page.translationOwner && state.value.dialog === Dialog.AiProcessing) {
                mutableState.update { it.copy(dialog = dialog) }
            } else if (dialog is Dialog.AreaOcr && !dialog.bitmap.isRecycled) {
                dialog.bitmap.recycle()
            }
        }
    }

    fun onAreaOcr(snapshot: android.graphics.Bitmap? = null) {
        val page = (
            (state.value.dialog as? Dialog.PageActions)?.page
                ?: state.value.activePage
                ?: (state.value.viewer as? com.shinku.reader.ui.reader.viewer.pager.PagerViewer)?.currentPage as? ReaderPage
                ?: (state.value.viewer as? com.shinku.reader.ui.reader.viewer.webtoon.WebtoonViewer)?.currentPage as? ReaderPage
                ?: run {
                    eventChannel.trySend(Event.ShowSnackbar(MR.strings.shinku_no_active_page_selected))
                    return
                }
            ).translationOwner
        manualPageTranslationJob?.cancel()
        areaTranslationJob?.cancel()
        hideAreaOverlayFor(page)

        if (snapshot != null && !ImageUtil.isBlackOrBlank(snapshot)) {
            mutableState.update { it.copy(dialog = Dialog.AreaOcr(page, snapshot, viewport = true)) }
            return
        }

        if (snapshot != null) {
            logcat(LogPriority.WARN) { "Area OCR received blank or black snapshot, falling back to page decoding" }
        }

        val chapter = page.chapter
        mutableState.update { it.copy(dialog = Dialog.AiProcessing) }
        areaTranslationJob = viewModelScope.launchIO {
            try {
                val stream = getPageStream(page, chapter.pageLoader)
                    ?: throw Exception(localized(MR.strings.shinku_page_image_not_available_ocr))
                val decoder = ImageDecoder.newInstance(stream())
                    ?: throw Exception(localized(MR.strings.shinku_failed_decode_page_image))
                val bitmap = try {
                    decoder.decode()
                } finally {
                    decoder.recycle()
                } ?: throw Exception(localized(MR.strings.shinku_failed_decode_page_image))
                if (ImageUtil.isBlackOrBlank(bitmap)) {
                    bitmap.recycle()
                    throw Exception(localized(MR.strings.shinku_decoded_image_blank))
                }
                finishAreaDialog(page, Dialog.AreaOcr(page, bitmap))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logcat(LogPriority.ERROR, e)
                finishAreaDialog(
                    page,
                    Dialog.AiInsight(localized(MR.strings.shinku_area_ocr_error), localized(MR.strings.shinku_area_ocr_error_message)),
                )
            }
        }
    }

    fun openAreaOcrWithBitmap(result: Dialog.AreaTranslationResult) {
        areaTranslationJob?.cancel()
        hideAreaOverlayFor(result.page)
        mutableState.update { it.copy(dialog = Dialog.AreaOcr(result.page, result.bitmap, result.viewport)) }
    }

    fun applyAreaTranslationAsOverlay(result: Dialog.AreaTranslationResult) {
        areaTranslationJob?.cancel()
        hideAreaOverlayFor(result.page)
        mutableState.update { it.copy(dialog = Dialog.AiProcessing) }
        areaTranslationJob = viewModelScope.launchIO {
            try {
                val page = result.page.translationOwner
                pageTranslations.onPage(TranslationPageId(page.chapter.chapter.id ?: 0L, page.index)) {
                    val translatedBlocks = result.areaBlocks.filter { it.translatedText.isNotBlank() }
                    if (translatedBlocks.isEmpty()) throw ReaderTranslationFailure(result.originalText)
                    saveAreaTranslationLocked(
                        page, translatedBlocks, result.targetLanguage, result.cacheKey,
                        result.sourceIdentity, partial = result.partial || translatedBlocks.size != result.areaBlocks.size,
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                withUIContext {
                    closeDialog()
                    eventChannel.trySend(Event.ShowSnackbar(MR.strings.shinku_translation_error))
                }
            }
        }
    }

    private suspend fun saveAreaTranslationLocked(
        page: ReaderPage,
        blocks: List<TranslatedBlock>,
        targetLanguage: String,
        cacheKey: String,
        sourceIdentity: String?,
        partial: Boolean = false,
    ) {
        val owner = page.translationOwner
        val chapterId = owner.chapter.chapter.id ?: 0L
        val identity = getPageStream(owner, owner.chapter.pageLoader)?.let { imageIdentity(it) }
        val profile = translationProfile()
        if (sourceIdentity != identity || cacheKey !in profile.cacheKeys) throw ReaderTranslationFailure("")
        val saved = if (identity != null && chapterId > 0L) {
            val cache = profile.pageCache(chapterId, owner.index, identity)
            cache.writeAreas(cacheKey, blocks)
            cache.read()
        } else {
            null
        }
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        withUIContext {
            if (areaHiddenOverlayPage !== owner || state.value.dialog !== Dialog.AiProcessing) return@withUIContext
            if (targetLanguage != translationProfile().targetLanguage || cacheKey !in translationProfile().cacheKeys) {
                closeDialog()
                return@withUIContext
            }
            val existing = owner.translationBlocks.takeIf {
                owner.translationLanguage == targetLanguage && owner.translationSourceIdentity == identity
            }.orEmpty()
            val merged = saved?.display ?: mergeTranslationAreas(existing, blocks)
            owner.showTranslationBlocks(profile, saved?.key ?: cacheKey, merged, true, identity, complete = saved?.complete == true)
            clearAreaOverlayHiddenState()
            val alreadyLive = state.value.translationVisible
            setTranslationVisible(true)
            mutableState.update { it.copy(dialog = null) }
            if (alreadyLive) scheduleVisibleTranslations(state.value.activePage)
            eventChannel.trySend(
                Event.ShowSnackbar(if (partial) MR.strings.shinku_translation_partial else MR.strings.shinku_translation_placed_over_area),
            )
        }
    }

    private fun boundedTranslationArea(rect: android.graphics.Rect, width: Int, height: Int): android.graphics.Rect {
        val left = rect.left.coerceIn(0, width - 1)
        val top = rect.top.coerceIn(0, height - 1)
        return android.graphics.Rect(left, top, rect.right.coerceIn(left + 1, width), rect.bottom.coerceIn(top + 1, height))
    }

    fun translateArea(
        page: ReaderPage,
        bitmap: android.graphics.Bitmap,
        cropRect: android.graphics.Rect,
        pageCropRect: android.graphics.Rect = cropRect,
        sourceWidth: Int = 0,
        sourceHeight: Int = 0,
        asOverlay: Boolean = true,
        viewport: Boolean = false,
        turn: Int = 0,
    ) {
        val left = cropRect.left.coerceIn(0, bitmap.width - 1)
        val top = cropRect.top.coerceIn(0, bitmap.height - 1)
        val right = cropRect.right.coerceIn(left + 1, bitmap.width)
        val bottom = cropRect.bottom.coerceIn(top + 1, bitmap.height)
        val width = right - left
        val height = bottom - top

        if (width <= 0 || height <= 0) {
            eventChannel.trySend(Event.ShowSnackbar(MR.strings.shinku_invalid_area_selected))
            return
        }

        val safeRect = android.graphics.Rect(left, top, right, bottom)

        hideAreaOverlayFor(page)
        manualPageTranslationJob?.cancel()
        areaTranslationJob?.cancel()
        mutableState.update { it.copy(dialog = Dialog.AiProcessing) }
        areaTranslationJob = viewModelScope.launchIO {
            try {
                val profile = translationProfile()
                if (profile.route(interactive = true) == ReaderTranslationRoute.CACHE_ONLY) {
                    finishAreaDialog(page, Dialog.AiInsight(localized(MR.strings.shinku_translation_error), localized(MR.strings.shinku_ai_translation_cloud_missing)))
                    return@launchIO
                }
                val sourceIdentity = getPageStream(page, page.chapter.pageLoader)?.let { imageIdentity(it) }

                val cropped = android.graphics.Bitmap.createBitmap(bitmap, left, top, width, height)
                val ocrResults = try {
                    textRecognitionInteractor.recognizeText(
                        cropped,
                        profile.sourceLanguage,
                        sourceIdentity?.takeUnless { viewport }?.let { "$it:area:${safeRect.toShortString()}" },
                    )
                } finally {
                    if (cropped !== bitmap) cropped.recycle()
                }
                val cleanedResults = ocrResults.mapNotNull { result ->
                    val cleanedText = OcrWatermarkFilter.cleanText(result.text)
                    cleanedText.takeIf { it.isNotBlank() }?.let { result.copy(text = it) }
                }
                val rawText = cleanedResults.joinToString("\n") { it.text }.trim()

                if (rawText.isBlank()) {
                    finishAreaDialog(
                        page,
                        Dialog.AiInsight(localized(MR.strings.shinku_area_translation_title), localized(MR.strings.shinku_area_translation_no_text)),
                    )
                    return@launchIO
                }

                val pageWidth = sourceWidth.takeIf { it > 0 } ?: bitmap.width
                val pageHeight = sourceHeight.takeIf { it > 0 } ?: bitmap.height
                val region = boundedTranslationArea(pageCropRect, pageWidth, pageHeight)
                val areaItems = cleanedResults.mapIndexedNotNull { id, result ->
                    val box = result.boundingBox ?: return@mapIndexedNotNull null
                    val relative = OverlayBox(
                        box.left.toFloat() / width, box.top.toFloat() / height,
                        box.right.toFloat() / width, box.bottom.toFloat() / height,
                    ).rotate(-turn)
                    val mapped = boundedTranslationArea(
                        android.graphics.Rect(
                            region.left + (relative.left * region.width()).toInt(),
                            region.top + (relative.top * region.height()).toInt(),
                            region.left + (relative.right * region.width()).toInt(),
                            region.top + (relative.bottom * region.height()).toInt(),
                        ),
                        pageWidth,
                        pageHeight,
                    )
                    val sample = android.graphics.Rect(
                        safeRect.left + box.left,
                        safeRect.top + box.top,
                        safeRect.left + box.right,
                        safeRect.top + box.bottom,
                    )
                    Triple(id, result, mapped to sample)
                }
                if (areaItems.isEmpty()) throw ReaderTranslationFailure(rawText)

                val chapterId = page.chapter.chapter.id ?: 0L
                pageTranslations.onPage(TranslationPageId(chapterId, page.index)) {
                    val saved = sourceIdentity?.let { profile.pageCache(chapterId, page.index, it).read() }
                    val translatedById = mutableMapOf<Int, String>()
                    val inputs = areaItems.mapNotNull { (id, result, mapped) ->
                        val found = saved?.find(result.text, mapped.first, pageWidth, pageHeight)
                        if (found == null) {
                            GeminiVibeSearch.TranslationBlockInput(id, result.text)
                        } else {
                            translatedById[id] = found.translatedText
                            null
                        }
                    }
                    val cacheKey = if (inputs.isEmpty()) {
                        saved?.key ?: profile.preferredKey
                    } else {
                        val areaContext = if (canBuildStoryContext(profile)) buildTranslationContext(page, page.chapter, chapterId, profile) else ""
                        val (key, translated) = translateReaderBlocks(inputs, profile, storyContext = areaContext)
                        translated.forEach { translatedById[it.id] = it.text }
                        if (saved != null && inputs.size != areaItems.size && saved.key != key) profile.fallbackKey ?: key else key
                    }
                    val areaBlocks = areaItems.map { (id, result, mapped) ->
                        val sampleRect = boundedTranslationArea(mapped.second, bitmap.width, bitmap.height)
                        val bgColor = detectBackgroundColor(bitmap, sampleRect)
                        TranslatedBlock(
                            originalText = result.text,
                            translatedText = translatedById[id].orEmpty(),
                            boundingBox = mapped.first,
                            bubbleRect = mapped.first,
                            sourceWidth = pageWidth,
                            sourceHeight = pageHeight,
                            bgColor = bgColor,
                            textColor = if (isDarkColor(bgColor)) android.graphics.Color.WHITE else android.graphics.Color.BLACK,
                        )
                    }
                    val translatedBlocks = areaBlocks.filter { it.translatedText.isNotBlank() }
                    if (translatedBlocks.isEmpty()) throw ReaderTranslationFailure(rawText)
                    val complete = translatedBlocks.size == cleanedResults.size
                    val translatedText = cleanedResults.mapIndexed { id, result ->
                        translatedById[id] ?: localized(MR.strings.shinku_translation_untranslated_line, result.text)
                    }.joinToString("\n")
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()

                    ensureCurrentProfile(profile)
                    if (asOverlay) {
                        saveAreaTranslationLocked(
                            page, translatedBlocks, profile.targetLanguage, cacheKey, sourceIdentity, partial = !complete,
                        )
                    } else {
                        finishAreaDialog(
                            page,
                            Dialog.AreaTranslationResult(
                                originalText = rawText,
                                translatedText = translatedText,
                                targetLanguage = profile.targetLanguage,
                                cacheKey = cacheKey,
                                page = page,
                                bitmap = bitmap,
                                viewport = viewport,
                                sourceIdentity = sourceIdentity,
                                areaBlocks = areaBlocks,
                                partial = !complete,
                            ),
                        )
                    }
                }
            } catch (_: ReaderTranslationDeclined) {
                withUIContext { restoreAreaOverlayIfNeeded() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: ReaderTranslationFailure) {
                finishAreaDialog(page, Dialog.AiInsight(localized(MR.strings.shinku_translation_failed_original_text), e.originalText))
            } catch (e: Exception) {
                logcat(LogPriority.ERROR, e)
                finishAreaDialog(
                    page,
                    Dialog.AiInsight(localized(MR.strings.shinku_translation_error), localized(MR.strings.shinku_area_translation_failed_message)),
                )
            }
        }
    }

    fun onChapterRecap() {
        val currentChapter = state.value.currentChapter
        val currentChapterName = currentChapter?.chapter?.name ?: localized(MR.strings.reader_current_chapter)
        val activeManga = currentChapter?.manga ?: manga
        val mangaTitle = activeManga?.title ?: localized(MR.strings.shinku_unknown_series)
        val currentChapterId = currentChapter?.chapter?.id

        viewModelScope.launchIO {
            mutableState.update { it.copy(dialog = Dialog.AiProcessing) }
            try {
                val apiKey = shinkuPreferences.geminiApiKey().get().trim()
                val model = shinkuPreferences.geminiModel().get()
                val activeEngine = aiEngineRegistry.getActiveEngine()
                val recap = if (!activeEngine.isAvailable && apiKey.isBlank()) {
                    localized(MR.strings.shinku_ai_key_required_recap)
                } else {
                    // Only take chapters strictly up to the chapter currently being read to prevent spoilers/skew
                    val currentIndex = if (currentChapterId != null) {
                        chapterList.indexOfFirst { it.chapter.id == currentChapterId }
                    } else {
                        -1
                    }
                    val chaptersUpToCurrent = if (currentIndex >= 0) {
                        chapterList.take(currentIndex + 1)
                    } else {
                        chapterList
                    }
                    val readChapters = chaptersUpToCurrent
                        .filter { it.chapter.read || it.chapter.id == currentChapterId }
                        .takeLast(8)
                        .map { it.chapter.name }
                        .ifEmpty { listOf(currentChapterName) }

                    geminiVibeSearch.getChapterRecap(
                        title = mangaTitle,
                        chapterNames = readChapters,
                        apiKey = apiKey,
                        model = model,
                        synopsis = activeManga?.description,
                        author = activeManga?.author,
                        genres = activeManga?.genre,
                        originalTitle = activeManga?.ogTitle,
                        authorize = { destination, prompt ->
                            authorizeRemoteContext(destination, prompt, MR.strings.remote_ai_recap_title)
                        },
                    )
                }
                mutableState.update {
                    it.copy(
                        dialog = Dialog.AiInsight(
                            localized(MR.strings.shinku_story_so_far_title, currentChapterName),
                            recap,
                        ),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logcat(LogPriority.ERROR, e)
                mutableState.update {
                    it.copy(
                        dialog = Dialog.AiInsight(
                            localized(MR.strings.shinku_recap_error),
                            localized(MR.strings.shinku_recap_error_message),
                        ),
                    )
                }
            }
        }
    }

    private inline fun <T> decodeBitmapUse(
        stream: () -> java.io.InputStream,
        block: (Bitmap) -> T,
    ): T? {
        val decoder = ImageDecoder.newInstance(stream()) ?: return null
        val bitmap = try {
            decoder.decode()
        } finally {
            decoder.recycle()
        } ?: return null
        return try {
            block(bitmap)
        } finally {
            bitmap.recycle()
        }
    }

    fun onPageReady(page: ReaderPage) {
        val active = state.value.activePage?.samePage(page) == true ||
            state.value.viewer?.visibleTranslationPages()?.any { it.samePage(page) } == true
        schedulePageTranslation(page, allowLive = active, verify = true)
        if (
            !readerPreferences.guidedView().get() ||
            state.value.viewer !is com.shinku.reader.ui.reader.viewer.pager.PagerViewer
        ) {
            return
        }

        val stream = page.stream ?: return
        val isRtl = state.value.viewer is com.shinku.reader.ui.reader.viewer.pager.R2LPagerViewer
        viewModelScope.launchIO {
            try {
                val panels = decodeBitmapUse(stream) { bitmap ->
                    panelDetectionInteractor.detectPanels(bitmap, isRtl = isRtl)
                } ?: return@launchIO
                if (panels.isNotEmpty()) {
                    eventChannel.send(Event.PanelsDetected(page, panels))
                }
            } catch (e: Exception) {
                logcat(LogPriority.ERROR, e)
            }
        }
    }

    private fun performAiAction(page: ReaderPage, title: String, action: suspend (String) -> String) {
        if (page.status != Page.State.Ready) return
        val stream = page.stream ?: return

        viewModelScope.launchIO {
            mutableState.update { it.copy(dialog = Dialog.AiProcessing) }
            try {
                val ocrResults = decodeBitmapUse(stream) { bitmap ->
                    textRecognitionInteractor.recognizeText(
                        bitmap,
                        shinkuPreferences.translationSourceLanguage().get(),
                    )
                } ?: throw Exception(localized(MR.strings.shinku_failed_decode_image))
                val fullText = ocrResults.joinToString("\n") { it.text }

                if (fullText.isBlank()) {
                    mutableState.update {
                        it.copy(
                            dialog = Dialog.AiInsight(title, localized(MR.strings.shinku_no_text_detected_on_page)),
                        )
                    }
                    return@launchIO
                }

                val result = action(fullText)
                mutableState.update { it.copy(dialog = Dialog.AiInsight(title, result)) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logcat(LogPriority.ERROR, e)
                mutableState.update {
                    it.copy(
                        dialog = Dialog.AiInsight(
                            localized(MR.strings.shinku_ai_error_title),
                            localized(MR.strings.shinku_ai_request_failed),
                        ),
                    )
                }
            }
        }
    }
    // SY <--

    /**
     * Sets the image of the selected page as cover and notifies the UI of the result.
     */
    fun setAsCover(useExtraPage: Boolean) {
        // SY -->
        val page = if (useExtraPage) {
            (state.value.dialog as? Dialog.PageActions)?.extraPage
        } else {
            (state.value.dialog as? Dialog.PageActions)?.page
        }
        // SY <--
        if (page?.status != Page.State.Ready) return
        val manga = manga ?: return
        val stream = page.stream ?: return

        viewModelScope.launchNonCancellable {
            val result = try {
                manga.editCover(Injekt.get(), stream())
                if (manga.isLocal() || manga.favorite) {
                    SetAsCoverResult.Success
                } else {
                    SetAsCoverResult.AddToLibraryFirst
                }
            } catch (e: Exception) {
                SetAsCoverResult.Error
            }
            eventChannel.send(Event.SetCoverResult(result))
        }
    }

    enum class SetAsCoverResult {
        Success,
        AddToLibraryFirst,
        Error,
    }

    sealed interface SaveImageResult {
        class Success(val uri: Uri) : SaveImageResult
        class Error(val error: Throwable) : SaveImageResult
    }

    /**
     * Starts the service that updates the last chapter read in sync services. This operation
     * will run in a background thread and errors are ignored.
     */
    private fun updateTrackChapterRead(readerChapter: ReaderChapter) {
        if (incognitoMode) return
        if (!trackPreferences.autoUpdateTrack().get()) return

        val manga = manga ?: return
        val context = Injekt.get<Application>()

        viewModelScope.launchNonCancellable {
            syncTrack.updateProgress(context, manga.id, readerChapter.chapter.chapter_number.toDouble())
        }
    }

    /**
     * Enqueues these [chapters] to be deleted when [deletePendingChapters] is called. The download
     * manager handles persisting them across process deaths.
     */
    private fun enqueueDeleteReadChapters(chapters: List<Chapter>, chapter: ReaderChapter) {
        if (!chapter.chapter.read) return
        val mergedManga = state.value.mergedManga
        // SY -->
        val manga = if (mergedManga.isNullOrEmpty()) {
            manga
        } else {
            mergedManga[chapter.chapter.manga_id]
        } ?: return
        // SY <--

        viewModelScope.launchNonCancellable {
            downloadManager.enqueueChaptersToDelete(chapters, manga)
        }
    }

    /**
     * Deletes all the pending chapters. This operation will run in a background thread and errors
     * are ignored.
     */
    private fun deletePendingChapters() {
        viewModelScope.launchNonCancellable {
            downloadManager.deletePendingChapters()
            tempFileManager.deleteTempFiles()
        }
    }

    @Immutable
    data class State(
        val manga: Manga? = null,
        val viewerChapters: ViewerChapters? = null,
        val bookmarked: Boolean = false,
        val isLoadingAdjacentChapter: Boolean = false,
        val currentPage: Int = -1,
        val avgPageTime: Long = 0L,

        /**
         * Viewer used to display the pages (pager, webtoon, ...).
         */
        val viewer: Viewer? = null,
        val translationVisible: Boolean = false,
        val translationRevision: Long = 0L,
        val translationStatusRevision: Long = 0L,
        val dialog: Dialog? = null,
        val menuVisible: Boolean = false,
        @IntRange(from = -100, to = 100) val brightnessOverlayValue: Int = 0,

        // SY -->
        val currentPageText: String = "",
        val currentPanelIndex: Int = 0,
        val currentPanelCount: Int = 0,
        val meta: RaisedSearchMetadata? = null,
        val mergedManga: Map<Long, Manga>? = null,
        val ehUtilsVisible: Boolean = false,
        val lastShiftDoubleState: Boolean? = null,
        val indexPageToShift: Int? = null,
        val indexChapterToShift: Long? = null,
        val doublePages: Boolean = false,
        val dateRelativeTime: Boolean = true,
        val autoScroll: Boolean = false,
        val isAutoScrollEnabled: Boolean = false,
        val ehAutoscrollFreq: String = "",
        val coverColor: Int? = null,
        val activePage: ReaderPage? = null,
        val batchTranslationProgress: BatchTranslationProgress? = null,
        val preTranslateProgress: BatchTranslationProgress? = null,
        // SY <--
    ) {
        val currentChapter: ReaderChapter?
            get() = viewerChapters?.currChapter

        val totalPages: Int
            get() = currentChapter?.pages?.size ?: -1
    }

    data class BatchTranslationProgress(
        val processedPages: Int,
        val totalPages: Int,
        val translatedCount: Int,
        val requiresConsent: Boolean,
        val engineLabel: String = "",
        val cachedPages: Int = 0,
        val fallbackPages: Int = 0,
        val failedPages: Int = 0,
        val chapterId: Long = 0L,
        val chapterName: String = "",
        val background: Boolean = false,
    )

    sealed interface Dialog {
        data object Loading : Dialog
        data object Settings : Dialog
        data object ReadingModeSelect : Dialog
        data object OrientationModeSelect : Dialog

        // SY -->
        data object ChapterList : Dialog
        // SY <--

        data class PageActions(
            val page: ReaderPage/* SY --> */,
            val extraPage: ReaderPage? = null, /* SY <-- */
        ) : Dialog

        // SY -->
        data object AutoScrollHelp : Dialog
        data object RetryAllHelp : Dialog
        data object BoostPageHelp : Dialog
        data object AiProcessing : Dialog
        class RemoteTranslationConsent(
            val destination: String,
            val prompt: RemoteAiPrompt,
            val title: dev.icerock.moko.resources.StringResource,
            val chapterName: String? = null,
        ) : Dialog {
            internal val decision = CompletableDeferred<Set<RemoteAiContext>?>()
        }
        data class AiInsight(val title: String, val content: String) : Dialog
        data object TranslationLanguageSelect : Dialog
        data class SeriesGlossary(val mangaId: Long, val glossary: TranslationGlossary) : Dialog
        data class BatchTranslation(
            val processedPages: Int,
            val totalPages: Int,
            val translatedCount: Int,
            val requiresConsent: Boolean,
            val engineLabel: String = "",
            val cachedPages: Int = 0,
            val fallbackPages: Int = 0,
            val failedPages: Int = 0,
            val chapterId: Long = 0L,
            val chapterName: String = "",
            val background: Boolean = false,
        ) : Dialog
        data object TranslationOptions : Dialog
        data object BubbleInspector : Dialog
        data class AreaOcr(val page: ReaderPage, val bitmap: android.graphics.Bitmap, val viewport: Boolean = false) : Dialog
        data class AreaTranslationResult(
            val originalText: String,
            val translatedText: String,
            val targetLanguage: String,
            val cacheKey: String,
            val page: ReaderPage,
            val bitmap: android.graphics.Bitmap,
            val viewport: Boolean,
            val sourceIdentity: String?,
            val areaBlocks: List<TranslatedBlock>,
            val partial: Boolean = false,
        ) : Dialog
        // SY <--
    }

    sealed interface Event {
        data object ReloadViewerChapters : Event
        data object PageChanged : Event
        data class SetOrientation(val orientation: Int) : Event
        data class SetCoverResult(val result: SetAsCoverResult) : Event
        data class PanelsDetected(val page: ReaderPage, val panels: List<android.graphics.RectF>) : Event

        data class SavedImage(val result: SaveImageResult) : Event
        data class ShareImage(
            val uri: Uri,
            val page: ReaderPage/* SY --> */,
            val secondPage: ReaderPage? = null, /* SY <-- */
        ) : Event
        data class CopyImage(val uri: Uri) : Event
        data class ShowSnackbar(val stringRes: StringResource, val args: List<Any> = emptyList()) : Event
    }
}
