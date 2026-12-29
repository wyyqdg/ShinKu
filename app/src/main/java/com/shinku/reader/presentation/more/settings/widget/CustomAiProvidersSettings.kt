package com.shinku.reader.presentation.more.settings.widget

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.shinku.reader.core.common.i18n.stringResource
import com.shinku.reader.domain.ai.CustomAiProvider
import com.shinku.reader.i18n.MR
import com.shinku.reader.presentation.core.i18n.stringResource
import com.shinku.reader.presentation.more.settings.Preference
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.UUID

private enum class ProviderAction { EDIT, PICK_MODEL, DELETE }

@Composable
internal fun activeCustomAiProviderPreferences(
    provider: CustomAiProvider,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onUpdate: (CustomAiProvider) -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onDelete: () -> Unit,
    fetchModels: suspend (String, String) -> Result<List<String>>,
): List<Preference.PreferenceItem<out Any, out Any>> {
    var action by remember(provider.id) { mutableStateOf<ProviderAction?>(null) }
    val fallbackName = stringResource(MR.strings.shinku_ai_provider_short_custom)
    val name = provider.name.trim().ifBlank { fallbackName }
    val modelLabel = if (provider.model.trim().equals("auto", ignoreCase = true)) {
        stringResource(MR.strings.shinku_ai_model_auto_fallback)
    } else {
        provider.model.trim().ifBlank { "gpt-4o-mini" }
    }

    when (action) {
        ProviderAction.EDIT -> CustomProviderEditDialog(
            provider = provider,
            fetchModels = fetchModels,
            onDismiss = { action = null },
            onSave = {
                onUpdate(it)
                action = null
            },
        )
        ProviderAction.PICK_MODEL -> CustomModelPickerDialog(
            baseUrl = provider.baseUrl,
            apiKey = provider.apiKey,
            initialModel = provider.model,
            fetchModels = fetchModels,
            onDismiss = { action = null },
            onSelect = {
                onUpdate(provider.copy(model = it))
                action = null
            },
        )
        ProviderAction.DELETE -> AlertDialog(
            onDismissRequest = { action = null },
            title = { Text(stringResource(MR.strings.shinku_custom_provider_delete_confirm_title)) },
            text = { Text(stringResource(MR.strings.shinku_custom_provider_delete_confirm_message, name)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        action = null
                        onDelete()
                    },
                ) {
                    Text(stringResource(MR.strings.action_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { action = null }) {
                    Text(stringResource(MR.strings.action_cancel))
                }
            },
        )
        null -> Unit
    }

    fun field(title: String, value: String) = Preference.PreferenceItem.TextPreference(
        title = title,
        subtitle = value,
        icon = Icons.Outlined.Edit,
        onClick = { action = ProviderAction.EDIT },
    )

    return listOf(
        field(stringResource(MR.strings.shinku_custom_provider_name), name),
        field(stringResource(MR.strings.shinku_custom_api_base_url), provider.baseUrl.toHttpUrlOrNull()?.redact() ?: "—"),
        field(
            stringResource(MR.strings.shinku_custom_api_key),
            stringResource(if (provider.apiKey.isBlank()) MR.strings.secret_not_configured else MR.strings.secret_configured),
        ),
        field(stringResource(MR.strings.shinku_custom_model_name), modelLabel),
        Preference.PreferenceItem.TextPreference(
            title = stringResource(MR.strings.shinku_custom_provider_fetch_models),
            icon = Icons.Outlined.Refresh,
            onClick = { action = ProviderAction.PICK_MODEL },
        ),
        Preference.PreferenceItem.CustomPreference(title = "") {
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.End,
            ) {
                if (canMoveUp || canMoveDown) {
                    TextButton(onClick = onMoveUp, enabled = canMoveUp) {
                        Text(stringResource(MR.strings.shinku_custom_provider_move_up))
                    }
                    TextButton(onClick = onMoveDown, enabled = canMoveDown) {
                        Text(stringResource(MR.strings.shinku_custom_provider_move_down))
                    }
                }
                TextButton(onClick = { action = ProviderAction.DELETE }) {
                    Text(stringResource(MR.strings.action_delete), color = MaterialTheme.colorScheme.error)
                }
            }
        },
    )
}

@Composable
fun AddCustomAiProviderDialog(
    fetchModels: suspend (String, String) -> Result<List<String>>,
    onDismiss: () -> Unit,
    onSave: (CustomAiProvider) -> Unit,
) {
    CustomProviderEditDialog(
        provider = null,
        fetchModels = fetchModels,
        onDismiss = onDismiss,
        onSave = onSave,
    )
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
                        if (url.toHttpUrlOrNull() == null) {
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
    var refresh by remember { mutableIntStateOf(0) }
    var selectedModel by remember(initialModel) { mutableStateOf(initialModel) }
    var loading by remember { mutableStateOf(true) }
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

    LaunchedEffect(baseUrl, apiKey, refresh) {
        loading = true
        hasFetched = false
        errorText = null
        try {
            val url = baseUrl.trim()
            if (url.toHttpUrlOrNull() == null) {
                errorText = context.stringResource(MR.strings.shinku_custom_provider_fetch_models_first)
                return@LaunchedEffect
            }
            models = fetchModels(url, apiKey.trim()).getOrThrow().map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            hasFetched = true
            query = ""
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            models = emptyList()
            val reason = when (val detail = failure.message) {
                "HTTP 401", "HTTP 403" -> "$detail · " + context.stringResource(MR.strings.shinku_models_access_denied)
                "HTTP 429" -> "HTTP 429 · " + context.stringResource(MR.strings.shinku_ai_error_rate_limit)
                "HTTP 404" -> "HTTP 404 · " + context.stringResource(MR.strings.shinku_ai_error_model_not_found_custom)
                "Base URL is required", "UnknownHostException", "ConnectException", "SocketTimeoutException",
                "SSLHandshakeException", "SSLException", "NoRouteToHostException", "UnknownServiceException",
                ->
                    context.stringResource(MR.strings.shinku_models_check_connection)
                "SerializationException", "JsonDecodingException", "MissingFieldException", "JsonConvertException" ->
                    context.stringResource(MR.strings.shinku_models_bad_response)
                else -> detail?.let { AiSetupHelper.redactSecret(it, apiKey.trim()) } ?: context.stringResource(MR.strings.shinku_unknown_error)
            }
            errorText = context.stringResource(MR.strings.shinku_custom_provider_fetch_models_failed, reason)
        } finally {
            loading = false
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(MR.strings.shinku_custom_model_name)) },
        text = {
            LazyColumn(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item {
                    OutlinedTextField(
                        value = selectedModel,
                        onValueChange = { selectedModel = it },
                        label = { Text(stringResource(MR.strings.shinku_custom_model_name)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                item {
                    FilledTonalButton(
                        onClick = { refresh++ },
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
                }
                errorText?.let { message ->
                    item {
                        Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                }
                if (hasFetched) {
                    item {
                        Text(
                            text = if (models.isEmpty()) {
                                stringResource(MR.strings.shinku_custom_provider_fetch_models_empty)
                            } else {
                                stringResource(MR.strings.shinku_custom_provider_models_available, models.size)
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (models.size > 6) {
                        item {
                            OutlinedTextField(
                                value = query,
                                onValueChange = { query = it },
                                label = { Text(stringResource(MR.strings.shinku_custom_provider_models_search)) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                    if (filteredModels.isEmpty() && models.isNotEmpty()) {
                        item {
                            Text(
                                text = stringResource(MR.strings.shinku_custom_provider_models_no_match),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    items(filteredModels, key = { it }) { modelId ->
                        val selected = selectedModel.trim() == modelId
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .selectable(selected = selected, role = Role.RadioButton, onClick = { selectedModel = modelId })
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = selected, onClick = null)
                            Text(
                                text = modelId,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f).padding(start = 8.dp),
                            )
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
