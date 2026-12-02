package com.oruke.tagloom.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.oruke.tagloom.core.ai.AiAuthMode
import com.oruke.tagloom.core.ai.AiConnectionPresetKind
import com.oruke.tagloom.core.ai.AiConnectionPresetTemplate
import com.oruke.tagloom.core.ai.AiConnectionPresets
import com.oruke.tagloom.core.ai.AiProtocolKind
import com.oruke.tagloom.core.ai.AiProviderConnection
import com.oruke.tagloom.platform.WorkspaceAgentConfigSnapshot
import com.oruke.tagloom.platform.WorkspaceAgentCredentialStatus
import com.oruke.tagloom.platform.WorkspaceConnectionSaveDraft
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import tagloom.app.shared.generated.resources.*

/**
 * 标识 Cherry Studio 风格服务商列表中的单个选择项（内置厂商、既有自定义连接或新建自定义草稿）。
 */
private sealed interface ProviderListSelection {
    /** 选中 12 个内置常用厂商之一。 */
    data class BuiltIn(
        /** 对应的预设模板。 */
        val template: AiConnectionPresetTemplate,
    ) : ProviderListSelection

    /** 选中用户已保存的自定义服务商连接。 */
    data class CustomSaved(
        /** 已保存连接的稳定 ID。 */
        val connectionId: String,
    ) : ProviderListSelection

    /** 正在填写一条新的自定义 OpenAI 兼容或反代服务商。 */
    data object NewCustom : ProviderListSelection
}

/**
 * 渲染 Cherry Studio / Cursor 风格的「服务商与模型」主从工作区：
 * 左栏集中陈列 12 个常用服务商、已添加自定义连接与 `+ 添加自定义` 入口；
 * 右栏直接编辑所选服务商的 API Key、Base URL、协议类型与连通性校验，下方紧接该服务商的模型列表。
 *
 * @param snapshot 当前脱敏配置与凭据就绪快照。
 * @param controller Agent 设置异步操作控制器。
 * @param coroutineScope 宿主会话协程作用域。
 * @param modifier 外部布局修饰符。
 */
@Composable
internal fun AgentConnectionSettingsSection(
    snapshot: WorkspaceAgentConfigSnapshot,
    controller: WorkspaceAgentSettingsController,
    coroutineScope: CoroutineScope,
    modifier: Modifier = Modifier,
) {
    val connections = snapshot.config.connections
    val builtIns = AiConnectionPresets.builtInProviders

    // 将既有已保存连接归类到内置厂商或自定义连接列表
    val matchedByPreset: Map<AiConnectionPresetKind, AiProviderConnection> = remember(connections) {
        val map = linkedMapOf<AiConnectionPresetKind, AiProviderConnection>()
        connections.forEach { conn ->
            val preset = AiConnectionPresets.matchBuiltInTemplate(conn)
            if (preset != null && preset.kind !in map) {
                map[preset.kind] = conn
            }
        }
        map
    }
    val matchedConnectionIds = remember(matchedByPreset) {
        matchedByPreset.values.map(AiProviderConnection::connectionId).toSet()
    }
    val customConnections = remember(connections, matchedConnectionIds) {
        connections.filterNot { it.connectionId in matchedConnectionIds }
    }

    var selection by remember {
        mutableStateOf<ProviderListSelection>(
            when {
                customConnections.isNotEmpty() && matchedByPreset.isEmpty() ->
                    ProviderListSelection.CustomSaved(customConnections.first().connectionId)
                matchedByPreset.isNotEmpty() ->
                    ProviderListSelection.BuiltIn(AiConnectionPresets.templateFor(matchedByPreset.keys.first()))
                else -> ProviderListSelection.BuiltIn(AiConnectionPresets.templateFor(AiConnectionPresetKind.GEMINI))
            },
        )
    }

    // 若当前选中的自定义连接已被删除，安全回退到首个内置服务商
    LaunchedEffect(customConnections) {
        val current = selection
        if (current is ProviderListSelection.CustomSaved &&
            customConnections.none { it.connectionId == current.connectionId }
        ) {
            selection = ProviderListSelection.BuiltIn(AiConnectionPresets.templateFor(AiConnectionPresetKind.GEMINI))
        }
    }

    val activeBuiltInTemplate = (selection as? ProviderListSelection.BuiltIn)?.template
    val activeSavedConnection: AiProviderConnection? = when (val current = selection) {
        is ProviderListSelection.BuiltIn -> matchedByPreset[current.template.kind]
        is ProviderListSelection.CustomSaved -> customConnections.firstOrNull { it.connectionId == current.connectionId }
        ProviderListSelection.NewCustom -> null
    }

    BoxWithConstraints(modifier = modifier.testTag("agent_connections_section")) {
        val wideSplit = maxWidth >= 520.dp
        if (wideSplit) {
            Row(Modifier.fillMaxSize()) {
                ProviderListRail(
                    builtIns = builtIns,
                    matchedByPreset = matchedByPreset,
                    customConnections = customConnections,
                    snapshot = snapshot,
                    selection = selection,
                    onSelect = { selection = it },
                    onAddCustom = { selection = ProviderListSelection.NewCustom },
                    modifier = Modifier.width(196.dp).fillMaxHeight(),
                )
                VerticalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)
                ProviderDetailWorkspace(
                    selection = selection,
                    builtInTemplate = activeBuiltInTemplate,
                    savedConnection = activeSavedConnection,
                    snapshot = snapshot,
                    controller = controller,
                    coroutineScope = coroutineScope,
                    onCustomCreated = { newId -> selection = ProviderListSelection.CustomSaved(newId) },
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                CompactProviderStrip(
                    builtIns = builtIns,
                    matchedByPreset = matchedByPreset,
                    customConnections = customConnections,
                    snapshot = snapshot,
                    selection = selection,
                    onSelect = { selection = it },
                    onAddCustom = { selection = ProviderListSelection.NewCustom },
                )
                HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)
                ProviderDetailWorkspace(
                    selection = selection,
                    builtInTemplate = activeBuiltInTemplate,
                    savedConnection = activeSavedConnection,
                    snapshot = snapshot,
                    controller = controller,
                    coroutineScope = coroutineScope,
                    onCustomCreated = { newId -> selection = ProviderListSelection.CustomSaved(newId) },
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
            }
        }
    }
}

/**
 * 渲染宽屏模式下的左侧服务商列表栏。
 *
 * @param builtIns 12 个内置常用厂商模板。
 * @param matchedByPreset 已匹配到内置模板的保存连接映射。
 * @param customConnections 未归属内置模板的自定义连接列表。
 * @param snapshot 当前工作区脱敏配置快照。
 * @param selection 当前选中项。
 * @param onSelect 切换服务商回调。
 * @param onAddCustom 进入新建自定义服务商表单的回调。
 * @param modifier 外部布局修饰符。
 */
@Composable
private fun ProviderListRail(
    builtIns: List<AiConnectionPresetTemplate>,
    matchedByPreset: Map<AiConnectionPresetKind, AiProviderConnection>,
    customConnections: List<AiProviderConnection>,
    snapshot: WorkspaceAgentConfigSnapshot,
    selection: ProviderListSelection,
    onSelect: (ProviderListSelection) -> Unit,
    onAddCustom: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .background(MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.65f))
            .verticalScroll(rememberScrollState())
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        if (!snapshot.readOnly) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(
                        if (selection == ProviderListSelection.NewCustom) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surface
                        },
                    )
                    .clickable(onClick = onAddCustom)
                    .testTag("conn_open_create")
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    painter = painterResource(Res.drawable.ic_plus),
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = stringResource(Res.string.agent_provider_add_custom),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }

        if (customConnections.isNotEmpty()) {
            Text(
                text = stringResource(Res.string.agent_providers_custom_group),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 8.dp, top = 8.dp, bottom = 2.dp),
            )
            customConnections.forEach { conn ->
                val ready = isConnectionReady(snapshot.credentialStatuses[conn.connectionId])
                val enabledCount = snapshot.config.models.count { it.connectionId == conn.connectionId && it.enabled }
                ProviderRailRow(
                    title = conn.name,
                    ready = ready,
                    modelCount = enabledCount,
                    selected = selection == ProviderListSelection.CustomSaved(conn.connectionId),
                    testTag = "conn_row_${conn.connectionId}",
                    onClick = { onSelect(ProviderListSelection.CustomSaved(conn.connectionId)) },
                )
            }
        }

        Text(
            text = stringResource(Res.string.agent_providers_builtin_group),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 8.dp, top = 8.dp, bottom = 2.dp),
        )
        builtIns.forEach { preset ->
            val saved = matchedByPreset[preset.kind]
            val ready = saved != null && isConnectionReady(snapshot.credentialStatuses[saved.connectionId])
            val enabledCount = saved?.let { conn ->
                snapshot.config.models.count { it.connectionId == conn.connectionId && it.enabled }
            } ?: 0
            ProviderRailRow(
                title = saved?.name ?: preset.defaultName,
                ready = ready,
                modelCount = enabledCount,
                selected = selection == ProviderListSelection.BuiltIn(preset),
                testTag = "conn_preset_${preset.kind.name.lowercase()}",
                onClick = { onSelect(ProviderListSelection.BuiltIn(preset)) },
            )
        }
    }
}

/**
 * 渲染服务商列表中的单条精简导航行。
 *
 * @param title 服务商显示名称。
 * @param ready 凭据是否已就绪。
 * @param modelCount 当前启用的模型数量。
 * @param selected 是否处于选中态。
 * @param testTag 自动化测试定位标识。
 * @param onClick 点击选中回调。
 */
@Composable
private fun ProviderRailRow(
    title: String,
    ready: Boolean,
    modelCount: Int,
    selected: Boolean,
    testTag: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(7.dp))
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
            .clickable(role = Role.Tab, onClick = onClick)
            .semantics { this.selected = selected }
            .testTag(testTag)
            .padding(horizontal = 9.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        TagloomStatusDot(active = ready)
        Text(
            text = title,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = if (selected || ready) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) {
                MaterialTheme.colorScheme.onPrimaryContainer
            } else {
                MaterialTheme.colorScheme.onSurface
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (modelCount > 0) {
            Text(
                text = modelCount.toString(),
                style = MaterialTheme.typography.labelSmall,
                color = if (selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
    }
}

/**
 * 渲染窄屏模式下顶部可横向滚动的服务商切换条。
 *
 * @param builtIns 12 个内置厂商模板。
 * @param matchedByPreset 已保存的内置连接映射。
 * @param customConnections 自定义连接列表。
 * @param snapshot 配置快照。
 * @param selection 当前选中项。
 * @param onSelect 选中回调。
 * @param onAddCustom 添加自定义服务商回调。
 */
@Composable
private fun CompactProviderStrip(
    builtIns: List<AiConnectionPresetTemplate>,
    matchedByPreset: Map<AiConnectionPresetKind, AiProviderConnection>,
    customConnections: List<AiProviderConnection>,
    snapshot: WorkspaceAgentConfigSnapshot,
    selection: ProviderListSelection,
    onSelect: (ProviderListSelection) -> Unit,
    onAddCustom: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!snapshot.readOnly) {
            TagloomSecondaryButton(
                text = "+ ${stringResource(Res.string.agent_provider_add_custom)}",
                onClick = onAddCustom,
                modifier = Modifier.testTag("conn_open_create"),
            )
        }
        customConnections.forEach { conn ->
            val isSelected = selection == ProviderListSelection.CustomSaved(conn.connectionId)
            TagloomMetaPill(
                text = conn.name,
                accent = isSelected,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable { onSelect(ProviderListSelection.CustomSaved(conn.connectionId)) }
                    .testTag("conn_row_${conn.connectionId}"),
            )
        }
        builtIns.forEach { preset ->
            val isSelected = selection == ProviderListSelection.BuiltIn(preset)
            TagloomMetaPill(
                text = matchedByPreset[preset.kind]?.name ?: preset.defaultName,
                accent = isSelected,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable { onSelect(ProviderListSelection.BuiltIn(preset)) }
                    .testTag("conn_preset_${preset.kind.name.lowercase()}"),
            )
        }
    }
}

/**
 * 渲染右侧单个服务商的连接表单（API Key、Base URL、协议、认证与测试）及其下属模型列表。
 *
 * @param selection 当前选中的服务商标识。
 * @param builtInTemplate 若选中内置厂商则为其预设模板。
 * @param savedConnection 对应的已保存连接对象（未保存时为空）。
 * @param snapshot 当前脱敏快照。
 * @param controller Agent 设置控制器。
 * @param coroutineScope 宿主会话协程作用域。
 * @param onCustomCreated 新建自定义连接保存成功后用于切换选中项的回调。
 * @param modifier 外部布局修饰符。
 */
@Composable
private fun ProviderDetailWorkspace(
    selection: ProviderListSelection,
    builtInTemplate: AiConnectionPresetTemplate?,
    savedConnection: AiProviderConnection?,
    snapshot: WorkspaceAgentConfigSnapshot,
    controller: WorkspaceAgentSettingsController,
    coroutineScope: CoroutineScope,
    onCustomCreated: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val formKey = Triple(selection, savedConnection?.connectionId, savedConnection?.baseUrl)
    val fallbackCustom = AiConnectionPresets.templateFor(AiConnectionPresetKind.OPENAI_COMPATIBLE)

    var nameInput by remember(formKey) {
        mutableStateOf(savedConnection?.name ?: builtInTemplate?.defaultName ?: fallbackCustom.defaultName)
    }
    var baseUrlInput by remember(formKey) {
        mutableStateOf(savedConnection?.baseUrl ?: builtInTemplate?.defaultBaseUrl ?: "")
    }
    var protocolInput by remember(formKey) {
        mutableStateOf(savedConnection?.protocol ?: builtInTemplate?.protocol ?: AiProtocolKind.OPENAI_CHAT_COMPLETIONS)
    }
    var authModeInput by remember(formKey) {
        mutableStateOf(savedConnection?.authMode ?: builtInTemplate?.authMode ?: AiAuthMode.KEYSTORE)
    }
    var envVarNameInput by remember(formKey) {
        mutableStateOf(savedConnection?.envVarName ?: builtInTemplate?.suggestedEnvVarName.orEmpty())
    }
    var syncEnvelopeInput by remember(formKey) {
        mutableStateOf(savedConnection?.syncKeyInEnvelope ?: false)
    }
    var apiKeyInput by remember(formKey) { mutableStateOf("") }
    var showApiKey by remember(formKey) { mutableStateOf(false) }

    val credStatus = savedConnection?.let { snapshot.credentialStatuses[it.connectionId] }
    val isReady = isConnectionReady(credStatus)
    val hasSavedKey = credStatus == WorkspaceAgentCredentialStatus.READY_LOCAL_KEYSTORE ||
        credStatus == WorkspaceAgentCredentialStatus.READY_SYNCED_ENVELOPE

    fun currentDraft(): WorkspaceConnectionSaveDraft = WorkspaceConnectionSaveDraft(
        connectionId = savedConnection?.connectionId ?: builtInTemplate?.suggestedConnectionId,
        name = nameInput.trim(),
        baseUrl = baseUrlInput.trim(),
        protocol = protocolInput,
        authMode = authModeInput,
        envVarName = envVarNameInput.trim().takeIf { authModeInput == AiAuthMode.ENV_VAR && it.isNotEmpty() },
        syncKeyInEnvelope = authModeInput == AiAuthMode.KEYSTORE && syncEnvelopeInput,
        newApiKeyInput = if (authModeInput == AiAuthMode.KEYSTORE) apiKeyInput else "",
    )

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 22.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        // 顶部服务商标题与就绪状态
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = when {
                        selection == ProviderListSelection.NewCustom -> stringResource(Res.string.agent_provider_custom_title)
                        else -> savedConnection?.name ?: builtInTemplate?.defaultName.orEmpty()
                    },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    TagloomMetaPill(text = protocolInput.localizedProtocolLabel(), accent = true)
                    TagloomMetaPill(
                        text = if (credStatus != null) {
                            credentialStatusLabel(credStatus, savedConnection.envVarName.orEmpty())
                        } else {
                            stringResource(Res.string.agent_provider_not_configured)
                        },
                        accent = isReady,
                    )
                }
            }
            if (savedConnection != null && !snapshot.readOnly) {
                TextButton(
                    onClick = {
                        coroutineScope.launch { controller.deleteConnection(savedConnection.connectionId) }
                    },
                    enabled = !controller.busy,
                    modifier = Modifier.testTag("conn_delete_${savedConnection.connectionId}"),
                ) {
                    Text(
                        text = stringResource(Res.string.agent_provider_remove),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }

        // 服务商连接配置卡片
        TagloomHairlineCard {
            Column(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                if (builtInTemplate == null || savedConnection != null) {
                    TagloomCompactTextField(
                        value = nameInput,
                        onValueChange = { nameInput = it },
                        label = stringResource(Res.string.agent_connection_name_label),
                        enabled = !snapshot.readOnly && !controller.busy,
                        fieldTestTag = "conn_name_input",
                    )
                }

                // 协议选择器（支持 4 大协议，含 Gemini 原生与 Anthropic 原生）
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(Res.string.agent_connection_protocol_label),
                        style = MaterialTheme.typography.labelMedium,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        val protocolOptions = listOf(
                            AiProtocolKind.GEMINI_NATIVE to "conn_protocol_gemini_native",
                            AiProtocolKind.OPENAI_RESPONSES to "conn_protocol_responses",
                            AiProtocolKind.ANTHROPIC_MESSAGES to "conn_protocol_anthropic_messages",
                            AiProtocolKind.OPENAI_CHAT_COMPLETIONS to "conn_protocol_chat_completions",
                        )
                        protocolOptions.forEach { (protocol, tag) ->
                            val selected = protocolInput == protocol
                            TagloomMetaPill(
                                text = protocol.localizedProtocolLabel(),
                                accent = selected,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable(enabled = !snapshot.readOnly && !controller.busy) {
                                        protocolInput = protocol
                                    }
                                    .testTag(tag),
                            )
                        }
                    }
                }

                // Base URL（内置默认预填，支持自定义反代，并提供一键恢复默认）
                TagloomCompactTextField(
                    value = baseUrlInput,
                    onValueChange = { baseUrlInput = it },
                    label = stringResource(Res.string.agent_connection_base_url_label),
                    placeholder = stringResource(Res.string.agent_provider_base_url_placeholder),
                    enabled = !snapshot.readOnly && !controller.busy,
                    fieldTestTag = "conn_base_url_input",
                    trailing = if (builtInTemplate != null &&
                        baseUrlInput.trim().trimEnd('/') != builtInTemplate.defaultBaseUrl.trimEnd('/') &&
                        !snapshot.readOnly
                    ) {
                        {
                            Text(
                                text = stringResource(Res.string.agent_provider_reset_url),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .clickable { baseUrlInput = builtInTemplate.defaultBaseUrl }
                                    .testTag("conn_reset_base_url"),
                            )
                        }
                    } else {
                        null
                    },
                )

                // 认证模式紧凑分段
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(Res.string.agent_connection_auth_label),
                        style = MaterialTheme.typography.labelMedium,
                    )
                    val authOptions = buildList {
                        add(Triple(AiAuthMode.KEYSTORE, stringResource(Res.string.agent_auth_keychain), "conn_auth_keystore"))
                        if (snapshot.supportsEnvironmentVariables || authModeInput == AiAuthMode.ENV_VAR) {
                            add(Triple(AiAuthMode.ENV_VAR, stringResource(Res.string.agent_auth_env_var), "conn_auth_env_var"))
                        }
                        add(Triple(AiAuthMode.NONE, stringResource(Res.string.agent_auth_none), "conn_auth_none"))
                    }
                    TagloomSegmentedControl(
                        options = authOptions,
                        selected = authModeInput,
                        onSelect = { authModeInput = it },
                        enabled = !snapshot.readOnly && !controller.busy,
                    )
                }

                when (authModeInput) {
                    AiAuthMode.KEYSTORE -> {
                        TagloomCompactTextField(
                            value = apiKeyInput,
                            onValueChange = { apiKeyInput = it },
                            label = stringResource(Res.string.agent_connection_api_key_label),
                            placeholder = stringResource(
                                if (hasSavedKey) {
                                    Res.string.agent_connection_api_key_saved_placeholder
                                } else {
                                    Res.string.agent_provider_api_key_placeholder
                                },
                            ),
                            secret = !showApiKey,
                            enabled = !snapshot.readOnly && !controller.busy,
                            fieldTestTag = "conn_api_key_input",
                            trailing = {
                                Text(
                                    text = stringResource(
                                        if (showApiKey) Res.string.agent_provider_hide_key else Res.string.agent_provider_show_key,
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.clickable { showApiKey = !showApiKey },
                                )
                            },
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Checkbox(
                                checked = syncEnvelopeInput,
                                onCheckedChange = { syncEnvelopeInput = it },
                                enabled = !snapshot.readOnly && !controller.busy,
                                modifier = Modifier.size(20.dp).testTag("conn_sync_envelope_checkbox"),
                            )
                            Text(
                                text = stringResource(Res.string.agent_connection_sync_envelope_label),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Text(
                            text = stringResource(Res.string.agent_connection_sync_envelope_warning),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    AiAuthMode.ENV_VAR -> {
                        TagloomCompactTextField(
                            value = envVarNameInput,
                            onValueChange = { envVarNameInput = it },
                            label = stringResource(Res.string.agent_connection_env_var_label),
                            placeholder = stringResource(Res.string.agent_provider_env_placeholder),
                            supportingText = stringResource(Res.string.agent_connection_env_var_hint),
                            enabled = !snapshot.readOnly && !controller.busy,
                            fieldTestTag = "conn_env_var_input",
                        )
                    }

                    AiAuthMode.NONE -> {
                        Text(
                            text = stringResource(Res.string.agent_connection_none_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                if (!snapshot.readOnly) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TagloomPrimaryButton(
                            text = stringResource(Res.string.agent_connection_save),
                            onClick = {
                                val draft = currentDraft()
                                val existingIdsBefore = snapshot.config.connections.map { it.connectionId }.toSet()
                                coroutineScope.launch {
                                    controller.saveConnection(draft) {
                                        apiKeyInput = ""
                                        if (selection == ProviderListSelection.NewCustom) {
                                            val created = controller.snapshot?.config?.connections
                                                ?.firstOrNull { it.connectionId !in existingIdsBefore }
                                            if (created != null) {
                                                onCustomCreated(created.connectionId)
                                            }
                                        }
                                    }
                                }
                            },
                            enabled = !controller.busy && nameInput.isNotBlank() && baseUrlInput.isNotBlank(),
                            modifier = Modifier.testTag("conn_save_button"),
                        )
                        TagloomSecondaryButton(
                            text = stringResource(Res.string.agent_connection_test),
                            onClick = {
                                val draft = currentDraft()
                                coroutineScope.launch { controller.testConnection(draft) }
                            },
                            enabled = !controller.testingConnection && !controller.busy &&
                                nameInput.isNotBlank() && baseUrlInput.isNotBlank(),
                            modifier = Modifier.testTag("conn_test_button"),
                        )
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }

        // 正下方紧接当前服务商的模型管理面板（无需跨区块滚动）
        AgentProviderModelsPanel(
            connection = savedConnection,
            builtInTemplate = builtInTemplate,
            connectionReady = isReady,
            snapshot = snapshot,
            controller = controller,
            coroutineScope = coroutineScope,
        )
    }
}

/**
 * 判断某连接的凭据状态是否已达到可直接发起推理或拉取模型的就绪条件。
 *
 * @param status 脱敏凭据状态；未保存连接为空。
 * @return 就绪时为真。
 */
private fun isConnectionReady(status: WorkspaceAgentCredentialStatus?): Boolean =
    status == WorkspaceAgentCredentialStatus.READY_LOCAL_KEYSTORE ||
        status == WorkspaceAgentCredentialStatus.READY_SYNCED_ENVELOPE ||
        status == WorkspaceAgentCredentialStatus.READY_ENV_VAR ||
        status == WorkspaceAgentCredentialStatus.READY_NONE

/**
 * 返回凭据状态的本地化提示文案。
 *
 * @param status 当前凭据状态。
 * @param envVarName 环境变量名（仅 `ENV_VAR` 模式使用）。
 * @return 本地化文案。
 */
@Composable
private fun credentialStatusLabel(
    status: WorkspaceAgentCredentialStatus,
    envVarName: String,
): String = when (status) {
    WorkspaceAgentCredentialStatus.READY_LOCAL_KEYSTORE -> stringResource(Res.string.agent_cred_ready_local)
    WorkspaceAgentCredentialStatus.READY_SYNCED_ENVELOPE -> stringResource(Res.string.agent_cred_ready_synced)
    WorkspaceAgentCredentialStatus.READY_ENV_VAR -> stringResource(Res.string.agent_cred_ready_env, envVarName)
    WorkspaceAgentCredentialStatus.READY_NONE -> stringResource(Res.string.agent_cred_ready_none)
    WorkspaceAgentCredentialStatus.MISSING_LOCAL_KEY -> stringResource(Res.string.agent_cred_missing_local)
    WorkspaceAgentCredentialStatus.MISSING_ENV_VAR,
    WorkspaceAgentCredentialStatus.ENV_VAR_UNSUPPORTED -> stringResource(Res.string.agent_cred_missing_env, envVarName)
}
