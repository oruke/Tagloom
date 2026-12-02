package com.oruke.tagloom.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.oruke.tagloom.core.ai.AiConnectionPresetTemplate
import com.oruke.tagloom.core.ai.AiConnectionPresets
import com.oruke.tagloom.core.ai.AiModelConfig
import com.oruke.tagloom.core.ai.AiModelToolsState
import com.oruke.tagloom.core.ai.AiProviderConnection
import com.oruke.tagloom.core.ai.AiRemoteModelInfo
import com.oruke.tagloom.core.ai.AiThinkingEffort
import com.oruke.tagloom.platform.WorkspaceAgentConfigSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import tagloom.app.shared.generated.resources.*

/**
 * 渲染当前所选服务商下属的模型列表、推荐快捷启用、可搜索的远端 `/models` 批量勾选弹窗与单模型配置弹窗。
 *
 * 将原本铺满 7 个上下文筹码的冗长模型卡片收敛为清爽单行列表，把上下文窗口下拉、思考开关与
 * 工具调用实测收进轻量配置弹窗，大幅降低视觉噪音。
 *
 * @param connection 当前已保存的 Provider 连接；未保存时仅提示先保存连接。
 * @param builtInTemplate 若为内置服务商则提供常用推荐模型清单。
 * @param connectionReady 当前连接凭据是否就绪（决定是否允许拉取远端 `/models`）。
 * @param snapshot 当前脱敏配置快照。
 * @param controller Agent 设置异步控制器。
 * @param coroutineScope 宿主会话协程作用域。
 */
@Composable
internal fun AgentProviderModelsPanel(
    connection: AiProviderConnection?,
    builtInTemplate: AiConnectionPresetTemplate?,
    connectionReady: Boolean,
    snapshot: WorkspaceAgentConfigSnapshot,
    controller: WorkspaceAgentSettingsController,
    coroutineScope: CoroutineScope,
) {
    val providerModels = remember(snapshot.config.models, connection?.connectionId) {
        if (connection == null) emptyList()
        else snapshot.config.models.filter { it.connectionId == connection.connectionId }
    }
    val preferences = snapshot.config.preferences
    var editingModel by remember(connection?.connectionId) { mutableStateOf<AiModelConfig?>(null) }
    var creatingModel by remember(connection?.connectionId) { mutableStateOf(false) }
    var remotePickerOpen by remember(connection?.connectionId) { mutableStateOf(false) }
    var awaitingFetchForPicker by remember(connection?.connectionId) { mutableStateOf(false) }

    val discoveredForProvider = connection?.let { controller.discoveredModelsByConnection[it.connectionId] }.orEmpty()
    val isFetchingThis = connection != null && controller.fetchingModelsConnectionId == connection.connectionId

    LaunchedEffect(isFetchingThis, discoveredForProvider) {
        if (awaitingFetchForPicker && !isFetchingThis) {
            awaitingFetchForPicker = false
            if (discoveredForProvider.isNotEmpty()) {
                remotePickerOpen = true
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth().testTag("agent_models_section"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(Res.string.agent_provider_models_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            if (connection != null && !snapshot.readOnly) {
                TagloomSecondaryButton(
                    text = stringResource(Res.string.agent_provider_fetch_models_action),
                    onClick = {
                        awaitingFetchForPicker = true
                        coroutineScope.launch { controller.fetchRemoteModels(connection.connectionId) }
                    },
                    enabled = !controller.busy && !isFetchingThis && connectionReady,
                    modifier = Modifier.testTag("conn_fetch_models_${connection.connectionId}"),
                )
                TagloomSecondaryButton(
                    text = "+ ${stringResource(Res.string.agent_provider_add_model_action)}",
                    onClick = { creatingModel = true },
                    enabled = !controller.busy,
                    modifier = Modifier.testTag("model_open_create"),
                )
            }
        }

        if (connection == null) {
            TagloomHairlineCard(containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                Text(
                    text = stringResource(Res.string.agent_provider_models_save_first),
                    modifier = Modifier.padding(14.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            return
        }

        // 若此前已拉取到远端候选模型，提供快捷重开弹窗入口
        val existingIds = providerModels.map(AiModelConfig::id).toSet()
        val unimportedCount = discoveredForProvider.count { remote ->
            AiModelConfig.composeModelConfigId(connection.connectionId, remote.modelId) !in existingIds
        }
        if (unimportedCount > 0 && !snapshot.readOnly) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { remotePickerOpen = true }
                    .testTag("open_discovered_models_picker"),
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "${stringResource(Res.string.agent_provider_model_picker_title)} ($unimportedCount)",
                        style = MaterialTheme.typography.labelLarge,
                    )
                    Text(text = "›", style = MaterialTheme.typography.titleMedium)
                }
            }
        }

        // 内置服务商推荐常用模型（未添加时一键加入）
        val unaddedSuggestions = builtInTemplate?.suggestedModels
            ?.filter { suggestion ->
                AiModelConfig.composeModelConfigId(connection.connectionId, suggestion.modelId) !in existingIds
            }
            .orEmpty()
        if (unaddedSuggestions.isNotEmpty() && !snapshot.readOnly) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = stringResource(Res.string.agent_provider_suggested_models),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    unaddedSuggestions.forEach { suggestion ->
                        Surface(
                            modifier = Modifier
                                .clip(RoundedCornerShape(7.dp))
                                .clickable(enabled = !controller.busy) {
                                    coroutineScope.launch {
                                        controller.saveModel(
                                            AiModelConfig(
                                                connectionId = connection.connectionId,
                                                modelId = suggestion.modelId,
                                                displayName = suggestion.displayName,
                                                contextWindowTokens = suggestion.contextWindowTokens,
                                                streamingSupported = true,
                                                toolsState = AiModelToolsState.DECLARED,
                                                supportedThinkingEfforts = suggestion.supportedThinkingEfforts,
                                                enabled = true,
                                            ),
                                        )
                                    }
                                }
                                .testTag("suggested_model_${suggestion.modelId}"),
                            shape = RoundedCornerShape(7.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        ) {
                            Text(
                                text = "+ ${suggestion.displayName} · ${AiConnectionPresets.formatTokenCount(suggestion.contextWindowTokens)}",
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }
        }

        // 已配置模型单行清单
        if (providerModels.isEmpty()) {
            TagloomHairlineCard(containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                Text(
                    text = stringResource(Res.string.agent_models_empty),
                    modifier = Modifier.padding(14.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            TagloomHairlineCard {
                providerModels.forEachIndexed { index, model ->
                    CompactProviderModelRow(
                        model = model,
                        readOnly = snapshot.readOnly,
                        busy = controller.busy || controller.probingModelId == model.id,
                        showDivider = index != providerModels.lastIndex,
                        onToggleEnabled = { checked ->
                            coroutineScope.launch { controller.saveModel(model.copy(enabled = checked)) }
                        },
                        onConfigure = { editingModel = model },
                    )
                }
            }
        }
    }

    if (creatingModel && connection != null) {
        ModelConfigDialog(
            connectionId = connection.connectionId,
            existingModel = null,
            autoCompactPercent = preferences.autoCompactPercent,
            retainPercent = preferences.retainPercent,
            busy = controller.busy,
            probing = false,
            onDismiss = { creatingModel = false },
            onSave = { model ->
                coroutineScope.launch {
                    controller.saveModel(model) { creatingModel = false }
                }
            },
            onProbeTools = null,
            onDelete = null,
        )
    }

    val modelBeingEdited = editingModel
    if (modelBeingEdited != null && connection != null) {
        // 读取最新快照中的模型状态（例如刚完成工具实测后即时刷新徽章）
        val liveModel = snapshot.config.models.firstOrNull { it.id == modelBeingEdited.id } ?: modelBeingEdited
        ModelConfigDialog(
            connectionId = connection.connectionId,
            existingModel = liveModel,
            autoCompactPercent = preferences.autoCompactPercent,
            retainPercent = preferences.retainPercent,
            busy = controller.busy,
            probing = controller.probingModelId == liveModel.id,
            onDismiss = { editingModel = null },
            onSave = { updated ->
                coroutineScope.launch {
                    controller.saveModel(updated) { editingModel = null }
                }
            },
            onProbeTools = {
                coroutineScope.launch { controller.probeModelToolCalling(liveModel.id) }
            },
            onDelete = {
                coroutineScope.launch {
                    controller.deleteModel(liveModel.id)
                    editingModel = null
                }
            },
        )
    }

    if (remotePickerOpen && connection != null) {
        RemoteModelsPickerDialog(
            connectionId = connection.connectionId,
            discoveredModels = discoveredForProvider,
            existingCompositeIds = providerModels.map(AiModelConfig::id).toSet(),
            busy = controller.busy,
            onDismiss = { remotePickerOpen = false },
            onImport = { chosen ->
                coroutineScope.launch {
                    controller.importDiscoveredModels(connection.connectionId, chosen)
                    remotePickerOpen = false
                }
            },
        )
    }
}

/**
 * 渲染清爽单行模型条目：名称 + 原始 ID + 紧凑能力徽章 + 配置按钮 + 启用开关。
 *
 * @param model 已配置模型。
 * @param readOnly 工作区是否只读。
 * @param busy 是否正忙。
 * @param showDivider 是否绘制底部分隔线。
 * @param onToggleEnabled 切换启用状态回调。
 * @param onConfigure 打开模型配置弹窗回调。
 */
@Composable
private fun CompactProviderModelRow(
    model: AiModelConfig,
    readOnly: Boolean,
    busy: Boolean,
    showDivider: Boolean,
    onToggleEnabled: (Boolean) -> Unit,
    onConfigure: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().testTag("model_row_${model.id}")) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = model.displayName,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (model.displayName != model.modelId) {
                        Text(
                            text = model.modelId,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    TagloomMetaPill(text = AiConnectionPresets.formatTokenCount(model.contextWindowTokens))
                    TagloomMetaPill(
                        text = when (model.toolsState) {
                            AiModelToolsState.VERIFIED -> stringResource(Res.string.agent_tools_verified)
                            AiModelToolsState.DECLARED -> stringResource(Res.string.agent_tools_declared)
                            AiModelToolsState.CHAT_ONLY -> stringResource(Res.string.agent_tools_chat_only)
                        },
                        accent = model.toolsState == AiModelToolsState.VERIFIED,
                        modifier = Modifier.testTag("model_tools_badge_${model.id}"),
                    )
                    if (model.supportedThinkingEfforts.isNotEmpty()) {
                        TagloomMetaPill(text = stringResource(Res.string.agent_badge_thinking))
                    }
                }
            }
            if (!readOnly) {
                TextButton(
                    onClick = onConfigure,
                    enabled = !busy,
                    modifier = Modifier.testTag("model_edit_${model.id}"),
                ) {
                    Text(
                        text = stringResource(Res.string.agent_provider_model_configure),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
                Switch(
                    checked = model.enabled,
                    onCheckedChange = onToggleEnabled,
                    enabled = !busy,
                    modifier = Modifier.testTag("model_enable_${model.id}"),
                )
            }
        }
        if (showDivider) {
            HorizontalDivider(
                modifier = Modifier.padding(horizontal = 14.dp),
                thickness = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant,
            )
        }
    }
}

/**
 * 渲染添加或编辑单个模型的紧凑弹窗，收纳上下文窗口下拉、80% 压缩线预览、深度思考与工具实测。
 *
 * @param connectionId 所属连接 ID。
 * @param existingModel 编辑既有模型时传入；新建时为空。
 * @param autoCompactPercent 当前工作区自动压缩百分比。
 * @param retainPercent 当前工作区近期保留百分比。
 * @param busy 是否正在保存。
 * @param probing 是否正在进行工具实测。
 * @param onDismiss 关闭弹窗回调。
 * @param onSave 提交保存回调。
 * @param onProbeTools 工具实测回调（仅编辑已有模型时可用）。
 * @param onDelete 删除模型回调（仅编辑已有模型时可用）。
 */
@Composable
private fun ModelConfigDialog(
    connectionId: String,
    existingModel: AiModelConfig?,
    autoCompactPercent: Int,
    retainPercent: Int,
    busy: Boolean,
    probing: Boolean,
    onDismiss: () -> Unit,
    onSave: (AiModelConfig) -> Unit,
    onProbeTools: (() -> Unit)?,
    onDelete: (() -> Unit)?,
) {
    // 仅以模型稳定 ID 作为表单草稿键，避免弹窗内触发「工具调用实测」刷新快照时把用户刚改好的窗口大小重置回旧值
    var modelIdInput by remember(existingModel?.id, connectionId) { mutableStateOf(existingModel?.modelId.orEmpty()) }
    var displayNameInput by remember(existingModel?.id, connectionId) { mutableStateOf(existingModel?.displayName.orEmpty()) }
    var contextTokensInput by remember(existingModel?.id, connectionId) {
        mutableStateOf((existingModel?.contextWindowTokens ?: AiModelConfig.DEFAULT_CONTEXT_WINDOW_TOKENS).toString())
    }
    var toolsStateInput by remember(existingModel?.id, connectionId) {
        mutableStateOf(existingModel?.toolsState ?: AiModelToolsState.DECLARED)
    }
    var supportsThinkingInput by remember(existingModel?.id, connectionId) {
        mutableStateOf(existingModel?.supportedThinkingEfforts?.isNotEmpty() ?: false)
    }
    LaunchedEffect(existingModel?.toolsState) {
        if (existingModel?.toolsState == AiModelToolsState.VERIFIED) {
            toolsStateInput = AiModelToolsState.VERIFIED
        }
    }
    var presetDropdownOpen by remember { mutableStateOf(false) }

    val parsedTokens = contextTokensInput.trim().toIntOrNull()
    val validTokens = parsedTokens != null &&
        parsedTokens in AiModelConfig.MIN_CONTEXT_WINDOW_TOKENS..AiModelConfig.MAX_CONTEXT_WINDOW_TOKENS
    val previewWindow = (parsedTokens ?: AiModelConfig.DEFAULT_CONTEXT_WINDOW_TOKENS)
        .coerceIn(AiModelConfig.MIN_CONTEXT_WINDOW_TOKENS, AiModelConfig.MAX_CONTEXT_WINDOW_TOKENS)
    val previewCompact = ((previewWindow.toLong() * autoCompactPercent) / 100L).toInt()
    val previewRetain = ((previewWindow.toLong() * retainPercent) / 100L).toInt()

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        title = {
            Text(
                text = stringResource(
                    if (existingModel == null) Res.string.agent_model_new_title else Res.string.agent_model_edit_title,
                ),
                style = MaterialTheme.typography.titleLarge,
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                TagloomCompactTextField(
                    value = modelIdInput,
                    onValueChange = { next ->
                        modelIdInput = next
                        if (existingModel == null) {
                            contextTokensInput = AiConnectionPresets.inferRecommendedContextWindowTokens(next).toString()
                            supportsThinkingInput = AiConnectionPresets.inferSupportedThinkingEfforts(next).isNotEmpty()
                        }
                    },
                    label = stringResource(Res.string.agent_model_id_label),
                    enabled = existingModel == null && !busy,
                    fieldTestTag = "model_id_input",
                )
                TagloomCompactTextField(
                    value = displayNameInput,
                    onValueChange = { displayNameInput = it },
                    label = stringResource(Res.string.agent_model_display_name_label),
                    enabled = !busy,
                    fieldTestTag = "model_display_name_input",
                )

                // 上下文窗口：输入框 + 预设档位下拉，不再铺满 7 个 Chip
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TagloomCompactTextField(
                        value = contextTokensInput,
                        onValueChange = { raw -> contextTokensInput = raw.filter(Char::isDigit) },
                        label = stringResource(Res.string.agent_model_context_tokens_label),
                        isError = !validTokens,
                        enabled = !busy,
                        fieldTestTag = "model_context_tokens_input",
                        modifier = Modifier.weight(1f),
                    )
                    Box {
                        TagloomSecondaryButton(
                            text = "${AiConnectionPresets.formatTokenCount(previewWindow)} ▾",
                            onClick = { presetDropdownOpen = true },
                            enabled = !busy,
                            modifier = Modifier.testTag("model_ctx_preset_dropdown"),
                        )
                        DropdownMenu(
                            expanded = presetDropdownOpen,
                            onDismissRequest = { presetDropdownOpen = false },
                        ) {
                            AiModelConfig.PRESET_CONTEXT_WINDOWS.forEach { preset ->
                                DropdownMenuItem(
                                    text = { Text(AiConnectionPresets.formatTokenCount(preset)) },
                                    onClick = {
                                        contextTokensInput = preset.toString()
                                        presetDropdownOpen = false
                                    },
                                    modifier = Modifier.testTag("model_form_ctx_$preset"),
                                )
                            }
                        }
                    }
                }
                Text(
                    text = stringResource(
                        Res.string.agent_model_compaction_summary,
                        AiConnectionPresets.formatTokenCount(previewWindow),
                        autoCompactPercent,
                        AiConnectionPresets.formatTokenCount(previewCompact),
                        AiConnectionPresets.formatTokenCount(previewRetain),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.testTag("model_form_compaction_preview"),
                )

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(Res.string.agent_model_tools_label),
                        style = MaterialTheme.typography.labelMedium,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        TagloomSegmentedControl(
                            options = listOf(
                                Triple(
                                    AiModelToolsState.DECLARED,
                                    stringResource(Res.string.agent_tools_declared),
                                    "model_tools_declared",
                                ),
                                Triple(
                                    AiModelToolsState.CHAT_ONLY,
                                    stringResource(Res.string.agent_tools_chat_only),
                                    "model_tools_chat_only",
                                ),
                            ),
                            selected = if (toolsStateInput == AiModelToolsState.CHAT_ONLY) {
                                AiModelToolsState.CHAT_ONLY
                            } else {
                                AiModelToolsState.DECLARED
                            },
                            onSelect = { toolsStateInput = it },
                            enabled = !busy && !probing,
                        )
                        if (onProbeTools != null && existingModel != null) {
                            TagloomSecondaryButton(
                                text = stringResource(Res.string.agent_model_probe_tools),
                                onClick = onProbeTools,
                                enabled = !busy && !probing,
                                modifier = Modifier.testTag("model_probe_${existingModel.id}"),
                            )
                        }
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Checkbox(
                        checked = supportsThinkingInput,
                        onCheckedChange = { supportsThinkingInput = it },
                        enabled = !busy,
                        modifier = Modifier.size(20.dp).testTag("model_thinking_checkbox"),
                    )
                    Text(
                        text = stringResource(Res.string.agent_model_supports_thinking),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = {
            TagloomPrimaryButton(
                text = stringResource(Res.string.agent_model_save),
                onClick = {
                    val trimmedId = modelIdInput.trim()
                    val preservedToolsState = if (toolsStateInput == AiModelToolsState.DECLARED &&
                        existingModel?.toolsState == AiModelToolsState.VERIFIED
                    ) {
                        AiModelToolsState.VERIFIED
                    } else {
                        toolsStateInput
                    }
                    onSave(
                        AiModelConfig(
                            connectionId = connectionId,
                            modelId = trimmedId,
                            displayName = displayNameInput.trim().ifEmpty { trimmedId },
                            contextWindowTokens = requireNotNull(parsedTokens),
                            streamingSupported = true,
                            toolsState = preservedToolsState,
                            supportedThinkingEfforts = if (supportsThinkingInput) {
                                listOf(AiThinkingEffort.LOW, AiThinkingEffort.MEDIUM, AiThinkingEffort.HIGH)
                            } else {
                                emptyList()
                            },
                            enabled = existingModel?.enabled ?: true,
                        ),
                    )
                },
                enabled = !busy && modelIdInput.isNotBlank() && validTokens,
                modifier = Modifier.testTag("model_save_button"),
            )
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (onDelete != null && existingModel != null) {
                    TextButton(
                        onClick = onDelete,
                        enabled = !busy && !probing,
                        modifier = Modifier.testTag("model_delete_${existingModel.id}"),
                    ) {
                        Text(
                            text = stringResource(Res.string.agent_action_delete),
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
                TextButton(onClick = onDismiss, modifier = Modifier.testTag("model_cancel_button")) {
                    Text(stringResource(Res.string.workspace_action_cancel))
                }
            }
        },
    )
}

/**
 * 渲染可搜索、可多选的远端 `/models` 批量导入弹窗。
 *
 * @param connectionId 所属连接 ID。
 * @param discoveredModels 从远端端点拉取到的候选模型列表。
 * @param existingCompositeIds 当前工作区中已导入的模型复合主键集合。
 * @param busy 是否正在执行导入。
 * @param onDismiss 关闭弹窗回调。
 * @param onImport 批量导入已勾选模型的回调。
 */
@Composable
private fun RemoteModelsPickerDialog(
    connectionId: String,
    discoveredModels: List<AiRemoteModelInfo>,
    existingCompositeIds: Set<String>,
    busy: Boolean,
    onDismiss: () -> Unit,
    onImport: (List<AiRemoteModelInfo>) -> Unit,
) {
    var searchQuery by remember { mutableStateOf("") }
    var selectedIds by remember(discoveredModels) { mutableStateOf(setOf<String>()) }

    val filtered = remember(discoveredModels, searchQuery) {
        val needle = searchQuery.trim().lowercase()
        if (needle.isEmpty()) discoveredModels
        else discoveredModels.filter {
            it.modelId.lowercase().contains(needle) || it.displayName.lowercase().contains(needle)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        title = {
            Text(
                text = stringResource(Res.string.agent_provider_model_picker_title),
                style = MaterialTheme.typography.titleLarge,
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                TagloomCompactTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = stringResource(Res.string.agent_provider_model_search_placeholder),
                    fieldTestTag = "remote_model_search_input",
                )
                if (filtered.isEmpty()) {
                    Text(
                        text = stringResource(Res.string.agent_provider_model_import_all_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 12.dp),
                    )
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 320.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        filtered.forEach { remote ->
                            val compositeId = AiModelConfig.composeModelConfigId(connectionId, remote.modelId)
                            val alreadyAdded = compositeId in existingCompositeIds
                            val checked = alreadyAdded || remote.modelId in selectedIds
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable(enabled = !alreadyAdded && !busy) {
                                        selectedIds = if (remote.modelId in selectedIds) {
                                            selectedIds - remote.modelId
                                        } else {
                                            selectedIds + remote.modelId
                                        }
                                    }
                                    .testTag("discovered_model_${connectionId}_${remote.modelId}")
                                    .padding(horizontal = 6.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = null,
                                    enabled = !alreadyAdded,
                                    modifier = Modifier.size(18.dp),
                                )
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                    Text(
                                        text = remote.displayName,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (remote.displayName != remote.modelId) {
                                        Text(
                                            text = remote.modelId,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                TagloomMetaPill(
                                    text = AiConnectionPresets.formatTokenCount(remote.suggestedContextWindowTokens),
                                )
                                if (alreadyAdded) {
                                    TagloomMetaPill(
                                        text = stringResource(Res.string.agent_provider_model_already_added),
                                        accent = true,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TagloomPrimaryButton(
                text = stringResource(Res.string.agent_provider_model_import_selected, selectedIds.size),
                onClick = {
                    val chosen = discoveredModels.filter { it.modelId in selectedIds }
                    if (chosen.isNotEmpty()) onImport(chosen)
                },
                enabled = !busy && selectedIds.isNotEmpty(),
                modifier = Modifier.testTag("import_selected_models_button"),
            )
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(Res.string.workspace_action_cancel))
            }
        },
    )
}
