package com.shinku.reader.data.diagnostics

import android.content.Context
import android.os.Build
import androidx.work.WorkInfo
import androidx.work.WorkQuery
import com.shinku.reader.BuildConfig
import com.shinku.reader.core.common.i18n.stringResource
import com.shinku.reader.core.common.util.lang.withIOContext
import com.shinku.reader.domain.diagnostics.AppDiagnosticsReport
import com.shinku.reader.domain.diagnostics.DiagnosticCheckResult
import com.shinku.reader.domain.diagnostics.DiagnosticCheckStatus
import com.shinku.reader.domain.diagnostics.DiagnosticRedactor
import com.shinku.reader.domain.diagnostics.DiagnosticSectionId
import com.shinku.reader.domain.diagnostics.RepositoryHealthCheck
import com.shinku.reader.domain.extensionrepo.interactor.GetExtensionRepo
import com.shinku.reader.domain.source.interactor.GetSourceHealth
import com.shinku.reader.domain.source.model.DiagnosticPhase
import com.shinku.reader.domain.source.model.SourceHealthCategory
import com.shinku.reader.domain.source.model.SourceHealthStatus
import com.shinku.reader.domain.source.service.SourceManager
import com.shinku.reader.exh.syDebugVersion
import com.shinku.reader.extension.ExtensionManager
import com.shinku.reader.i18n.MR
import com.shinku.reader.util.i18n.diagnosticPhaseLabel
import com.shinku.reader.util.i18n.diagnosticStatusLabel
import com.shinku.reader.util.i18n.extensionLoadFailureReasonLabel
import com.shinku.reader.util.i18n.repositoryCheckSummary
import com.shinku.reader.util.i18n.sourceHealthCategoryLabel
import com.shinku.reader.util.i18n.sourceHealthNextStep
import com.shinku.reader.util.i18n.sourceHealthStatusLabel
import com.shinku.reader.util.i18n.workerStateLabel
import com.shinku.reader.util.system.WebViewUtil
import com.shinku.reader.util.system.isConnectedToVpn
import com.shinku.reader.util.system.isConnectedToWifi
import com.shinku.reader.util.system.isOnline
import com.shinku.reader.util.system.workManager
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.NetworkPreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.guava.await
import kotlinx.serialization.json.Json
import kotlinx.serialization.protobuf.ProtoBuf
import kotlin.coroutines.coroutineContext

/**
 * Collects local, offline-safe diagnostic snapshots and runs explicit read-only repository probes on request.
 * Never includes manga/chapter titles, reading history, library contents, full repository URLs, or credentials.
 */
class AppDiagnosticsCollector(
    private val context: Context,
    private val extensionManager: ExtensionManager,
    private val sourceManager: SourceManager,
    private val getSourceHealth: GetSourceHealth,
    private val getExtensionRepo: GetExtensionRepo,
    private val networkHelper: NetworkHelper,
    private val networkPreferences: NetworkPreferences,
    private val diagnosticsStore: DiagnosticsStore,
    private val protoBuf: ProtoBuf,
    private val json: Json,
) {

    suspend fun collectLocalReport(
        correlationId: String = diagnosticsStore.newCorrelationId(),
    ): AppDiagnosticsReport = withIOContext {
        val now = System.currentTimeMillis()
        val recentEvents = diagnosticsStore.recentEvents.value
        val checks = listOf(
            collectEnvironmentCheck(now, correlationId),
            collectWebViewCheck(now, correlationId),
            collectNetworkCheck(now, correlationId),
            collectWorkManagerCheck(now, correlationId),
            collectRepositoriesCheck(now, correlationId),
            collectExtensionLoadingCheck(now, correlationId),
            collectSourceHealthCheck(now, correlationId),
            collectRecentErrorsCheck(now, correlationId, recentEvents.count { it.category != SourceHealthCategory.HEALTHY }),
        )
        AppDiagnosticsReport(
            correlationId = correlationId,
            generatedAt = now,
            checks = checks,
            recentEvents = recentEvents.take(25),
        )
    }

    suspend fun probeRepositories(
        correlationId: String = diagnosticsStore.newCorrelationId(),
    ): List<RepositoryHealthCheck> = withIOContext {
        val repos = getExtensionRepo.getAll()
        repos.map { repo ->
            coroutineContext.ensureActive()
            val result = SourceHealthProber.probeExtensionRepo(
                client = networkHelper.nonCloudflareClient,
                repo = repo,
                protoBuf = protoBuf,
                json = json,
                isNetworkAvailable = context::isOnline,
                correlationId = correlationId,
            )
            diagnosticsStore.recordRepoCheck(repo.baseUrl, result)
            result
        }
    }

    private fun collectEnvironmentCheck(now: Long, correlationId: String): DiagnosticCheckResult {
        val evidence = listOf(
            context.stringResource(
                MR.strings.shinku_diag_evd_app,
                BuildConfig.VERSION_NAME,
                BuildConfig.VERSION_CODE,
                BuildConfig.FLAVOR,
                BuildConfig.COMMIT_SHA,
                syDebugVersion,
            ),
            context.stringResource(MR.strings.shinku_diag_evd_android, Build.VERSION.RELEASE, Build.VERSION.SDK_INT),
            context.stringResource(
                MR.strings.shinku_diag_evd_device,
                Build.MANUFACTURER,
                Build.MODEL,
                Build.DEVICE,
            ),
        )
        return DiagnosticCheckResult(
            id = DiagnosticSectionId.APP_ENVIRONMENT,
            title = DiagnosticSectionId.APP_ENVIRONMENT.title,
            status = DiagnosticCheckStatus.OK,
            timestamp = now,
            correlationId = correlationId,
            phase = DiagnosticPhase.COMPLETED,
            summary = context.stringResource(
                MR.strings.shinku_diag_summary_env,
                BuildConfig.VERSION_NAME,
                Build.VERSION.RELEASE,
                Build.VERSION.SDK_INT,
            ),
            evidence = evidence,
        )
    }

    private fun collectWebViewCheck(now: Long, correlationId: String): DiagnosticCheckResult {
        val supported = runCatching { WebViewUtil.supportsWebView(context) }.getOrDefault(false)
        val version = runCatching { WebViewUtil.getVersion(context) }.getOrNull()
            ?: context.stringResource(MR.strings.shinku_diag_unknown_value)
        val majorVersion = Regex("""(\d+)\.""").find(version)?.groupValues?.getOrNull(1)?.toIntOrNull()

        val (status, summary, nextStep) = when {
            !supported -> Triple(
                DiagnosticCheckStatus.FAILED,
                context.stringResource(MR.strings.shinku_diag_webview_unavailable, version),
                context.stringResource(MR.strings.shinku_diag_webview_install_hint),
            )
            majorVersion != null && majorVersion < WebViewUtil.MINIMUM_WEBVIEW_VERSION -> Triple(
                DiagnosticCheckStatus.WARNING,
                context.stringResource(
                    MR.strings.shinku_diag_webview_outdated,
                    version,
                    WebViewUtil.MINIMUM_WEBVIEW_VERSION,
                ),
                context.stringResource(MR.strings.shinku_diag_webview_update_hint),
            )
            else -> Triple(
                DiagnosticCheckStatus.OK,
                context.stringResource(MR.strings.shinku_diag_webview_available, version),
                null,
            )
        }
        return DiagnosticCheckResult(
            id = DiagnosticSectionId.WEBVIEW_RUNTIME,
            title = DiagnosticSectionId.WEBVIEW_RUNTIME.title,
            status = status,
            timestamp = now,
            correlationId = correlationId,
            phase = DiagnosticPhase.COMPLETED,
            summary = summary,
            evidence = listOf(
                context.stringResource(MR.strings.shinku_diag_evd_supported, supported),
                context.stringResource(MR.strings.shinku_diag_evd_version, version),
            ),
            nextStep = nextStep,
        )
    }

    private fun collectNetworkCheck(now: Long, correlationId: String): DiagnosticCheckResult {
        val isOnline = runCatching { context.isOnline() }.getOrDefault(false)
        val isWifi = runCatching { context.isConnectedToWifi() }.getOrDefault(false)
        val isVpn = runCatching { context.isConnectedToVpn() }.getOrDefault(false)
        val dohId = runCatching { networkPreferences.dohProvider().get() }.getOrDefault(-1)

        val evidence = listOf(
            context.stringResource(MR.strings.shinku_diag_evd_online, isOnline),
            context.stringResource(MR.strings.shinku_diag_evd_wifi_vpn, isWifi, isVpn),
            if (dohId >= 0) {
                context.stringResource(MR.strings.shinku_diag_evd_doh_on, dohId)
            } else {
                context.stringResource(MR.strings.shinku_diag_evd_doh_off)
            },
        )
        return DiagnosticCheckResult(
            id = DiagnosticSectionId.NETWORK_CONNECTIVITY,
            title = DiagnosticSectionId.NETWORK_CONNECTIVITY.title,
            status = if (isOnline) DiagnosticCheckStatus.OK else DiagnosticCheckStatus.WARNING,
            timestamp = now,
            correlationId = correlationId,
            phase = DiagnosticPhase.COMPLETED,
            summary = if (isOnline) {
                context.stringResource(MR.strings.shinku_diag_network_active)
            } else {
                context.stringResource(MR.strings.shinku_diag_device_offline)
            },
            evidence = evidence,
            nextStep = if (isOnline) {
                null
            } else {
                context.stringResource(MR.strings.shinku_diag_connect_network_hint)
            },
        )
    }

    private suspend fun collectWorkManagerCheck(now: Long, correlationId: String): DiagnosticCheckResult {
        return try {
            val workInfos = context.workManager
                .getWorkInfos(
                    WorkQuery.fromStates(
                        WorkInfo.State.ENQUEUED,
                        WorkInfo.State.RUNNING,
                        WorkInfo.State.BLOCKED,
                        WorkInfo.State.FAILED,
                    ),
                )
                .await()

            val running = workInfos.count { it.state == WorkInfo.State.RUNNING }
            val queued = workInfos.count { it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.BLOCKED }
            val failed = workInfos.count { it.state == WorkInfo.State.FAILED }
            val liveScan = diagnosticsStore.liveScanState.value

            val evidence = buildList {
                add(context.stringResource(MR.strings.shinku_diag_evd_workers, running, queued, failed))
                if (liveScan.isRunning) {
                    add(
                        context.stringResource(
                            MR.strings.shinku_diag_evd_active_scan,
                            liveScan.correlationId.orEmpty(),
                            liveScan.completedCount,
                            liveScan.totalCount,
                            context.diagnosticPhaseLabel(liveScan.currentPhase),
                        ),
                    )
                }
                workInfos.filter { it.state == WorkInfo.State.RUNNING || it.state == WorkInfo.State.FAILED }
                    .take(5)
                    .forEach { info ->
                        val tagLabel = info.tags.firstOrNull { !it.contains('.') }
                            ?: info.tags.firstOrNull()
                            ?: context.stringResource(MR.strings.shinku_diag_worker_fallback)
                        add(
                            context.stringResource(
                                MR.strings.shinku_diag_evd_worker,
                                tagLabel,
                                context.workerStateLabel(info.state.name),
                                info.runAttemptCount + 1,
                            ),
                        )
                    }
            }

            DiagnosticCheckResult(
                id = DiagnosticSectionId.WORK_MANAGER,
                title = DiagnosticSectionId.WORK_MANAGER.title,
                status = if (failed > 0) DiagnosticCheckStatus.WARNING else DiagnosticCheckStatus.OK,
                timestamp = now,
                correlationId = correlationId,
                phase = DiagnosticPhase.COMPLETED,
                summary = context.stringResource(MR.strings.shinku_diag_summary_workers, running, queued, failed),
                evidence = evidence,
                nextStep = if (failed > 0) {
                    context.stringResource(MR.strings.shinku_diag_worker_failed_hint)
                } else {
                    null
                },
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            DiagnosticCheckResult(
                id = DiagnosticSectionId.WORK_MANAGER,
                title = DiagnosticSectionId.WORK_MANAGER.title,
                status = DiagnosticCheckStatus.NOT_CHECKED,
                timestamp = now,
                correlationId = correlationId,
                phase = DiagnosticPhase.IDLE,
                summary = context.stringResource(MR.strings.shinku_diag_workmanager_unavailable),
            )
        }
    }

    private suspend fun collectRepositoriesCheck(now: Long, correlationId: String): DiagnosticCheckResult {
        val repos = getExtensionRepo.getAll()
        if (repos.isEmpty()) {
            return DiagnosticCheckResult(
                id = DiagnosticSectionId.EXTENSION_REPOS,
                title = DiagnosticSectionId.EXTENSION_REPOS.title,
                status = DiagnosticCheckStatus.NOT_CHECKED,
                timestamp = now,
                correlationId = correlationId,
                phase = DiagnosticPhase.REPOSITORY_FETCH,
                summary = context.stringResource(MR.strings.shinku_diag_no_repos),
                nextStep = context.stringResource(MR.strings.shinku_diag_add_repo_hint),
            )
        }

        val recorded = diagnosticsStore.repoHealthChecks.value
        val checks = repos.map { repo ->
            recorded[repo.baseUrl] ?: RepositoryHealthCheck(
                repoName = repo.shortName?.takeIf { it.isNotBlank() }
                    ?: repo.name.ifBlank { context.stringResource(MR.strings.shinku_diag_repo_fallback) },
                repoHost = DiagnosticRedactor.redactRepoUrl(repo.baseUrl),
                status = DiagnosticCheckStatus.NOT_CHECKED,
                category = SourceHealthCategory.UNKNOWN,
                checkedAt = 0L,
                phase = DiagnosticPhase.IDLE,
                summary = context.stringResource(MR.strings.shinku_health_not_checked_yet),
            )
        }

        val failedCount = checks.count { it.status == DiagnosticCheckStatus.FAILED }
        val warningCount = checks.count { it.status == DiagnosticCheckStatus.WARNING }
        val uncheckedCount = checks.count { it.status == DiagnosticCheckStatus.NOT_CHECKED }

        val status = when {
            failedCount > 0 -> DiagnosticCheckStatus.FAILED
            warningCount > 0 -> DiagnosticCheckStatus.WARNING
            uncheckedCount == checks.size -> DiagnosticCheckStatus.NOT_CHECKED
            uncheckedCount > 0 -> DiagnosticCheckStatus.WARNING
            else -> DiagnosticCheckStatus.OK
        }

        val evidence = checks.map { check ->
            val codePart = check.statusCode?.let {
                context.stringResource(MR.strings.shinku_diag_evd_http_code, it)
            }.orEmpty()
            context.stringResource(
                MR.strings.shinku_diag_evd_repo,
                check.repoName,
                check.repoHost,
                context.diagnosticStatusLabel(check.status),
                codePart,
                context.repositoryCheckSummary(check),
            )
        }

        val summary = when (status) {
            DiagnosticCheckStatus.OK -> context.stringResource(MR.strings.shinku_diag_repos_all_ok, checks.size)
            DiagnosticCheckStatus.NOT_CHECKED ->
                context.stringResource(MR.strings.shinku_diag_repos_unchecked, checks.size)
            DiagnosticCheckStatus.WARNING ->
                context.stringResource(MR.strings.shinku_diag_repos_warning, checks.size, warningCount, uncheckedCount)
            DiagnosticCheckStatus.FAILED ->
                context.stringResource(MR.strings.shinku_diag_repos_failed, checks.size, failedCount)
        }

        val problemCheck = checks.firstOrNull {
            it.status == DiagnosticCheckStatus.FAILED || it.status == DiagnosticCheckStatus.WARNING
        }
        val nextStep = problemCheck?.let {
            context.sourceHealthNextStep(it.category, 1, it.statusCode)
        } ?: if (uncheckedCount > 0) {
            context.stringResource(MR.strings.shinku_diag_check_repos_hint)
        } else {
            null
        }

        return DiagnosticCheckResult(
            id = DiagnosticSectionId.EXTENSION_REPOS,
            title = DiagnosticSectionId.EXTENSION_REPOS.title,
            status = status,
            timestamp = now,
            correlationId = correlationId,
            phase = DiagnosticPhase.REPOSITORY_FETCH,
            summary = summary,
            evidence = evidence,
            nextStep = nextStep,
        )
    }

    private suspend fun collectExtensionLoadingCheck(now: Long, correlationId: String): DiagnosticCheckResult {
        val installed = extensionManager.installedExtensionsFlow.first()
        val untrusted = extensionManager.untrustedExtensionsFlow.first()
        val failed = extensionManager.failedExtensionsFlow.value
        val obsoleteCount = installed.count { it.isObsolete }
        val updatesCount = installed.count { it.hasUpdate }

        val status = when {
            failed.isNotEmpty() -> DiagnosticCheckStatus.FAILED
            untrusted.isNotEmpty() || obsoleteCount > 0 -> DiagnosticCheckStatus.WARNING
            else -> DiagnosticCheckStatus.OK
        }

        val evidence = buildList {
            add(context.stringResource(MR.strings.shinku_diag_evd_loaded, installed.size, updatesCount, obsoleteCount))
            add(context.stringResource(MR.strings.shinku_diag_evd_untrusted_counts, untrusted.size, failed.size))
            failed.take(8).forEach { issue ->
                val detailPart = issue.detail?.takeIf { it.isNotBlank() }?.let { " — $it" }.orEmpty()
                add(
                    context.stringResource(
                        MR.strings.shinku_diag_evd_load_failed,
                        issue.name,
                        context.extensionLoadFailureReasonLabel(issue.reason),
                        detailPart,
                    ),
                )
            }
            untrusted.take(5).forEach { ext ->
                add(context.stringResource(MR.strings.shinku_diag_evd_untrusted_ext, ext.name, ext.versionName))
            }
        }

        val summary = when {
            failed.isNotEmpty() ->
                context.stringResource(MR.strings.shinku_diag_ext_failed_summary, failed.size, installed.size)
            untrusted.isNotEmpty() ->
                context.stringResource(MR.strings.shinku_diag_ext_untrusted_summary, untrusted.size)
            obsoleteCount > 0 ->
                context.stringResource(MR.strings.shinku_diag_ext_obsolete_summary, installed.size, obsoleteCount)
            else ->
                context.stringResource(MR.strings.shinku_diag_ext_ok_summary, installed.size)
        }

        val nextStep = when {
            failed.isNotEmpty() -> context.stringResource(MR.strings.shinku_diag_ext_failed_hint)
            untrusted.isNotEmpty() -> context.stringResource(MR.strings.shinku_diag_ext_untrusted_hint)
            else -> null
        }

        return DiagnosticCheckResult(
            id = DiagnosticSectionId.EXTENSION_LOADING,
            title = DiagnosticSectionId.EXTENSION_LOADING.title,
            status = status,
            timestamp = now,
            correlationId = correlationId,
            phase = DiagnosticPhase.EXTENSION_LOAD,
            summary = summary,
            evidence = evidence,
            nextStep = nextStep,
        )
    }

    private suspend fun collectSourceHealthCheck(now: Long, correlationId: String): DiagnosticCheckResult {
        val onlineSources = sourceManager.getOnlineSources()
        val healthMap = getSourceHealth.subscribeAll().first().associateBy { it.sourceId }
        val checkedInstalled = onlineSources.mapNotNull { source ->
            healthMap[source.id]?.takeIf { it.hasCheck }?.let { source.name to it }
        }

        if (checkedInstalled.isEmpty()) {
            return DiagnosticCheckResult(
                id = DiagnosticSectionId.SOURCE_HEALTH,
                title = DiagnosticSectionId.SOURCE_HEALTH.title,
                status = DiagnosticCheckStatus.NOT_CHECKED,
                timestamp = now,
                correlationId = correlationId,
                phase = DiagnosticPhase.SOURCE_REQUEST,
                summary = context.stringResource(MR.strings.shinku_diag_sources_none_checked, onlineSources.size),
                evidence = listOf(
                    context.stringResource(MR.strings.shinku_diag_evd_sources_installed, onlineSources.size),
                ),
                nextStep = context.stringResource(MR.strings.shinku_diag_open_source_health_hint),
            )
        }

        var healthy = 0
        var stale = 0
        var degraded = 0
        var unreachable = 0
        var suspectedDead = 0
        var unknown = 0

        val issueLines = mutableListOf<String>()
        checkedInstalled.forEach { (name, health) ->
            when (val status = health.effectiveStatus(now)) {
                SourceHealthStatus.HEALTHY -> healthy++
                SourceHealthStatus.STALE -> stale++
                SourceHealthStatus.DEGRADED -> {
                    degraded++
                    issueLines += context.stringResource(
                        MR.strings.shinku_diag_evd_source_issue,
                        name,
                        context.sourceHealthStatusLabel(status),
                        context.sourceHealthCategoryLabel(health.effectiveCategory, health.lastStatusCode),
                    )
                }
                SourceHealthStatus.UNREACHABLE -> {
                    unreachable++
                    issueLines += context.stringResource(
                        MR.strings.shinku_diag_evd_source_issue_streak,
                        name,
                        context.sourceHealthStatusLabel(status),
                        context.sourceHealthCategoryLabel(health.effectiveCategory, health.lastStatusCode),
                        health.effectiveConsecutiveFailures,
                    )
                }
                SourceHealthStatus.SUSPECTED_DEAD -> {
                    suspectedDead++
                    issueLines += context.stringResource(
                        MR.strings.shinku_diag_evd_source_issue_streak,
                        name,
                        context.sourceHealthStatusLabel(status),
                        context.sourceHealthCategoryLabel(health.effectiveCategory, health.lastStatusCode),
                        health.effectiveConsecutiveFailures,
                    )
                }
                SourceHealthStatus.UNKNOWN -> unknown++
            }
        }

        val checkStatus = when {
            suspectedDead > 0 -> DiagnosticCheckStatus.FAILED
            unreachable > 0 || degraded > 0 || stale > 0 -> DiagnosticCheckStatus.WARNING
            healthy > 0 -> DiagnosticCheckStatus.OK
            else -> DiagnosticCheckStatus.NOT_CHECKED
        }

        val evidence = buildList {
            add(context.stringResource(MR.strings.shinku_diag_evd_sources_counts, onlineSources.size, checkedInstalled.size))
            add(
                context.stringResource(
                    MR.strings.shinku_diag_evd_source_breakdown,
                    healthy,
                    degraded,
                    unreachable,
                    suspectedDead,
                    stale,
                    unknown,
                ),
            )
            addAll(issueLines.take(10))
        }

        val summary = context.stringResource(
            MR.strings.shinku_diag_sources_summary,
            healthy,
            degraded,
            unreachable,
            suspectedDead,
        )
        val nextStep = if (unreachable > 0 || degraded > 0 || suspectedDead > 0) {
            context.stringResource(MR.strings.shinku_diag_source_health_hint)
        } else if (stale > 0) {
            context.stringResource(MR.strings.shinku_diag_source_stale_hint)
        } else {
            null
        }

        return DiagnosticCheckResult(
            id = DiagnosticSectionId.SOURCE_HEALTH,
            title = DiagnosticSectionId.SOURCE_HEALTH.title,
            status = checkStatus,
            timestamp = now,
            correlationId = correlationId,
            phase = DiagnosticPhase.SOURCE_REQUEST,
            summary = summary,
            evidence = evidence,
            nextStep = nextStep,
        )
    }

    private fun collectRecentErrorsCheck(now: Long, correlationId: String, errorCount: Int): DiagnosticCheckResult {
        return DiagnosticCheckResult(
            id = DiagnosticSectionId.RECENT_ERRORS,
            title = DiagnosticSectionId.RECENT_ERRORS.title,
            status = if (errorCount == 0) DiagnosticCheckStatus.OK else DiagnosticCheckStatus.WARNING,
            timestamp = now,
            correlationId = correlationId,
            phase = DiagnosticPhase.COMPLETED,
            summary = context.stringResource(MR.strings.shinku_diag_recent_errors_summary, errorCount),
        )
    }
}
