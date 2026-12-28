package com.shinku.reader.presentation.browse.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.surfaceColorAtElevation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.shinku.reader.i18n.MR
import com.shinku.reader.presentation.core.components.SanctuaryOverlineBadge
import com.shinku.reader.presentation.core.i18n.stringResource
import com.shinku.reader.presentation.core.theme.SanctuaryBrushes
import com.shinku.reader.presentation.core.theme.SanctuaryShapes
import com.shinku.reader.ui.browse.feed.ContentFilterConfig
import com.shinku.reader.ui.browse.feed.FeedContentFilter
import com.shinku.reader.ui.browse.feed.FeedSortOrder
import com.shinku.reader.ui.browse.feed.MediaTypeFilter
import com.shinku.reader.ui.browse.feed.SafeModePreset
import com.shinku.reader.domain.manga.model.Manga as DomainManga

@Composable
fun FeedContentFilterSection(
    config: ContentFilterConfig,
    loadedTitles: List<DomainManga>,
    onChange: (ContentFilterConfig) -> Unit,
    modifier: Modifier = Modifier,
) {
    val stats = remember(loadedTitles, config) {
        FeedContentFilter.preview(loadedTitles, config)
    }

    Column(modifier = modifier.fillMaxWidth()) {
        Surface(
            shape = SanctuaryShapes.deckCard,
            color = MaterialTheme.colorScheme.surfaceColorAtElevation(2.dp),
            border = SanctuaryBrushes.subtleBorder(),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                Text(
                    text = stringResource(MR.strings.shinku_filter_preview, stats.matchingCount, stats.totalLoaded),
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = stringResource(MR.strings.shinku_filter_metadata, stats.withMetadataCount, stats.noDataCount),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        SanctuaryOverlineBadge(text = stringResource(MR.strings.shinku_filter_sort), compact = true)
        Spacer(modifier = Modifier.height(6.dp))
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            FeedSortOrder.entries.forEach { order ->
                FilterChip(
                    selected = config.sortOrder == order,
                    onClick = { onChange(config.copy(sortOrder = order)) },
                    shape = SanctuaryShapes.pill,
                    label = { Text(stringResource(order.label)) },
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        SanctuaryOverlineBadge(text = stringResource(MR.strings.shinku_filter_safe), compact = true)
        Spacer(modifier = Modifier.height(6.dp))
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            SafeModePreset.entries.forEach { preset ->
                FilterChip(
                    selected = config.safeMode == preset,
                    onClick = { onChange(config.copy(safeMode = preset)) },
                    shape = SanctuaryShapes.pill,
                    label = { Text(stringResource(preset.label)) },
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        SanctuaryOverlineBadge(text = stringResource(MR.strings.shinku_filter_media), compact = true)
        Spacer(modifier = Modifier.height(6.dp))
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            MediaTypeFilter.entries.forEach { media ->
                FilterChip(
                    selected = config.mediaType == media,
                    onClick = { onChange(config.copy(mediaType = media)) },
                    shape = SanctuaryShapes.pill,
                    label = { Text(stringResource(media.label)) },
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        Surface(
            shape = SanctuaryShapes.deckCard,
            color = MaterialTheme.colorScheme.surfaceColorAtElevation(1.dp),
            border = SanctuaryBrushes.subtleBorder(),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(MR.strings.shinku_filter_include_untagged),
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        )
                        Text(
                            text = stringResource(MR.strings.shinku_filter_include_untagged_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Switch(
                        checked = config.includeNoData,
                        onCheckedChange = { onChange(config.copy(includeNoData = it)) },
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(MR.strings.shinku_filter_hide_ai),
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        )
                        Text(
                            text = stringResource(MR.strings.shinku_filter_hide_ai_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Switch(
                        checked = config.hideAiDeclared,
                        onCheckedChange = { onChange(config.copy(hideAiDeclared = it)) },
                    )
                }
            }
        }
    }
}
