package com.shinku.reader.presentation.more.settings.widget

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.shinku.reader.core.common.i18n.stringResource
import com.shinku.reader.domain.ai.CustomAiProvider
import com.shinku.reader.i18n.MR
import com.shinku.reader.presentation.core.i18n.stringResource
import com.shinku.reader.presentation.core.theme.SanctuaryShapes
import kotlinx.coroutines.launch
import java.util.UUID

@Composable
fun ActiveCustomAiProviderPreferences(
    provider: CustomAiProvider,
    onUpdate: (CustomAiProvider) -> Unit,
    fetchModels: suspend (String, String) -> Result<List<String>>,
) {
    var editVisible by remember(provider.id) { mutableStateOf(false) }
    var pickerVisible by remember(provider.id) { mutableStateOf(false) }
    val fallbackName = stringResource(MR.strings.shinku_ai_provider_short_custom)
    val modelLabel = provider.model.trim()
        .takeUnless { it.isBlank() || it.equals("auto", ignoreCase = true) }
        ?: stringResource(MR.strings.shinku_ai_model_auto)

    Column(modifier = Modifier.fillMaxWidth()) {
        TextPreferenceWidget(
            title = stringResource(MR.strings.shinku_custom_provider_name),
            subtitle = provider.name.trim().ifBlank { fallbackName },
            icon = Icons.Outlined.Edit,
            onPreferenceClick = { editVisible = true },
        )
        TextPreferenceWidget(
            title = stringResource(MR.strings.shinku_custom_api_base_url),
            subtitle = provider.baseUrl.ifBlank { "—" },
            icon = Icons.Outlined.Edit,
            onPreferenceClick = { editVisible = true },
        )
        TextPreferenceWidget(
            title = stringResource(MR.strings.shinku_custom_api_key),
            subtitle = stringResource(
                if (provider.apiKey.isBlank()) MR.strings.secret_not_configured else MR.strings.secret_configured,
            ),
            icon = Icons.Outlined.Edit,
            onPreferenceClick = { editVisible = true },
        )
        TextPreferenceWidget(
            title = stringResource(MR.strings.shinku_custom_model_name),
            subtitle = modelLabel,
            icon = Icons.Outlined.Edit,
            onPreferenceClick = { pickerVisible = true },
            widget = {
                TextButton(onClick = { pickerVisible = true }) {
                    Icon(
                        imageVector = Icons.Outlined.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(MR.strings.shinku_custom_provider_fetch_models))
                }
            },
        )
    }

    if (editVisible) {
        CustomProviderEditDialog(
            provider = provider,
            fetchModels = fetchModels,
            onDismiss = { editVisible = false },
            onSave = {
                onUpdate(it)
                editVisible = false
            },
        )
    }
    if (pickerVisible) {
        CustomModelPickerDialog(
            baseUrl = provider.baseUrl,
            apiKey = provider.apiKey,
            initialModel = provider.model,
            fetchModels = fetchModels,
            onDismiss = { pickerVisible = false },
            onSelect = {
                onUpdate(provider.copy(model = it))
                pickerVisible = false
            },
        )
    }
}

@Composable
fun CustomAiProvidersManager(
    providers: List<CustomAiProvider>,
    activeProviderKey: String,
    onAdd: (CustomAiProvider) -> Unit,
    onUpdate: (CustomAiProvider) -> Unit,
    onDelete: (String) -> Unit,
    onMove: (String, Int) -> Unit,
    onUse: (String) -> Unit,
    fetchModels: suspend (String, String) -> Result<List<String>>,
) {
    var editorVisible by remember { mutableStateOf(false) }
    var editorProvider by remember { mutableStateOf<CustomAiProvider?>(null) }
    var deleteTarget by remember { mutableStateOf<CustomAiProvider?>(null) }
    val fallbackName = stringResource(MR.strings.shinku_ai_provider_short_custom)

    Column(modifier = Modifier.fillMaxWidth()) {
        TextPreferenceWidget(
            title = stringResource(MR.strings.shinku_custom_provider_manager_title),
            subtitle = stringResource(MR.strings.shinku_custom_provider_manager_summary),
        )
        if (providers.isEmpty()) {
            Text(
                text = stringResource(MR.strings.shinku_custom_provider_no_providers),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
        providers.forEachIndexed { index, provider ->
            CustomProviderCard(
                provider = provider,
                displayName = provider.name.trim().ifBlank { fallbackName },
                isActive = activeProviderKey == provider.providerKey,
                canMoveUp = index > 0,
                canMoveDown = index < providers.lastIndex,
                onUse = { onUse(provider.providerKey) },
                onEdit = {
                    editorProvider = provider
                    editorVisible = true
                },
                onMoveUp = { onMove(provider.id, -1) },
                onMoveDown = { onMove(provider.id, 1) },
                onDelete = { deleteTarget = provider },
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            FilledTonalButton(
                onClick = {
                    editorProvider = null
                    editorVisible = true
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
            ) {
                Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(MR.strings.shinku_custom_provider_add))
            }
        }
    }

    if (editorVisible) {
        CustomProviderEditDialog(
            provider = editorProvider,
            fetchModels = fetchModels,
            onDismiss = { editorVisible = false },
            onSave = { provider ->
                if (editorProvider == null) {
                    onAdd(provider)
                } else {
                    onUpdate(provider)
                }
                editorVisible = false
            },
        )
    }

    deleteTarget?.let { target ->
        val targetName = target.name.trim().ifBlank { fallbackName }
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(stringResource(MR.strings.shinku_custom_provider_delete_confirm_title)) },
            text = {
                Text(stringResource(MR.strings.shinku_custom_provider_delete_confirm_message, targetName))
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDelete(target.id)
                        deleteTarget = null
                    },
                ) {
                    Text(stringResource(MR.strings.action_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) {
                    Text(stringResource(MR.strings.action_cancel))
                }
            },
            properties = DialogProperties(usePlatformDefaultWidth = true),
        )
    }
}

@Composable
private fun CustomProviderCard(
    provider: CustomAiProvider,
    displayName: String,
    isActive: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onUse: () -> Unit,
    onEdit: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onDelete: () -> Unit,
) {
    val modelLabel = provider.model.trim()
        .takeUnless { it.isBlank() || it.equals("auto", ignoreCase = true) }
        ?: stringResource(MR.strings.shinku_ai_model_auto)

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        shape = SanctuaryShapes.card,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, top = 10.dp, end = 8.dp, bottom = 4.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = displayName,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (isActive) {
                            Surface(
                                shape = SanctuaryShapes.pill,
                                color = MaterialTheme.colorScheme.primaryContainer,
                            ) {
                                Text(
                                    text = stringResource(MR.strings.shinku_custom_provider_active),
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }
                    Text(
                        text = provider.baseUrl.ifBlank { "—" },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = modelLabel,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (!isActive) {
                    TextButton(onClick = onUse) {
                        Text(stringResource(MR.strings.shinku_custom_provider_use))
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onMoveUp, enabled = canMoveUp) {
                    Icon(
                        imageVector = Icons.Outlined.ArrowUpward,
                        contentDescription = stringResource(MR.strings.shinku_custom_provider_move_up),
                    )
                }
                IconButton(onClick = onMoveDown, enabled = canMoveDown) {
                    Icon(
                        imageVector = Icons.Outlined.ArrowDownward,
                        contentDescription = stringResource(MR.strings.shinku_custom_provider_move_down),
                    )
                }
                IconButton(onClick = onEdit) {
                    Icon(
                        imageVector = Icons.Outlined.Edit,
                        contentDescription = stringResource(MR.strings.action_edit),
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
private fun CustomProviderEditDialog(
    provider: CustomAiProvider?,
    fetchModels: suspend (String, String) -> Result<List<String>>,
    onDismiss: () -> Unit,
    onSave: (CustomAiProvider) -> Unit,
) {
    val isNew = provider == null
    var name by remember(provider?.id) { mutableStateOf(provider?.name.orEmpty()) }
    var baseUrl by remember(provider?.id) { mutableStateOf(provider?.baseUrl.orEmpty()) }
    var apiKey by remember(provider?.id) { mutableStateOf(provider?.apiKey.orEmpty()) }
    var model by remember(provider?.id) { mutableStateOf(provider?.model.orEmpty()) }
    var baseUrlError by remember(provider?.id) { mutableStateOf(false) }
    var showApiKey by remember(provider?.id) { mutableStateOf(false) }
    var pickerVisible by remember(provider?.id) { mutableStateOf(false) }

    if (!pickerVisible) {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = {
                Text(
                    stringResource(
                        if (isNew) MR.strings.shinku_custom_provider_add else MR.strings.shinku_custom_provider_edit,
                    ),
                )
            },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text(stringResource(MR.strings.shinku_custom_provider_name)) },
                        supportingText = { Text(stringResource(MR.strings.shinku_custom_provider_name_summary)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = baseUrl,
                        onValueChange = {
                            baseUrl = it
                            baseUrlError = false
                        },
                        label = { Text(stringResource(MR.strings.shinku_custom_api_base_url)) },
                        isError = baseUrlError,
                        supportingText = {
                            Text(
                                stringResource(
                                    if (baseUrlError) {
                                        MR.strings.shinku_custom_provider_base_url_required
                                    } else {
                                        MR.strings.shinku_custom_api_base_url_summary
                                    },
                                ),
                            )
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = apiKey,
                        onValueChange = { apiKey = it },
                        label = { Text(stringResource(MR.strings.shinku_custom_api_key)) },
                        supportingText = { Text(stringResource(MR.strings.shinku_custom_api_key_summary)) },
                        visualTransformation = if (showApiKey) {
                            VisualTransformation.None
                        } else {
                            PasswordVisualTransformation()
                        },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        trailingIcon = {
                            IconButton(onClick = { showApiKey = !showApiKey }) {
                                Icon(
                                    imageVector = if (showApiKey) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                    contentDescription = stringResource(
                                        if (showApiKey) MR.strings.secret_hide else MR.strings.secret_show,
                                    ),
                                )
                            }
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = model,
                        onValueChange = { model = it },
                        label = { Text(stringResource(MR.strings.shinku_custom_model_name)) },
                        supportingText = { Text(stringResource(MR.strings.shinku_custom_model_name_summary)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    TextButton(onClick = { pickerVisible = true }) {
                        Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(MR.strings.shinku_custom_provider_fetch_models))
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val url = baseUrl.trim()
                        if (url.isBlank()) {
                            baseUrlError = true
                        } else {
                            onSave(
                                CustomAiProvider(
                                    id = provider?.id ?: newCustomProviderId(),
                                    name = name.trim(),
                                    baseUrl = url,
                                    apiKey = apiKey.trim(),
                                    model = model.trim().ifBlank { "auto" },
                                ),
                            )
                        }
                    },
                ) {
                    Text(stringResource(MR.strings.action_ok))
                }
            },
            dismissButton = {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(MR.strings.action_cancel))
                }
            },
            properties = DialogProperties(usePlatformDefaultWidth = true),
        )
    }

    if (pickerVisible) {
        CustomModelPickerDialog(
            baseUrl = baseUrl,
            apiKey = apiKey,
            initialModel = model,
            fetchModels = fetchModels,
            onDismiss = { pickerVisible = false },
            onSelect = {
                model = it
                pickerVisible = false
            },
        )
    }
}

@Composable
private fun CustomModelPickerDialog(
    baseUrl: String,
    apiKey: String,
    initialModel: String,
    fetchModels: suspend (String, String) -> Result<List<String>>,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var selectedModel by remember(initialModel) { mutableStateOf(initialModel) }
    var loading by remember { mutableStateOf(false) }
    var hasFetched by remember { mutableStateOf(false) }
    var models by remember { mutableStateOf<List<String>>(emptyList()) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    val filteredModels = remember(models, query) {
        val needle = query.trim()
        if (needle.isBlank()) {
            models
        } else {
            models.filter { it.contains(needle, ignoreCase = true) }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(MR.strings.shinku_custom_model_name)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = selectedModel,
                    onValueChange = { selectedModel = it },
                    label = { Text(stringResource(MR.strings.shinku_custom_model_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                FilledTonalButton(
                    onClick = {
                        val url = baseUrl.trim()
                        if (url.isBlank()) {
                            errorText = context.stringResource(MR.strings.shinku_custom_provider_fetch_models_first)
                            hasFetched = false
                        } else {
                            loading = true
                            errorText = null
                            hasFetched = false
                            scope.launch {
                                val result = try {
                                    fetchModels(url, apiKey)
                                } catch (e: kotlinx.coroutines.CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    Result.failure(e)
                                }
                                loading = false
                                result.fold(
                                    onSuccess = {
                                        models = it
                                        hasFetched = true
                                        errorText = null
                                        query = ""
                                    },
                                    onFailure = {
                                        models = emptyList()
                                        hasFetched = false
                                        errorText = context.stringResource(
                                            MR.strings.shinku_custom_provider_fetch_models_failed,
                                            it.message ?: it::class.simpleName.orEmpty(),
                                        )
                                    },
                                )
                            }
                        }
                    },
                    enabled = !loading,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    if (loading) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(MR.strings.shinku_custom_provider_fetch_models))
                }
                errorText?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (hasFetched) {
                    if (models.isEmpty()) {
                        Text(
                            text = stringResource(MR.strings.shinku_custom_provider_fetch_models_empty),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        Text(
                            text = stringResource(MR.strings.shinku_custom_provider_models_available, models.size),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (models.size > 6) {
                            OutlinedTextField(
                                value = query,
                                onValueChange = { query = it },
                                label = { Text(stringResource(MR.strings.shinku_custom_provider_models_search)) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        if (filteredModels.isEmpty()) {
                            Text(
                                text = stringResource(MR.strings.shinku_custom_provider_models_no_match),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 220.dp),
                            ) {
                                items(filteredModels, key = { it }) { modelId ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { selectedModel = modelId }
                                            .padding(vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        RadioButton(
                                            selected = selectedModel.trim() == modelId,
                                            onClick = null,
                                        )
                                        Text(
                                            text = modelId,
                                            style = MaterialTheme.typography.bodyMedium,
                                            modifier = Modifier.padding(start = 8.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSelect(selectedModel.trim().ifBlank { "auto" }) }) {
                Text(stringResource(MR.strings.action_ok))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(MR.strings.action_cancel))
            }
        },
        properties = DialogProperties(usePlatformDefaultWidth = true),
    )
}

private fun newCustomProviderId(): String =
    "provider-${UUID.randomUUID().toString().replace("-", "").take(12)}"
