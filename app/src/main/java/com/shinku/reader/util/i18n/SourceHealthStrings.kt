package com.shinku.reader.util.i18n

import android.content.Context
import com.shinku.reader.core.common.i18n.stringResource
import com.shinku.reader.domain.diagnostics.DiagnosticCheckStatus
import com.shinku.reader.domain.diagnostics.DiagnosticSectionId
import com.shinku.reader.domain.diagnostics.ExtensionLoadFailureReason
import com.shinku.reader.domain.diagnostics.RepositoryHealthCheck
import com.shinku.reader.domain.source.model.DiagnosticPhase
import com.shinku.reader.domain.source.model.SourceHealthCategory
import com.shinku.reader.domain.source.model.SourceHealthStatus
import com.shinku.reader.i18n.MR

private val REPO_PROTO_OK = Regex("""Protobuf index OK \((\d+) listed, (\d+) compatible\)""")
private val REPO_JSON_OK = Regex("""JSON index OK \((\d+) listed, (\d+) compatible\)""")
private val REPO_LOADED = Regex("""Repository index loaded \((\d+) extensions\)""")
private val HTTP_CLOUDFLARE = Regex("""HTTP (\d+) \(Cloudflare challenge\)""")
private val HTTP_REDIRECT = Regex("""HTTP (\d+) \(Unexpected redirect\)""")

fun Context.sourceHealthCategoryLabel(category: SourceHealthCategory, statusCode: Int? = null): String =
    when (category) {
        SourceHealthCategory.DNS_FAILURE -> stringResource(MR.strings.shinku_health_cat_dns_failure)
        SourceHealthCategory.CONNECT_TIMEOUT -> stringResource(MR.strings.shinku_health_cat_connect_timeout)
        SourceHealthCategory.READ_TIMEOUT -> stringResource(MR.strings.shinku_health_cat_read_timeout)
        SourceHealthCategory.TLS_ERROR -> stringResource(MR.strings.shinku_health_cat_tls_error)
        SourceHealthCategory.HTTP_UNAUTHORIZED ->
            stringResource(MR.strings.shinku_health_cat_http_auth, statusCode ?: 401)
        SourceHealthCategory.HTTP_FORBIDDEN ->
            stringResource(MR.strings.shinku_health_cat_http_forbidden, statusCode ?: 403)
        SourceHealthCategory.CLOUDFLARE_BLOCKED ->
            stringResource(MR.strings.shinku_health_cat_cloudflare, statusCode ?: 403)
        SourceHealthCategory.HTTP_NOT_FOUND ->
            stringResource(MR.strings.shinku_health_cat_http_not_found, statusCode ?: 404)
        SourceHealthCategory.HTTP_RATE_LIMITED -> stringResource(MR.strings.shinku_health_cat_http_rate_limit)
        SourceHealthCategory.HTTP_SERVER_ERROR ->
            stringResource(MR.strings.shinku_health_cat_http_server, statusCode ?: 500)
        SourceHealthCategory.HTTP_REDIRECT_BLOCKED ->
            stringResource(MR.strings.shinku_health_cat_http_redirect, statusCode ?: 302)
        SourceHealthCategory.REPO_INDEX_INVALID -> stringResource(MR.strings.shinku_health_cat_repo_index_invalid)
        SourceHealthCategory.EXTENSION_UNAVAILABLE -> stringResource(MR.strings.shinku_health_cat_extension_unavailable)
        SourceHealthCategory.PARSER_ERROR -> stringResource(MR.strings.shinku_health_cat_parser_error)
        SourceHealthCategory.OFFLINE -> stringResource(MR.strings.shinku_health_cat_offline)
        SourceHealthCategory.HEALTHY -> stringResource(MR.strings.shinku_health_cat_healthy)
        SourceHealthCategory.UNKNOWN -> stringResource(MR.strings.shinku_health_cat_unknown)
    }

fun Context.sourceHealthStatusLabel(status: SourceHealthStatus): String =
    when (status) {
        SourceHealthStatus.UNKNOWN -> stringResource(MR.strings.shinku_health_status_not_checked)
        SourceHealthStatus.HEALTHY -> stringResource(MR.strings.shinku_health_status_stable)
        SourceHealthStatus.STALE -> stringResource(MR.strings.shinku_health_status_stale)
        SourceHealthStatus.DEGRADED -> stringResource(MR.strings.shinku_health_status_degraded)
        SourceHealthStatus.UNREACHABLE -> stringResource(MR.strings.shinku_health_status_unreachable)
        SourceHealthStatus.SUSPECTED_DEAD -> stringResource(MR.strings.shinku_health_status_likely_dead)
    }

fun Context.sourceHealthNextStep(
    category: SourceHealthCategory,
    consecutiveFailures: Int,
    statusCode: Int? = null,
): String =
    when (category) {
        SourceHealthCategory.HEALTHY -> stringResource(MR.strings.shinku_health_next_healthy)
        SourceHealthCategory.UNKNOWN -> stringResource(MR.strings.shinku_health_next_unknown)
        SourceHealthCategory.OFFLINE -> stringResource(MR.strings.shinku_health_next_offline)
        SourceHealthCategory.DNS_FAILURE -> if (consecutiveFailures >= 3) {
            stringResource(MR.strings.shinku_health_next_dns_dead, consecutiveFailures)
        } else {
            stringResource(MR.strings.shinku_health_next_dns_retry)
        }
        SourceHealthCategory.CONNECT_TIMEOUT -> stringResource(MR.strings.shinku_health_next_connect_timeout)
        SourceHealthCategory.READ_TIMEOUT -> stringResource(MR.strings.shinku_health_next_read_timeout)
        SourceHealthCategory.TLS_ERROR -> stringResource(MR.strings.shinku_health_next_tls_error)
        SourceHealthCategory.HTTP_UNAUTHORIZED ->
            stringResource(MR.strings.shinku_health_next_http_auth, statusCode ?: 401)
        SourceHealthCategory.HTTP_FORBIDDEN ->
            stringResource(MR.strings.shinku_health_next_http_forbidden, statusCode ?: 403)
        SourceHealthCategory.CLOUDFLARE_BLOCKED -> stringResource(MR.strings.shinku_health_next_cloudflare)
        SourceHealthCategory.HTTP_NOT_FOUND -> if (consecutiveFailures >= 3) {
            stringResource(MR.strings.shinku_health_next_not_found_dead, statusCode ?: 404)
        } else {
            stringResource(MR.strings.shinku_health_next_not_found_retry, statusCode ?: 404)
        }
        SourceHealthCategory.HTTP_RATE_LIMITED -> stringResource(MR.strings.shinku_health_next_rate_limit)
        SourceHealthCategory.HTTP_SERVER_ERROR ->
            stringResource(MR.strings.shinku_health_next_server_error, statusCode ?: 500)
        SourceHealthCategory.HTTP_REDIRECT_BLOCKED ->
            stringResource(MR.strings.shinku_health_next_redirect, statusCode ?: 302)
        SourceHealthCategory.REPO_INDEX_INVALID -> stringResource(MR.strings.shinku_health_next_repo_index_invalid)
        SourceHealthCategory.EXTENSION_UNAVAILABLE -> stringResource(MR.strings.shinku_health_next_extension_unavailable)
        SourceHealthCategory.PARSER_ERROR -> stringResource(MR.strings.shinku_health_next_parser_error)
    }

fun Context.diagnosticPhaseLabel(phase: DiagnosticPhase): String =
    when (phase) {
        DiagnosticPhase.IDLE -> stringResource(MR.strings.shinku_phase_idle)
        DiagnosticPhase.REPOSITORY_FETCH -> stringResource(MR.strings.shinku_phase_repository_fetch)
        DiagnosticPhase.INDEX_PARSE -> stringResource(MR.strings.shinku_phase_index_parse)
        DiagnosticPhase.EXTENSION_LOAD -> stringResource(MR.strings.shinku_phase_extension_load)
        DiagnosticPhase.SOURCE_REQUEST -> stringResource(MR.strings.shinku_phase_source_request)
        DiagnosticPhase.DATABASE_UPDATE -> stringResource(MR.strings.shinku_phase_database_update)
        DiagnosticPhase.COMPLETED -> stringResource(MR.strings.shinku_phase_completed)
        DiagnosticPhase.CANCELLED -> stringResource(MR.strings.shinku_phase_cancelled)
        DiagnosticPhase.FAILED -> stringResource(MR.strings.shinku_phase_failed)
    }

fun Context.diagnosticSectionTitle(section: DiagnosticSectionId): String =
    when (section) {
        DiagnosticSectionId.APP_ENVIRONMENT -> stringResource(MR.strings.shinku_diag_section_app_environment)
        DiagnosticSectionId.WEBVIEW_RUNTIME -> stringResource(MR.strings.shinku_diag_section_webview_runtime)
        DiagnosticSectionId.NETWORK_CONNECTIVITY -> stringResource(MR.strings.shinku_diag_section_network_connectivity)
        DiagnosticSectionId.WORK_MANAGER -> stringResource(MR.strings.shinku_diag_section_work_manager)
        DiagnosticSectionId.EXTENSION_REPOS -> stringResource(MR.strings.shinku_diag_section_extension_repos)
        DiagnosticSectionId.EXTENSION_LOADING -> stringResource(MR.strings.shinku_diag_section_extension_loading)
        DiagnosticSectionId.SOURCE_HEALTH -> stringResource(MR.strings.shinku_diag_section_source_health)
        DiagnosticSectionId.RECENT_ERRORS -> stringResource(MR.strings.shinku_diag_section_recent_errors)
    }

fun Context.diagnosticStatusLabel(status: DiagnosticCheckStatus): String =
    when (status) {
        DiagnosticCheckStatus.OK -> stringResource(MR.strings.shinku_diag_status_ok)
        DiagnosticCheckStatus.WARNING -> stringResource(MR.strings.shinku_diag_status_warning)
        DiagnosticCheckStatus.FAILED -> stringResource(MR.strings.shinku_diag_status_failed)
        DiagnosticCheckStatus.NOT_CHECKED -> stringResource(MR.strings.shinku_diag_status_not_checked)
    }

fun Context.extensionLoadFailureReasonLabel(reason: ExtensionLoadFailureReason): String =
    when (reason) {
        ExtensionLoadFailureReason.MISSING_VERSION -> stringResource(MR.strings.shinku_diag_reason_missing_version)
        ExtensionLoadFailureReason.INCOMPATIBLE_LIB -> stringResource(MR.strings.shinku_diag_reason_incompatible_lib)
        ExtensionLoadFailureReason.UNSIGNED -> stringResource(MR.strings.shinku_diag_reason_unsigned)
        ExtensionLoadFailureReason.UNTRUSTED -> stringResource(MR.strings.shinku_diag_reason_untrusted)
        ExtensionLoadFailureReason.NSFW_DISABLED -> stringResource(MR.strings.shinku_diag_reason_nsfw_disabled)
        ExtensionLoadFailureReason.CLASSLOADER_ERROR -> stringResource(MR.strings.shinku_diag_reason_classloader_error)
        ExtensionLoadFailureReason.INSTANTIATION_ERROR ->
            stringResource(MR.strings.shinku_diag_reason_instantiation_error)
        ExtensionLoadFailureReason.MISSING_PACKAGE -> stringResource(MR.strings.shinku_diag_reason_missing_package)
        ExtensionLoadFailureReason.UNKNOWN -> stringResource(MR.strings.shinku_diag_reason_unknown)
    }

fun Context.workerStateLabel(stateName: String): String =
    when (stateName) {
        "RUNNING" -> stringResource(MR.strings.shinku_diag_worker_state_running)
        "ENQUEUED" -> stringResource(MR.strings.shinku_diag_worker_state_enqueued)
        "BLOCKED" -> stringResource(MR.strings.shinku_diag_worker_state_blocked)
        "FAILED" -> stringResource(MR.strings.shinku_diag_worker_state_failed)
        "SUCCEEDED" -> stringResource(MR.strings.shinku_diag_worker_state_succeeded)
        "CANCELLED" -> stringResource(MR.strings.shinku_phase_cancelled)
        else -> stateName
    }

fun Context.repositoryCheckSummary(check: RepositoryHealthCheck): String {
    val summary = check.summary
    REPO_PROTO_OK.matchEntire(summary)?.let { match ->
        return stringResource(
            MR.strings.shinku_health_repo_proto_ok,
            match.groupValues[1].toInt(),
            match.groupValues[2].toInt(),
        )
    }
    REPO_JSON_OK.matchEntire(summary)?.let { match ->
        return stringResource(
            MR.strings.shinku_health_repo_json_ok,
            match.groupValues[1].toInt(),
            match.groupValues[2].toInt(),
        )
    }
    REPO_LOADED.matchEntire(summary)?.let { match ->
        return stringResource(MR.strings.shinku_health_repo_loaded_format, match.groupValues[1].toInt())
    }
    return when (summary) {
        "Not checked yet" -> stringResource(MR.strings.shinku_health_not_checked_yet)
        "Device offline; repository index was not checked" ->
            stringResource(MR.strings.shinku_health_repo_offline_not_checked)
        "Index exceeds the 16 MiB diagnostic limit" ->
            stringResource(MR.strings.shinku_health_repo_index_too_large)
        "Timed out" -> stringResource(MR.strings.shinku_health_timeout)
        "Device appears offline" -> stringResource(MR.strings.shinku_health_cat_offline)
        else -> when {
            check.category == SourceHealthCategory.HEALTHY -> summary
            check.category == SourceHealthCategory.UNKNOWN && summary.isNotBlank() -> summary
            else -> sourceHealthCategoryLabel(check.category, check.statusCode)
        }
    }
}

fun Context.localizedSourceError(raw: String?): String? {
    if (raw.isNullOrBlank()) return raw
    return when (raw) {
        "Source has no configured base URL" -> stringResource(MR.strings.shinku_source_no_base_url)
        "Device appears offline" -> stringResource(MR.strings.shinku_health_cat_offline)
        "Timed out" -> stringResource(MR.strings.shinku_health_timeout)
        else -> {
            HTTP_CLOUDFLARE.matchEntire(raw)?.let {
                return stringResource(
                    MR.strings.shinku_health_cloudflare_challenge,
                    it.groupValues[1].toInt(),
                )
            }
            HTTP_REDIRECT.matchEntire(raw)?.let {
                return stringResource(
                    MR.strings.shinku_health_unexpected_redirect,
                    it.groupValues[1].toInt(),
                )
            }
            raw
        }
    }
}
