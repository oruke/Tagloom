package com.oruke.tagloom.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.oruke.tagloom.core.ai.AiAgentPreferences
import com.oruke.tagloom.core.ai.AiEmbeddingConfig
import com.oruke.tagloom.platform.WorkspaceAgentConfigSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import tagloom.app.shared.generated.resources.*

/**
 * 渲染「Agent 偏好」页中的「记忆中心与语义向量检索」设置分组。
 *
 * 覆盖核心记忆自动注入、内置 Agent 记忆直写开关，以及复用现有 Provider 连接的可选 Embedding 混合向量检索配置。
 *
 * @param snapshot 当前脱敏配置快照。
 * @param controller Agent 设置异步控制器。
 * @param coroutineScope 宿主会话协程作用域。
 */
@Composable
internal fun AgentMemoryPreferencesSection(
    snapshot: WorkspaceAgentConfigSnapshot,
    controller: WorkspaceAgentSettingsController,
    coroutineScope: CoroutineScope,
) {
    val prefs = snapshot.config.preferences
    val connections = snapshot.config.connections
    val currentEmbedding = prefs.embedding

    var selectedConnectionId by remember(currentEmbedding.connectionId) { mutableStateOf(currentEmbedding.connectionId.orEmpty()) }
    var embeddingModelInput by remember(currentEmbedding.modelId) { mutableStateOf(currentEmbedding.modelId.orEmpty()) }
    var embeddingDimInput by remember(currentEmbedding.dimensions) { mutableStateOf(currentEmbedding.dimensions?.toString().orEmpty()) }
    var connDropdownOpen by remember { mutableStateOf(false) }

    val parsedDim = embeddingDimInput.trim().takeIf(String::isNotEmpty)?.toIntOrNull()
    val dimValid = embeddingDimInput.isBlank() || (parsedDim != null && parsedDim in 64..4096)
    val canEnableOrSaveEmbedding = selectedConnectionId.isNotBlank() &&
        connections.any { it.connectionId == selectedConnectionId } &&
        embeddingModelInput.trim().isNotEmpty() &&
        dimValid

    fun saveImmediate(transform: (AiAgentPreferences) -> AiAgentPreferences) {
        coroutineScope.launch { controller.savePreferences(transform(prefs)) }
    }

    TagloomSettingsGroup(title = stringResource(Res.string.agent_pref_memory_section)) {
        TagloomSettingRow(
            title = stringResource(Res.string.agent_pref_memory_auto_inject_title),
            description = stringResource(Res.string.agent_pref_memory_auto_inject_desc),
        ) {
            Switch(
                checked = prefs.autoInjectCoreMemories,
                onCheckedChange = { checked -> saveImmediate { it.copy(autoInjectCoreMemories = checked) } },
                enabled = !snapshot.readOnly && !controller.busy,
                modifier = Modifier.testTag("pref_memory_auto_inject_switch"),
            )
        }

        TagloomSettingRow(
            title = stringResource(Res.string.agent_pref_memory_direct_write_title),
            description = stringResource(Res.string.agent_pref_memory_direct_write_desc),
        ) {
            Switch(
                checked = prefs.allowDirectMemoryWrite,
                onCheckedChange = { checked -> saveImmediate { it.copy(allowDirectMemoryWrite = checked) } },
                enabled = !snapshot.readOnly && !controller.busy,
                modifier = Modifier.testTag("pref_memory_direct_write_switch"),
            )
        }

        TagloomSettingRow(
            title = stringResource(Res.string.agent_pref_embedding_enable_title),
            description = stringResource(Res.string.agent_pref_embedding_enable_desc),
        ) {
            Switch(
                checked = currentEmbedding.enabled,
                onCheckedChange = { checked ->
                    if (!checked) {
                        saveImmediate { it.copy(embedding = it.embedding.copy(enabled = false)) }
                    } else if (canEnableOrSaveEmbedding) {
                        saveImmediate {
                            it.copy(
                                embedding = AiEmbeddingConfig(
                                    enabled = true,
                                    connectionId = selectedConnectionId,
                                    modelId = embeddingModelInput.trim(),
                                    dimensions = parsedDim,
                                ),
                            )
                        }
                    }
                },
                enabled = !snapshot.readOnly && !controller.busy && (currentEmbedding.enabled || canEnableOrSaveEmbedding),
                modifier = Modifier.testTag("pref_embedding_enable_switch"),
            )
        }

        val selectedConnectionName = connections.firstOrNull { it.connectionId == selectedConnectionId }?.name
            ?: stringResource(Res.string.agent_pref_embedding_connection_none)

        TagloomSettingRow(
            title = stringResource(Res.string.agent_pref_embedding_connection_label),
            description = selectedConnectionName,
        ) {
            Box {
                TagloomSecondaryButton(
                    text = "$selectedConnectionName ▾",
                    onClick = { connDropdownOpen = true },
                    enabled = !snapshot.readOnly && !controller.busy && connections.isNotEmpty(),
                    modifier = Modifier.testTag("pref_embedding_connection_dropdown"),
                )
                DropdownMenu(
                    expanded = connDropdownOpen,
                    onDismissRequest = { connDropdownOpen = false },
                ) {
                    connections.forEach { conn ->
                        DropdownMenuItem(
                            text = { Text(conn.name) },
                            onClick = {
                                connDropdownOpen = false
                                selectedConnectionId = conn.connectionId
                            },
                        )
                    }
                }
            }
        }

        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                TagloomCompactTextField(
                    value = embeddingModelInput,
                    onValueChange = { embeddingModelInput = it },
                    label = stringResource(Res.string.agent_pref_embedding_model_label),
                    placeholder = stringResource(Res.string.agent_pref_embedding_model_placeholder),
                    enabled = !snapshot.readOnly && !controller.busy,
                    fieldTestTag = "pref_embedding_model_input",
                    modifier = Modifier.weight(2f),
                )
                TagloomCompactTextField(
                    value = embeddingDimInput,
                    onValueChange = { embeddingDimInput = it.filter(Char::isDigit) },
                    label = stringResource(Res.string.agent_pref_embedding_dim_label),
                    enabled = !snapshot.readOnly && !controller.busy,
                    fieldTestTag = "pref_embedding_dim_input",
                    modifier = Modifier.weight(1f),
                )
            }
            if (!snapshot.readOnly) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TagloomPrimaryButton(
                        text = stringResource(Res.string.agent_pref_embedding_save),
                        onClick = {
                            saveImmediate {
                                it.copy(
                                    embedding = AiEmbeddingConfig(
                                        enabled = canEnableOrSaveEmbedding,
                                        connectionId = selectedConnectionId.takeIf(String::isNotBlank),
                                        modelId = embeddingModelInput.trim().takeIf(String::isNotEmpty),
                                        dimensions = parsedDim,
                                    ),
                                )
                            }
                        },
                        enabled = !controller.busy && canEnableOrSaveEmbedding,
                        modifier = Modifier.testTag("pref_embedding_save_button"),
                    )
                }
            }
        }
    }
}
