package com.shinku.reader.presentation.more.sourcehealth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.StarHalf
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.shinku.reader.domain.source.model.HealthProbeType
import com.shinku.reader.domain.source.model.SourceHealth
import com.shinku.reader.domain.source.model.SourceHealthCategory
import com.shinku.reader.domain.source.model.SourceHealthStatus
import com.shinku.reader.i18n.MR
import com.shinku.reader.presentation.core.components.Pill
import com.shinku.reader.presentation.core.i18n.stringResource
import com.shinku.reader.presentation.core.theme.active
import com.shinku.reader.presentation.core.theme.statusDegraded
import com.shinku.reader.presentation.core.theme.statusExcellent
import com.shinku.reader.presentation.core.theme.statusGood
import com.shinku.reader.presentation.core.theme.statusWarning
import com.shinku.reader.presentation.util.relativeTimeSpanString
import com.shinku.reader.util.i18n.sourceHealthCategoryLabel

@Composable
internal fun ExtensionDimensionPill(status: ExtensionDimensionStatus) {
    val (label, container, content) = when (status) {
        ExtensionDimensionStatus.LOADED -> Triple(stringResource(MR.strings.shinku_ext_dim_loaded), MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurfaceVariant)
        ExtensionDimensionStatus.UPDATE_AVAILABLE -> Triple(stringResource(MR.strings.shinku_ext_dim_update_ready), MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer)
        ExtensionDimensionStatus.OBSOLETE -> Triple(stringResource(MR.strings.shinku_ext_dim_obsolete), MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer)
        ExtensionDimensionStatus.UNTRUSTED -> Triple(stringResource(MR.strings.shinku_ext_dim_untrusted), MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer)
        ExtensionDimensionStatus.LOAD_FAILED -> Triple(stringResource(MR.strings.shinku_ext_dim_load_failed), MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer)
        ExtensionDimensionStatus.NOT_INSTALLED -> Triple(stringResource(MR.strings.shinku_ext_dim_not_installed), MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurfaceVariant)
        ExtensionDimensionStatus.UNKNOWN -> Triple(stringResource(MR.strings.shinku_ext_dim_unknown), MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Pill(text = label, color = container, contentColor = content, style = MaterialTheme.typography.labelSmall)
}

@Composable
internal fun statusPresentation(status: SourceHealthStatus, health: SourceHealth?): Pair<String, Color> {
    return when (status) {
        SourceHealthStatus.UNKNOWN -> stringResource(MR.strings.shinku_health_status_not_checked) to MaterialTheme.colorScheme.outline
        SourceHealthStatus.HEALTHY -> if ((health?.performanceScore ?: 0) >= 95) {
            stringResource(MR.strings.shinku_health_status_excellent) to MaterialTheme.colorScheme.statusExcellent
        } else {
            stringResource(MR.strings.shinku_health_status_stable) to MaterialTheme.colorScheme.statusGood
        }
        SourceHealthStatus.STALE -> stringResource(MR.strings.shinku_health_status_stale) to MaterialTheme.colorScheme.statusWarning
        SourceHealthStatus.DEGRADED -> stringResource(MR.strings.shinku_health_status_degraded) to MaterialTheme.colorScheme.statusWarning
        SourceHealthStatus.UNREACHABLE -> stringResource(MR.strings.shinku_health_status_unreachable) to MaterialTheme.colorScheme.statusDegraded
        SourceHealthStatus.SUSPECTED_DEAD -> stringResource(MR.strings.shinku_health_status_likely_dead) to MaterialTheme.colorScheme.error
    }
}

@Composable
internal fun buildLastCheckLine(health: SourceHealth?, hasCheck: Boolean): String {
    if (health == null || !hasCheck) return stringResource(MR.strings.shinku_health_not_checked_yet)
    val checkedAt = health.effectiveLastChecked
    val whenStr = if (checkedAt > 0L) relativeTimeSpanString(checkedAt) else stringResource(MR.strings.shinku_health_unknown_time)
    val staleSuffix = if (health.isStale()) stringResource(MR.strings.shinku_health_stale_suffix) else ""
    return when {
        health.effectiveCategory == SourceHealthCategory.OFFLINE ->
            stringResource(MR.strings.shinku_health_offline_probe, whenStr)
        health.isFailingNow ->
            stringResource(MR.strings.shinku_health_last_failed, whenStr, staleSuffix)
        else -> {
            val latencyStr = if (health.avgLatency > 0L) {
                stringResource(MR.strings.shinku_health_latency_format, health.avgLatency)
            } else {
                ""
            }
            stringResource(MR.strings.shinku_health_last_succeeded, whenStr, latencyStr, staleSuffix)
        }
    }
}

@Composable
internal fun categoryLabel(category: SourceHealthCategory, statusCode: Int?): String {
    return LocalContext.current.sourceHealthCategoryLabel(category, statusCode)
}

@Composable
internal fun probeTypeLabel(type: HealthProbeType): String {
    return stringResource(
        when (type) {
            HealthProbeType.BASE_URL_GET -> MR.strings.shinku_probe_base_url
            HealthProbeType.REPO_INDEX_FETCH -> MR.strings.shinku_probe_repo_index
            HealthProbeType.EXTENSION_LOAD -> MR.strings.shinku_probe_extension_load
            HealthProbeType.SOURCE_OPERATION -> MR.strings.shinku_probe_source_operation
            HealthProbeType.UNKNOWN -> MR.strings.shinku_probe_unknown
        },
    )
}

@Composable
internal fun HealthRatingStars(score: Int) {
    if (score < 0) return
    val rating = score / 20f
    Row {
        repeat(5) { index ->
            val starIcon = when {
                rating >= index + 1 -> Icons.Default.Star
                rating >= index + 0.5f -> Icons.AutoMirrored.Filled.StarHalf
                else -> Icons.Default.StarBorder
            }
            Icon(
                imageVector = starIcon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.active,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

@Composable
internal fun HealthStat(
    icon: ImageVector,
    label: String,
    color: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = color,
            modifier = Modifier.size(14.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = color,
            fontWeight = FontWeight.Bold,
        )
    }
}
