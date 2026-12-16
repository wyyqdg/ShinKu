package com.shinku.reader.presentation.more.stats.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.shinku.reader.i18n.MR
import com.shinku.reader.presentation.core.components.SanctuarySectionHeader
import com.shinku.reader.presentation.core.i18n.stringResource
import com.shinku.reader.presentation.core.theme.SanctuaryBrushes
import com.shinku.reader.presentation.core.theme.SanctuaryShapes
import com.shinku.reader.presentation.more.stats.data.StatsData
import java.util.Locale

@Composable
fun CircadianAndVelocityPanel(
    timeStats: StatsData.TimeStats,
    velocity: StatsData.VelocityStats,
    modifier: Modifier = Modifier,
) {
    val maxDuration = remember(timeStats.timeOfDayHistory) {
        timeStats.timeOfDayHistory.values.maxOrNull()?.coerceAtLeast(1L) ?: 1L
    }
    val peakHour = remember(timeStats.timeOfDayHistory) {
        timeStats.timeOfDayHistory.maxByOrNull { it.value }?.key ?: 21
    }
    val minuteLabel = stringResource(MR.strings.journey_minutes_short)
    val emptyLabel = stringResource(MR.strings.journey_patterns_empty)
    val peakTime = formatHour24(peakHour)
    val personaLabel = if (timeStats.timeOfDayHistory.values.none { it > 0L }) {
        emptyLabel
    } else {
        when (peakHour) {
            in 22..23, in 0..4 -> stringResource(MR.strings.shinku_chronotype_night_owl, peakTime)
            in 5..10 -> stringResource(MR.strings.shinku_chronotype_early_bird, peakTime)
            in 11..16 -> stringResource(MR.strings.shinku_chronotype_day_scholar, peakTime)
            else -> stringResource(MR.strings.shinku_chronotype_evening, peakTime)
        }
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = SanctuaryShapes.card,
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.28f),
        border = SanctuaryBrushes.subtleBorder(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SanctuarySectionHeader(
                    title = stringResource(MR.strings.shinku_circadian_title),
                    overline = stringResource(MR.strings.shinku_circadian_overline),
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Speed,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = stringResource(
                            MR.strings.shinku_pages_per_minute_format,
                            velocity.averageVelocity,
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.ExtraBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }

            Surface(
                shape = SanctuaryShapes.medium,
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.1f),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Schedule,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = personaLabel,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }

            val primaryColor = MaterialTheme.colorScheme.primary
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(64.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                (0..23).forEach { hour ->
                    val duration = timeStats.timeOfDayHistory[hour] ?: 0L
                    val ratio = if (duration <= 0L) 0f else (duration.toFloat() / maxDuration.toFloat()).coerceIn(0.08f, 1f)
                    val barDescription = stringResource(
                        MR.strings.shinku_circadian_bar_desc,
                        formatHour24(hour),
                        duration / 60_000,
                        minuteLabel,
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .semantics { contentDescription = barDescription },
                        contentAlignment = Alignment.BottomCenter,
                    ) {
                        Canvas(
                            modifier = Modifier
                                .fillMaxWidth()
                                .fillMaxHeight(ratio)
                                .clip(SanctuaryShapes.microIndicator),
                        ) {
                            drawRect(
                                color = if (hour == peakHour) primaryColor else primaryColor.copy(alpha = 0.45f + ratio * 0.4f),
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(stringResource(MR.strings.shinku_axis_hour, 0), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(stringResource(MR.strings.shinku_axis_hour, 6), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(stringResource(MR.strings.shinku_axis_hour, 12), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(stringResource(MR.strings.shinku_axis_hour, 18), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(stringResource(MR.strings.shinku_axis_hour, 23), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private fun formatHour24(hour: Int): String {
    return String.format(Locale.US, "%02d:00", hour)
}
