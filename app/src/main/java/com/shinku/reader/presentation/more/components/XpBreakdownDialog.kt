package com.shinku.reader.presentation.more.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.shinku.reader.domain.history.model.SanctuaryLevelInfo
import com.shinku.reader.domain.history.model.SanctuaryXpEngine
import com.shinku.reader.i18n.MR
import com.shinku.reader.presentation.core.components.SanctuaryProgressBar
import com.shinku.reader.presentation.core.i18n.stringResource
import com.shinku.reader.presentation.core.theme.SanctuaryBrushes
import com.shinku.reader.presentation.core.theme.SanctuaryShapes
import java.text.NumberFormat
import java.util.Locale

@Composable
fun XpBreakdownDialog(
    levelInfo: SanctuaryLevelInfo,
    activeTitle: String,
    onDismiss: () -> Unit,
) {
    val numFormat = remember { NumberFormat.getIntegerInstance(Locale.US) }
    val nextMilestone = remember(levelInfo.level) {
        SanctuaryXpEngine.nextRankMilestone(levelInfo.level)
    }
    val breakdown = levelInfo.xpBreakdown

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = SanctuaryShapes.card,
        icon = {
            Icon(
                imageVector = Icons.Outlined.AutoAwesome,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(28.dp),
            )
        },
        title = {
            Text(
                text = stringResource(MR.strings.shinku_xp_level_title, levelInfo.level, activeTitle),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = stringResource(MR.strings.shinku_xp_total_value, numFormat.format(levelInfo.totalXp)),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = "${numFormat.format(levelInfo.currentLevelXp)} / ${numFormat.format(levelInfo.nextLevelXp)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    SanctuaryProgressBar(
                        progress = levelInfo.levelProgress,
                        height = 6.dp,
                    )
                    if (nextMilestone != null) {
                        Text(
                            text = stringResource(
                                MR.strings.shinku_xp_next_title,
                                rankTitleForLevel(nextMilestone.first),
                                nextMilestone.first,
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                Surface(
                    shape = SanctuaryShapes.medium,
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                    border = SanctuaryBrushes.subtleBorder(),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        XpSourceRow(stringResource(MR.strings.shinku_xp_chapters), breakdown.chaptersXp, numFormat)
                        XpSourceRow(stringResource(MR.strings.shinku_xp_time), breakdown.hoursXp, numFormat)
                        XpSourceRow(stringResource(MR.strings.shinku_xp_best), breakdown.streakXp, numFormat)
                        XpSourceRow(stringResource(MR.strings.shinku_xp_completed), breakdown.completedXp, numFormat)
                        XpSourceRow(stringResource(MR.strings.shinku_xp_badges), breakdown.badgeXp, numFormat)
                        XpSourceRow(stringResource(MR.strings.shinku_xp_days), breakdown.checkInXp, numFormat)
                        if (breakdown.dailyQuestXp > 0L) {
                            XpSourceRow(stringResource(MR.strings.shinku_xp_today), breakdown.dailyQuestXp, numFormat)
                        }
                        HorizontalDivider()
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(MR.strings.shinku_xp_total),
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = "${numFormat.format(levelInfo.totalXp)} XP",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.ExtraBold,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(MR.strings.shinku_got_it))
            }
        },
    )
}

@Composable
private fun XpSourceRow(
    label: String,
    xp: Long,
    numFormat: NumberFormat,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = "+${numFormat.format(xp)} XP",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = if (xp > 0L) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
