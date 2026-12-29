package com.shinku.reader.presentation.reader.dialog

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.AutoAwesomeMotion
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.FindInPage
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.surfaceColorAtElevation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.shinku.reader.R
import com.shinku.reader.i18n.MR
import com.shinku.reader.presentation.core.components.SanctuaryOverlineBadge
import com.shinku.reader.presentation.core.i18n.stringResource
import com.shinku.reader.presentation.core.theme.SanctuaryBrushes
import com.shinku.reader.presentation.core.theme.SanctuaryElevation
import com.shinku.reader.presentation.core.theme.SanctuaryShapes

@Composable
fun TranslationOptionsDialog(
    totalPages: Int,
    targetLanguage: String,
    hasCachedTranslations: Boolean,
    isOverlayVisible: Boolean = false,
    currentPageBlockCount: Int = 0,
    currentPageComplete: Boolean = true,
    onDismissRequest: () -> Unit,
    onToggleOverlay: () -> Unit = {},
    onTranslateCurrentPage: () -> Unit,
    onRetranslateCurrentPage: () -> Unit = {},
    contextAware: Boolean = false,
    onInspectBubbles: () -> Unit = {},
    onTranslateEntireChapter: () -> Unit,
    onChangeLanguages: () -> Unit,
    onClearTranslations: () -> Unit,
    onOpenGlossary: (() -> Unit)? = null,
    onShowOlderTranslations: (() -> Unit)? = null,
    preTranslateEngineLabel: String = "",
    pageStatus: String = "",
) {
    AlertDialog(
        onDismissRequest = onDismissRequest,
        shape = SanctuaryShapes.hero,
        containerColor = MaterialTheme.colorScheme.surfaceColorAtElevation(SanctuaryElevation.card),
        tonalElevation = SanctuaryElevation.card,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Image(
                    painter = painterResource(R.drawable.ic_shinku_logo),
                    contentDescription = null,
                    modifier = Modifier
                        .size(32.dp)
                        .clip(SanctuaryShapes.tag),
                )
                Column {
                    SanctuaryOverlineBadge(
                        text = stringResource(MR.strings.shinku_ai_badge),
                        compact = true,
                    )
                    Text(
                        text = stringResource(MR.strings.shinku_translation_options_title),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        },
        text = {
            TranslationOptionsContent(
                totalPages = totalPages,
                targetLanguage = targetLanguage,
                hasCachedTranslations = hasCachedTranslations,
                isOverlayVisible = isOverlayVisible,
                currentPageBlockCount = currentPageBlockCount,
                currentPageComplete = currentPageComplete,
                onDismissRequest = onDismissRequest,
                onToggleOverlay = onToggleOverlay,
                onTranslateCurrentPage = onTranslateCurrentPage,
                onRetranslateCurrentPage = onRetranslateCurrentPage,
                contextAware = contextAware,
                onInspectBubbles = onInspectBubbles,
                onTranslateEntireChapter = onTranslateEntireChapter,
                onChangeLanguages = onChangeLanguages,
                onClearTranslations = onClearTranslations,
                onOpenGlossary = onOpenGlossary,
                onShowOlderTranslations = onShowOlderTranslations,
                preTranslateEngineLabel = preTranslateEngineLabel,
                pageStatus = pageStatus,
            )
        },
        confirmButton = {
            TextButton(onClick = onDismissRequest) {
                Text(stringResource(MR.strings.action_close), fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
            }
        },
    )
}

@Composable
fun TranslationOptionsContent(
    totalPages: Int,
    targetLanguage: String,
    hasCachedTranslations: Boolean,
    isOverlayVisible: Boolean = false,
    currentPageBlockCount: Int = 0,
    currentPageComplete: Boolean = true,
    onDismissRequest: () -> Unit,
    onToggleOverlay: () -> Unit = {},
    onTranslateCurrentPage: () -> Unit,
    onRetranslateCurrentPage: () -> Unit = {},
    contextAware: Boolean = false,
    onInspectBubbles: () -> Unit = {},
    onTranslateEntireChapter: () -> Unit,
    onChangeLanguages: () -> Unit,
    onClearTranslations: () -> Unit,
    onOpenGlossary: (() -> Unit)? = null,
    onShowOlderTranslations: (() -> Unit)? = null,
    preTranslateEngineLabel: String = "",
    pageStatus: String = "",
) {
    val languageLabel = localizedLanguageLabel(targetLanguage)
    var confirmClear by remember { mutableStateOf(false) }
    val preTranslateSubtitle = if (preTranslateEngineLabel.isNotBlank()) {
        stringResource(
            MR.strings.shinku_pre_translate_chapter_subtitle_pages_engine,
            totalPages,
            languageLabel,
            preTranslateEngineLabel,
        )
    } else {
        stringResource(MR.strings.shinku_pre_translate_chapter_subtitle_pages, totalPages, languageLabel)
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp * 0.55f).dp)
            .verticalScroll(rememberScrollState())
            .padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Surface(
            shape = SanctuaryShapes.medium,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = SanctuaryBrushes.subtleBorder(),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth()
                    .toggleable(value = isOverlayVisible, role = Role.Switch, onValueChange = { onToggleOverlay() })
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(MR.strings.reader_show_translation_overlays), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        text = stringResource(
                            if (hasCachedTranslations) MR.strings.reader_saved_translation_summary else MR.strings.pref_live_translation_summary,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = isOverlayVisible, onCheckedChange = null)
            }
        }

        if (pageStatus.isNotBlank()) {
            Text(
                text = pageStatus,
                modifier = Modifier.padding(horizontal = 12.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }

        if (currentPageBlockCount > 0) {
            OptionRow(
                icon = Icons.Outlined.FindInPage,
                title = stringResource(MR.strings.shinku_inspect_bubbles_title, currentPageBlockCount),
                subtitle = stringResource(MR.strings.shinku_inspect_bubbles_subtitle),
                iconTint = MaterialTheme.colorScheme.primary,
                onClick = {
                    onDismissRequest()
                    onInspectBubbles()
                },
            )

            OptionRow(
                icon = Icons.Outlined.Refresh,
                title = stringResource(MR.strings.shinku_translate_missing),
                subtitle = stringResource(MR.strings.shinku_translate_missing_summary),
                iconTint = MaterialTheme.colorScheme.tertiary,
                onClick = {
                    onDismissRequest()
                    onTranslateCurrentPage()
                },
            )
            if (currentPageComplete) {
                OptionRow(
                    icon = if (contextAware) Icons.Outlined.AutoAwesome else Icons.Outlined.Refresh,
                    title = stringResource(
                        if (contextAware) MR.strings.shinku_context_retranslate_title else MR.strings.reader_inspect_retry,
                    ),
                    subtitle = stringResource(
                        if (contextAware) MR.strings.shinku_context_retranslate_subtitle else MR.strings.shinku_retranslate_page_subtitle,
                    ),
                    iconTint = MaterialTheme.colorScheme.tertiary,
                    onClick = {
                        onDismissRequest()
                        onRetranslateCurrentPage()
                    },
                )
            }
        } else {
            OptionRow(
                icon = Icons.Outlined.Translate,
                title = stringResource(
                    if (contextAware) MR.strings.shinku_context_translation_title else MR.strings.shinku_translate_current_page,
                ),
                subtitle = stringResource(MR.strings.shinku_translate_current_page_subtitle),
                iconTint = MaterialTheme.colorScheme.primary,
                onClick = {
                    onDismissRequest()
                    onTranslateCurrentPage()
                },
            )
        }

        OptionRow(
            icon = Icons.Outlined.AutoAwesomeMotion,
            title = stringResource(MR.strings.shinku_pre_translate_chapter),
            subtitle = preTranslateSubtitle,
            iconTint = MaterialTheme.colorScheme.tertiary,
            onClick = {
                onDismissRequest()
                onTranslateEntireChapter()
            },
        )

        OptionRow(
            icon = Icons.Outlined.Language,
            title = stringResource(MR.strings.shinku_translation_languages_title),
            subtitle = stringResource(MR.strings.shinku_translation_target_format, languageLabel),
            iconTint = MaterialTheme.colorScheme.secondary,
            onClick = {
                onDismissRequest()
                onChangeLanguages()
            },
        )

        if (onOpenGlossary != null) {
            OptionRow(
                icon = Icons.Outlined.Language,
                title = stringResource(MR.strings.reader_translation_glossary),
                subtitle = stringResource(MR.strings.reader_translation_glossary_summary),
                iconTint = MaterialTheme.colorScheme.secondary,
                onClick = {
                    onDismissRequest()
                    onOpenGlossary()
                },
            )
        }
        if (onShowOlderTranslations != null) {
            OptionRow(
                icon = Icons.Outlined.Translate,
                title = stringResource(MR.strings.reader_translation_older_title),
                subtitle = stringResource(MR.strings.reader_translation_older_summary),
                iconTint = MaterialTheme.colorScheme.secondary,
                onClick = {
                    onDismissRequest()
                    onShowOlderTranslations()
                },
            )
        }
        if (hasCachedTranslations) {
            OptionRow(
                icon = Icons.Outlined.DeleteOutline,
                title = stringResource(MR.strings.clear_chapter_translations),
                subtitle = stringResource(MR.strings.clear_chapter_translations_summary),
                iconTint = MaterialTheme.colorScheme.error,
                onClick = {
                    confirmClear = true
                },
            )
        }
    }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(stringResource(MR.strings.clear_chapter_translations_question)) },
            text = { Text(stringResource(MR.strings.clear_chapter_translations_summary)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    onDismissRequest()
                    onClearTranslations()
                }) { Text(stringResource(MR.strings.action_clear_translation_cache)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text(stringResource(MR.strings.action_cancel)) }
            },
        )
    }
}

@Composable
private fun OptionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    iconTint: Color,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(SanctuaryShapes.deckCard)
            .clickable(onClick = onClick),
        color = MaterialTheme.colorScheme.surfaceColorAtElevation(SanctuaryElevation.subtle),
        shape = SanctuaryShapes.deckCard,
        border = SanctuaryBrushes.subtleBorder(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Surface(
                shape = SanctuaryShapes.medium,
                color = iconTint.copy(alpha = 0.14f),
                modifier = Modifier.size(38.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = iconTint,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
