package com.shinku.reader.ui.stats

import androidx.compose.ui.util.fastDistinctBy
import androidx.compose.ui.util.fastFilter
import cafe.adriel.voyager.core.model.StateScreenModel
import cafe.adriel.voyager.core.model.screenModelScope
import com.shinku.reader.core.common.i18n.stringResource
import com.shinku.reader.core.util.fastCountNot
import com.shinku.reader.data.download.DownloadManager
import com.shinku.reader.data.track.TrackerManager
import com.shinku.reader.domain.history.interactor.GetTotalReadDuration
import com.shinku.reader.domain.library.model.LibraryManga
import com.shinku.reader.domain.library.service.LibraryPreferences
import com.shinku.reader.domain.library.service.LibraryPreferences.Companion.MANGA_HAS_UNREAD
import com.shinku.reader.domain.library.service.LibraryPreferences.Companion.MANGA_NON_COMPLETED
import com.shinku.reader.domain.library.service.LibraryPreferences.Companion.MANGA_NON_READ
import com.shinku.reader.domain.manga.interactor.GetLibraryManga
import com.shinku.reader.domain.manga.interactor.GetReadMangaNotInLibraryView
import com.shinku.reader.domain.track.interactor.GetTracksPerManga
import com.shinku.reader.domain.track.model.Track
import com.shinku.reader.i18n.MR
import com.shinku.reader.presentation.more.stats.StatsScreenState
import com.shinku.reader.presentation.more.stats.data.StatsData
import eu.kanade.tachiyomi.source.local.isLocal
import eu.kanade.tachiyomi.source.model.SManga
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import uy.kohesive.injekt.api.get
import kotlin.time.DurationUnit
import kotlin.time.toDuration

class StatsScreenModel(
    private val downloadManager: DownloadManager,
    private val getLibraryManga: GetLibraryManga,
    private val getTotalReadDuration: GetTotalReadDuration,
    private val getTracksPerManga: GetTracksPerManga,
    private val preferences: LibraryPreferences,
    private val trackerManager: TrackerManager,
    // SY -->
    private val getReadMangaNotInLibraryView: GetReadMangaNotInLibraryView,
    private val getReadingStats: com.shinku.reader.domain.history.interactor.GetReadingStats,
    // SY <--
) : StateScreenModel<StatsScreenState>(StatsScreenState.Loading) {

    private val loggedInTrackers by lazy { trackerManager.loggedInTrackers() }
    private val shinkuPreferences: com.shinku.reader.exh.source.ShinKuPreferences by lazy {
        uy.kohesive.injekt.Injekt.get()
    }

    // SY -->
    private val _allRead = MutableStateFlow(false)
    val allRead = _allRead.asStateFlow()
    private val _refreshTrigger = MutableStateFlow(0)
    // SY <--

    init {
        // SY -->
        val statsRequests = combine(_allRead, _refreshTrigger) { allRead, _ -> allRead }
        statsRequests.onEach { allRead ->
            if (mutableState.value !is StatsScreenState.Success) {
                mutableState.update { StatsScreenState.Loading }
            }
            val nextState = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                val libraryManga = getLibraryManga.await() + if (allRead) {
                    getReadMangaNotInLibraryView.await()
                } else {
                    emptyList()
                }
                // SY <--

                val distinctLibraryManga = libraryManga.fastDistinctBy { it.id }

                val mangaTrackMap = getMangaTrackMap(distinctLibraryManga)
                val scoredMangaTrackerMap = getScoredMangaTrackMap(mangaTrackMap)

                val meanScore = getTrackMeanScore(scoredMangaTrackerMap)

                val overviewStatData = StatsData.Overview(
                    libraryMangaCount = distinctLibraryManga.size,
                    completedMangaCount = distinctLibraryManga.count {
                        (it.manga.status.toInt() == SManga.COMPLETED || it.manga.status.toInt() == SManga.PUBLISHING_FINISHED) && it.unreadCount == 0L
                    },
                    totalReadDuration = getTotalReadDuration.await(),
                )

                val titlesStatData = StatsData.Titles(
                    globalUpdateItemCount = getGlobalUpdateItemCount(libraryManga),
                    startedMangaCount = distinctLibraryManga.count { it.hasStarted },
                    localMangaCount = distinctLibraryManga.count { it.manga.isLocal() },
                )

                val chaptersStatData = StatsData.Chapters(
                    totalChapterCount = distinctLibraryManga.sumOf { it.totalChapters }.toInt(),
                    readChapterCount = distinctLibraryManga.sumOf { it.readCount }.toInt(),
                    downloadCount = downloadManager.getDownloadCount(),
                )

                val trackersStatData = StatsData.Trackers(
                    trackedTitleCount = mangaTrackMap.count { it.value.isNotEmpty() },
                    meanScore = meanScore,
                    trackerCount = loggedInTrackers.size,
                )

                // SY -->
                val readingStats = getReadingStats.await(
                    libraryMangaCount = overviewStatData.libraryMangaCount,
                    completedMangaCount = overviewStatData.completedMangaCount,
                    trackedTitleCount = trackersStatData.trackedTitleCount,
                    trackerCount = trackersStatData.trackerCount,
                    readChapterCount = chaptersStatData.readChapterCount,
                    dailyCheckInDate = shinkuPreferences.lastDailyCheckInDate().get(),
                    dailyCheckInDates = shinkuPreferences.dailyCheckInDates().get(),
                )
                val streaksStatData = StatsData.Streaks(
                    currentStreak = readingStats.currentStreak,
                    longestStreak = readingStats.longestStreak,
                )
                val genresStatData = StatsData.Genres(
                    topGenres = readingStats.bestGenres,
                )
                val authorsStatData = StatsData.Authors(
                    topAuthors = readingStats.bestAuthors,
                )
                val timeStatData = StatsData.TimeStats(
                    timeOfDayHistory = readingStats.timeOfDayHistory,
                    dailyHistory = readingStats.dailyHistory,
                )
                val velocityStatData = StatsData.VelocityStats(
                    averageVelocity = readingStats.averageVelocity,
                    dailyVelocity = readingStats.dailyVelocity,
                )
                val milestonesStatData = StatsData.Milestones(
                    badges = readingStats.badges,
                    levelInfo = readingStats.levelInfo,
                )
                // SY <--

                StatsScreenState.Success(
                    overview = overviewStatData,
                    titles = titlesStatData,
                    chapters = chaptersStatData,
                    trackers = trackersStatData,
                    // SY -->
                    streaks = streaksStatData,
                    genres = genresStatData,
                    authors = authorsStatData,
                    timeStats = timeStatData,
                    velocity = velocityStatData,
                    milestones = milestonesStatData,
                    // SY <--
                )
            }
            mutableState.update { nextState }
            // SY -->
        }.launchIn(screenModelScope)
        // SY <--
    }

    private fun getGlobalUpdateItemCount(libraryManga: List<LibraryManga>): Int {
        val includedCategories = preferences.updateCategories().get().map { it.toLong() }.toSet()
        val excludedCategories = preferences.updateCategoriesExclude().get().map { it.toLong() }.toSet()
        val updateRestrictions = preferences.autoUpdateMangaRestrictions().get()

        return libraryManga.filter {
            val included = includedCategories.isEmpty() || it.categories.intersect(includedCategories).isNotEmpty()
            val excluded = it.categories.intersect(excludedCategories).isNotEmpty()
            included && !excluded
        }
            .fastCountNot {
                (
                    MANGA_NON_COMPLETED in updateRestrictions && (
                        it.manga.status.toInt() == SManga.COMPLETED ||
                            it.manga.status.toInt() == SManga.PUBLISHING_FINISHED ||
                            it.manga.status.toInt() == SManga.CANCELLED
                        )
                    ) ||
                    (MANGA_HAS_UNREAD in updateRestrictions && it.unreadCount != 0L) ||
                    (MANGA_NON_READ in updateRestrictions && it.totalChapters > 0 && !it.hasStarted)
            }
    }

    private suspend fun getMangaTrackMap(libraryManga: List<LibraryManga>): Map<Long, List<Track>> {
        val loggedInTrackerIds = loggedInTrackers.map { it.id }.toHashSet()
        if (loggedInTrackerIds.isEmpty()) return emptyMap()

        val tracksPerManga = getTracksPerManga.await()
        return libraryManga.associate { manga ->
            val tracks = tracksPerManga[manga.id].orEmpty()
                .fastFilter { it.trackerId in loggedInTrackerIds }

            manga.id to tracks
        }
    }

    private fun getScoredMangaTrackMap(mangaTrackMap: Map<Long, List<Track>>): Map<Long, List<Track>> {
        return mangaTrackMap.mapNotNull { (mangaId, tracks) ->
            val trackList = tracks.mapNotNull { track ->
                track.takeIf { it.score > 0.0 }
            }
            if (trackList.isEmpty()) return@mapNotNull null
            mangaId to trackList
        }.toMap()
    }

    private fun getTrackMeanScore(scoredMangaTrackMap: Map<Long, List<Track>>): Double {
        return scoredMangaTrackMap
            .map { (_, tracks) ->
                tracks.map(::get10PointScore).average()
            }
            .fastFilter { !it.isNaN() }
            .average()
    }

    private fun get10PointScore(track: Track): Double {
        val service = trackerManager.get(track.trackerId)!!
        return service.get10PointScore(track)
    }

    fun toggleReadManga() {
        _allRead.value = !_allRead.value
    }

    fun performDailyCheckIn() {
        val updated = com.shinku.reader.domain.history.interactor.GetReadingStats.recordCheckIn(
            shinkuPreferences.dailyCheckInDates().get(),
        )
        shinkuPreferences.dailyCheckInDates().set(updated)
        shinkuPreferences.lastDailyCheckInDate().set(
            com.shinku.reader.domain.history.interactor.GetReadingStats.todayDateKey(),
        )
        _refreshTrigger.update { it + 1 }
    }

    fun getWrappedSummary(context: android.content.Context): String {
        val state = state.value as? StatsScreenState.Success ?: return ""

        val duration = state.overview.totalReadDuration.toDuration(DurationUnit.MILLISECONDS)
        val hours = duration.inWholeHours
        val minutes = duration.inWholeMinutes % 60
        val time = if (hours > 0) {
            context.stringResource(MR.strings.shinku_duration_hours_minutes, hours, minutes)
        } else {
            context.stringResource(MR.strings.shinku_duration_minutes, minutes)
        }
        val speed = "%.2f".format(state.velocity.averageVelocity)
        return buildString {
            appendLine("📖 " + context.stringResource(MR.strings.journey_share_message))
            appendLine()
            appendLine("⏱ " + context.stringResource(MR.strings.shinku_share_total_time, time))
            appendLine("⚡ " + context.stringResource(MR.strings.shinku_share_speed, speed))
            appendLine("📚 " + context.stringResource(MR.strings.shinku_share_library, state.overview.libraryMangaCount))
            appendLine("✅ " + context.stringResource(MR.strings.shinku_share_completed, state.overview.completedMangaCount))
            appendLine("🔥 " + context.stringResource(MR.strings.shinku_share_current_streak, state.streaks.currentStreak))
            if (state.streaks.longestStreak > state.streaks.currentStreak) {
                appendLine("🏅 " + context.stringResource(MR.strings.shinku_share_longest_streak, state.streaks.longestStreak))
            }
            appendLine("🏆 " + context.stringResource(MR.strings.shinku_share_badge_count, state.milestones.earnedBadges.size))
            appendLine()
            if (state.genres.topGenres.isNotEmpty()) {
                val genres = state.genres.topGenres.take(3).joinToString(", ")
                appendLine("🎭 " + context.stringResource(MR.strings.shinku_share_top_genres, genres))
            }
            if (state.authors.topAuthors.isNotEmpty()) {
                val authors = state.authors.topAuthors.take(3).joinToString(", ")
                appendLine("✍️ " + context.stringResource(MR.strings.shinku_share_top_authors, authors))
            }

            append("\n#ShinKuReader #Manga")
        }
    }
}
