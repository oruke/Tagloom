package com.oruke.tagloom.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.oruke.tagloom.core.ai.AiProtocolKind
import kotlinx.coroutines.CoroutineScope
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import tagloom.app.shared.generated.resources.*

/**
 * 标识「AI 与模型」设置面板内的顶部分段子页。
 */
private enum class AgentSettingsSubTab {
    /** 服务商连接与模型列表主工作区（Cherry Studio 风格）。 */
    PROVIDERS_AND_MODELS,

    /** 默认模型、检索范围、80% 自动压缩与单轮护栏偏好。 */
    PREFERENCES,
}

/**
 * 渲染工作区「AI 与模型」设置面板，采用「服务商与模型 / Agent 偏好」轻量分段架构。
 *
 * @param controller 已解锁会话的 Agent 配置状态与异步动作控制器。
 * @param coroutineScope 宿主会话协程作用域，确保表单提交跨越局部重组。
 * @param onBack 独立页面模式下返回上一级的回调。
 * @param embeddedInModal 是否内嵌在设置中心双栏模态窗内；为真时省略重复的顶部返回栏。
 */
@Composable
internal fun AgentSettingsScreen(
    controller: WorkspaceAgentSettingsController,
    coroutineScope: CoroutineScope,
    onBack: () -> Unit,
    embeddedInModal: Boolean = false,
) {
    LaunchedEffect(controller) {
        controller.ensureLoaded()
    }

    var activeTab by remember { mutableStateOf(AgentSettingsSubTab.PROVIDERS_AND_MODELS) }
    val snapshot = controller.snapshot
    val isAnyOperationActive = controller.busy ||
        controller.testingConnection ||
        controller.fetchingModelsConnectionId != null ||
        controller.probingModelId != null

    Surface(
        modifier = Modifier.fillMaxSize().testTag("agent_settings_screen"),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column(Modifier.fillMaxSize()) {
            if (!embeddedInModal) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.size(32.dp).testTag("agent_settings_back"),
                    ) {
                        Icon(
                            painter = painterResource(Res.drawable.ic_arrow_back),
                            contentDescription = stringResource(Res.string.agent_settings_back),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    Text(
                        text = stringResource(Res.string.agent_settings_title),
                        style = MaterialTheme.typography.titleLarge,
                    )
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }

            if (isAnyOperationActive) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }

            // 顶部子页分段栏与简短说明
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                TagloomSegmentedControl(
                    options = listOf(
                        Triple(
                            AgentSettingsSubTab.PROVIDERS_AND_MODELS,
                            stringResource(Res.string.agent_tab_providers),
                            "agent_tab_providers",
                        ),
                        Triple(
                            AgentSettingsSubTab.PREFERENCES,
                            stringResource(Res.string.agent_tab_preferences),
                            "agent_tab_preferences",
                        ),
                    ),
                    selected = activeTab,
                    onSelect = { activeTab = it },
                )
            }

            controller.statusCode?.let { code ->
                Box(Modifier.padding(horizontal = 20.dp, vertical = 4.dp)) {
                    TagloomInlineBanner(
                        text = localizedAgentStatus(code),
                        isError = false,
                        modifier = Modifier
                            .semantics { liveRegion = LiveRegionMode.Polite }
                            .testTag("agent_settings_status_banner"),
                    )
                }
            }

            controller.errorCode?.let { code ->
                Box(Modifier.padding(horizontal = 20.dp, vertical = 4.dp)) {
                    TagloomInlineBanner(
                        text = localizedAgentError(code),
                        isError = true,
                        modifier = Modifier
                            .semantics { liveRegion = LiveRegionMode.Polite }
                            .testTag("agent_settings_error_banner"),
                    )
                }
            }

            HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)

            if (snapshot != null) {
                when (activeTab) {
                    AgentSettingsSubTab.PROVIDERS_AND_MODELS -> {
                        AgentConnectionSettingsSection(
                            snapshot = snapshot,
                            controller = controller,
                            coroutineScope = coroutineScope,
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                        )
                    }

                    AgentSettingsSubTab.PREFERENCES -> {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 24.dp, vertical = 18.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            AgentPreferencesSettingsSection(
                                snapshot = snapshot,
                                controller = controller,
                                coroutineScope = coroutineScope,
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * 渲染紧凑型模型或连接状态徽章标签。
 *
 * @param text 标签文案。
 * @param highlighted 是否使用主色容器强调展示。
 * @param modifier 外部修饰符。
 */
@Composable
internal fun AgentStatusBadge(
    text: String,
    highlighted: Boolean = false,
    modifier: Modifier = Modifier,
) {
    TagloomMetaPill(
        text = text,
        accent = highlighted,
        modifier = modifier.semantics(mergeDescendants = true) {},
    )
}

/**
 * 将底层流式协议枚举转换为界面展示的紧凑中文或英文名称。
 *
 * @return 本地化协议标签文本。
 */
@Composable
internal fun AiProtocolKind.localizedProtocolLabel(): String = stringResource(
    when (this) {
        AiProtocolKind.OPENAI_RESPONSES -> Res.string.agent_protocol_responses
        AiProtocolKind.OPENAI_CHAT_COMPLETIONS -> Res.string.agent_protocol_chat_completions
        AiProtocolKind.GEMINI_NATIVE -> Res.string.agent_protocol_gemini_native
        AiProtocolKind.ANTHROPIC_MESSAGES -> Res.string.agent_protocol_anthropic_messages
    },
)

/**
 * 将控制器产出的非敏感成功状态码转换为当前语言资源文本。
 *
 * @param code 成功状态标识码。
 * @return 本地化提示文案。
 */
@Composable
private fun localizedAgentStatus(code: String): String = when (code) {
    "connection_saved" -> stringResource(Res.string.agent_status_connection_saved)
    "connection_deleted" -> stringResource(Res.string.agent_status_connection_deleted)
    "connection_ok" -> stringResource(Res.string.agent_status_connection_ok)
    "models_fetched" -> stringResource(Res.string.agent_status_models_fetched)
    "models_empty" -> stringResource(Res.string.agent_status_models_empty)
    "model_saved" -> stringResource(Res.string.agent_status_model_saved)
    "model_deleted" -> stringResource(Res.string.agent_status_model_deleted)
    "probe_verified" -> stringResource(Res.string.agent_status_probe_verified)
    "probe_chat_only" -> stringResource(Res.string.agent_status_probe_chat_only)
    "preferences_saved" -> stringResource(Res.string.agent_status_preferences_saved)
    else -> stringResource(Res.string.agent_status_model_saved)
}

/**
 * 将控制器产出的脱敏错误分类码转换为当前语言资源文本。
 *
 * @param code 错误分类标识码。
 * @return 本地化错误提示文案。
 */
@Composable
private fun localizedAgentError(code: String): String = when (code) {
    "auth" -> stringResource(Res.string.agent_error_auth)
    "rate_limit" -> stringResource(Res.string.agent_error_rate_limit)
    "endpoint" -> stringResource(Res.string.agent_error_endpoint)
    "network" -> stringResource(Res.string.agent_error_network)
    "validation" -> stringResource(Res.string.agent_error_validation)
    else -> stringResource(Res.string.agent_error_generic)
}
