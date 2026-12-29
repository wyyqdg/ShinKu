package com.shinku.reader.presentation.more.settings.screen.browse.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.surfaceColorAtElevation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.SubcomposeAsyncImage
import com.shinku.reader.core.common.preference.PreferenceStore
import com.shinku.reader.domain.extensionrepo.model.ExtensionRepo
import com.shinku.reader.domain.extensionrepo.model.hasPendingSigningKey
import com.shinku.reader.domain.source.model.SourceHealthCategory
import com.shinku.reader.extension.api.extensionIndexUrl
import com.shinku.reader.i18n.MR
import com.shinku.reader.presentation.core.components.material.padding
import com.shinku.reader.presentation.core.i18n.stringResource
import com.shinku.reader.presentation.core.theme.SanctuaryBrushes
import com.shinku.reader.presentation.core.theme.SanctuaryElevation
import com.shinku.reader.presentation.core.theme.SanctuaryShapes
import com.shinku.reader.util.system.copyToClipboard
import kotlinx.collections.immutable.ImmutableSet
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

internal fun repositoryIconUrls(repo: ExtensionRepo): List<String> {
    val base = (repo.baseUrl.trimEnd('/') + "/").toHttpUrlOrNull()
    val icon = repo.iconUrl?.trim()?.takeIf { it.isNotEmpty() }
    val website = repo.website.trim().toHttpUrlOrNull()
    return listOfNotNull(
        icon?.let { base?.resolve(it) ?: it.toHttpUrlOrNull() },
        website?.resolve("/favicon.ico"),
    ).map { it.toString() }.distinct()
}

@Composable
fun ExtensionReposContent(
    repos: ImmutableSet<ExtensionRepo>,
    indexFailures: Map<String, SourceHealthCategory>,
    lazyListState: LazyListState,
    paddingValues: PaddingValues,
    onOpenWebsite: (ExtensionRepo) -> Unit,
    onClickDelete: (String) -> Unit,
    onClickCreate: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        state = lazyListState,
        contentPadding = paddingValues,
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
        modifier = modifier,
    ) {
        item(key = "repos-header") {
            Text(
                text = stringResource(MR.strings.shinku_installed_repositories),
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
            )
        }

        repos.forEach {
            item(key = "repo-${it.baseUrl}") {
                ExtensionRepoListItem(
                    modifier = Modifier.animateItem(),
                    repo = it,
                    indexFailure = indexFailures[it.baseUrl],
                    onOpenWebsite = { onOpenWebsite(it) },
                    onDelete = { onClickDelete(it.baseUrl) },
                )
            }
        }

        item(key = "repos-add-inline") {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(SanctuaryShapes.deckCard)
                    .clickable(onClick = onClickCreate),
                shape = SanctuaryShapes.deckCard,
                color = MaterialTheme.colorScheme.surfaceColorAtElevation(SanctuaryElevation.subtle),
                border = SanctuaryBrushes.subtleBorder(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Add,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        text = stringResource(MR.strings.action_add_repo),
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun ExtensionRepoListItem(
    repo: ExtensionRepo,
    indexFailure: SourceHealthCategory?,
    onOpenWebsite: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var menuExpanded by remember { mutableStateOf(false) }
    val icons = remember(repo) { repositoryIconUrls(repo) }
    var iconIndex by remember(icons) { mutableIntStateOf(0) }
    val iconUrl = icons.getOrNull(iconIndex)
    val copyIndex: () -> Unit = {
        val url = Injekt.get<PreferenceStore>().extensionIndexUrl(repo.baseUrl)
        context.copyToClipboard(url, url)
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = SanctuaryShapes.deckCard,
        color = MaterialTheme.colorScheme.surfaceColorAtElevation(SanctuaryElevation.subtle),
        border = SanctuaryBrushes.subtleBorder(),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (iconUrl != null) {
                    SubcomposeAsyncImage(
                        model = iconUrl,
                        contentDescription = null,
                        onError = { if (icons.getOrNull(iconIndex) == iconUrl) iconIndex++ },
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(40.dp)
                            .clip(SanctuaryShapes.medium),
                        loading = { RepoGlobeIcon() },
                        error = { RepoGlobeIcon() },
                    )
                } else {
                    RepoGlobeIcon()
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = MaterialTheme.padding.medium),
                ) {
                    Text(
                        text = repo.name,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (indexFailure != null || repo.hasPendingSigningKey) {
                        Text(
                            text = stringResource(
                                when {
                                    indexFailure == SourceHealthCategory.REPO_INDEX_INVALID -> MR.strings.extension_repo_index_invalid
                                    indexFailure != null -> MR.strings.extension_repo_index_unavailable
                                    else -> MR.strings.extension_repo_signing_key_pending
                                },
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (indexFailure != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(
                        text = repo.baseUrl,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Box {
                    IconButton(onClick = { menuExpanded = true }) {
                        Icon(
                            imageVector = Icons.Outlined.MoreVert,
                            contentDescription = stringResource(MR.strings.action_menu_overflow_description),
                        )
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                    ) {
                        DropdownMenuItem(
                            text = { Text(stringResource(MR.strings.action_open_in_browser)) },
                            onClick = {
                                menuExpanded = false
                                onOpenWebsite()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(MR.strings.action_copy_to_clipboard)) },
                            onClick = {
                                menuExpanded = false
                                copyIndex()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(MR.strings.action_delete)) },
                            onClick = {
                                menuExpanded = false
                                onDelete()
                            },
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                IconButton(onClick = onOpenWebsite) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.OpenInNew,
                        contentDescription = stringResource(MR.strings.action_open_in_browser),
                    )
                }

                IconButton(onClick = copyIndex) {
                    Icon(
                        imageVector = Icons.Outlined.ContentCopy,
                        contentDescription = stringResource(MR.strings.action_copy_to_clipboard),
                    )
                }

                IconButton(onClick = onDelete) {
                    Icon(
                        imageVector = Icons.Outlined.Delete,
                        contentDescription = stringResource(MR.strings.action_delete),
                    )
                }
            }
        }
    }
}

@Composable
private fun RepoGlobeIcon() {
    Surface(
        shape = SanctuaryShapes.medium,
        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
        modifier = Modifier.size(40.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = Icons.Outlined.Public,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}
