package com.oruke.tagloom.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.oruke.tagloom.core.ai.AgentReadToolCatalog
import com.oruke.tagloom.core.ai.AgentToolTrace
import com.oruke.tagloom.core.ai.AgentToolTraceStatus
import com.oruke.tagloom.core.ai.AgentTurnStage
import com.oruke.tagloom.core.ai.AgentWebSource
import com.oruke.tagloom.core.ai.AgentWebToolCatalog
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import tagloom.app.shared.generated.resources.Res
import tagloom.app.shared.generated.resources.agent_msg_thinking_title
import tagloom.app.shared.generated.resources.agent_stage_connecting
import tagloom.app.shared.generated.resources.agent_stage_generating
import tagloom.app.shared.generated.resources.agent_stage_thinking
import tagloom.app.shared.generated.resources.agent_stage_tool_preparing
import tagloom.app.shared.generated.resources.agent_stage_tool_running
import tagloom.app.shared.generated.resources.agent_web_sources_title
import tagloom.app.shared.generated.resources.ic_globe

/**
 * 渲染助手回合的实时执行过程时间线（思考过程 + 逐步工具调用轨迹与耗时）。
 *
 * 交互遵循 DeepSeek / Cursor / Claude 节奏：
 * 1. 流式执行期间自动展开，实时展示当前阶段呼吸指示点、流动思考文本与每步工具状态；
 * 2. 正文生成结束（`isStreaming` 变为 `false`）后，若用户未手动操作过折叠状态，则自动收起为精炼一行摘要条，随时可点开复查。
 *
 * @param messageId 当前消息唯一 ID。
 * @param isStreaming 是否正处于流式推理中。
 * @param stage 当前流式阶段。
 * @param activeToolLabel 当前准备或执行中工具的中文动态描述。
 * @param thinkingSummary 思考推理摘要文本。
 * @param toolTraces 工具调用轨迹列表（可含进行中 `RUNNING` 步）。
 */
@Composable
internal fun AgentExecutionTimelineCard(
    messageId: String,
    isStreaming: Boolean,
    stage: AgentTurnStage,
    activeToolLabel: String?,
    thinkingSummary: String,
    toolTraces: List<AgentToolTrace>,
) {
    val hasProcessContent = isStreaming || thinkingSummary.isNotBlank() || toolTraces.isNotEmpty()
    if (!hasProcessContent) return

    var userToggled by remember(messageId) { mutableStateOf(false) }
    var expanded by remember(messageId) { mutableStateOf(isStreaming) }
    LaunchedEffect(isStreaming, toolTraces.size, thinkingSummary.isNotEmpty()) {
        if (!userToggled) {
            // 执行期间实时展开，回合结束后自动折叠为精炼一行摘要，不遮挡最终回复正文
            expanded = isStreaming
        }
    }

    val headerLabel = buildExecutionHeaderLabel(
        isStreaming = isStreaming,
        stage = stage,
        activeToolLabel = activeToolLabel,
        thinkingSummary = thinkingSummary,
        toolTraces = toolTraces,
    )
    val hasExpandableDetails = thinkingSummary.isNotBlank() || toolTraces.isNotEmpty()
    val pulseAlpha = rememberPulseAlpha(active = isStreaming)
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val successColor = if (isDark) TagloomSemanticColors.SuccessDark else TagloomSemanticColors.SuccessLight

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (hasExpandableDetails) {
                    Modifier.clickable {
                        userToggled = true
                        expanded = !expanded
                    }
                } else {
                    Modifier
                },
            )
            .testTag("agent-trajectory-strip-$messageId"),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 11.dp, vertical = 8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .alpha(if (isStreaming) pulseAlpha else 1f)
                        .clip(CircleShape)
                        .background(
                            if (isStreaming) MaterialTheme.colorScheme.primary else successColor,
                        ),
                )
                Text(
                    text = headerLabel,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (isStreaming) FontWeight.Medium else FontWeight.Normal,
                    color = if (isStreaming) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (hasExpandableDetails) {
                    Text(
                        text = if (expanded) "▴" else "▾",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            AnimatedVisibility(visible = expanded && hasExpandableDetails) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)

                    if (toolTraces.isNotEmpty()) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            toolTraces.forEach { trace ->
                                ExecutionTraceRow(
                                    trace = trace,
                                    pulseAlpha = pulseAlpha,
                                    successColor = successColor,
                                )
                            }
                        }
                    }

                    if (thinkingSummary.isNotBlank()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(6.dp))
                                .background(MaterialTheme.colorScheme.surface)
                                .padding(horizontal = 9.dp, vertical = 7.dp)
                                .testTag("agent-thinking-strip-$messageId"),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = stringResource(Res.string.agent_msg_thinking_title),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            val scrollState = rememberScrollState()
                            LaunchedEffect(thinkingSummary.length, isStreaming) {
                                if (isStreaming) {
                                    scrollState.scrollTo(scrollState.maxValue)
                                }
                            }
                            Text(
                                text = thinkingSummary,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 170.dp)
                                    .verticalScroll(scrollState),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * 渲染单条工具执行时间线项：状态圆点/符号 + 中文动作摘要 + 可选脱敏详情 + 毫秒/秒耗时。
 *
 * @param trace 单条工具轨迹。
 * @param pulseAlpha 进行中状态的呼吸透明度。
 * @param successColor 成功状态色。
 */
@Composable
private fun ExecutionTraceRow(
    trace: AgentToolTrace,
    pulseAlpha: Float,
    successColor: androidx.compose.ui.graphics.Color,
) {
    val (glyph, tint) = when (trace.status) {
        AgentToolTraceStatus.RUNNING -> "●" to MaterialTheme.colorScheme.primary
        AgentToolTraceStatus.SUCCEEDED -> "✓" to successColor
        AgentToolTraceStatus.FAILED -> "✕" to MaterialTheme.colorScheme.error
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Text(
            text = glyph,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = tint,
            modifier = Modifier.alpha(if (trace.status == AgentToolTraceStatus.RUNNING) pulseAlpha else 1f),
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                text = trace.summary,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            val detailText = trace.detail
            if (!detailText.isNullOrBlank()) {
                Text(
                    text = detailText,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        trace.durationMillis?.let { ms ->
            Text(
                text = formatTraceDuration(ms),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * 渲染助手回复底部的独立联网来源外链胶囊列表，与本地笔记 `[1]` 角标形成清晰视觉区分。
 *
 * @param messageId 所属消息 ID。
 * @param webSources 本回合联网工具真实读取到的公开网页来源。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AgentWebSourcesBar(
    messageId: String,
    webSources: List<AgentWebSource>,
) {
    val safeSources = remember(webSources) {
        webSources.filter { AgentWebToolCatalog.isSafeExternalWebUrl(it.url) }.distinctBy { it.url }
    }
    if (safeSources.isEmpty()) return

    val uriHandler = LocalUriHandler.current
    Column(
        modifier = Modifier.fillMaxWidth().testTag("agent-web-sources-$messageId"),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = stringResource(Res.string.agent_web_sources_title, safeSources.size),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            safeSources.forEachIndexed { idx, source ->
                Surface(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { runCatching { uriHandler.openUri(source.url) } }
                        .testTag("agent-web-source-chip-$messageId-$idx"),
                    shape = RoundedCornerShape(6.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(
                            painter = painterResource(Res.drawable.ic_globe),
                            contentDescription = null,
                            modifier = Modifier.size(12.dp),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = source.domain,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                        )
                        val titleSnippet = source.title.trim()
                        if (titleSnippet.isNotEmpty() && !titleSnippet.equals(source.domain, ignoreCase = true)) {
                            Text(
                                text = "· ${titleSnippet.take(22)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text(
                            text = "↗",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        }
    }
}

/**
 * 组合执行过程卡片顶部的单行状态或总结文案。
 *
 * @param isStreaming 是否正在流式执行。
 * @param stage 当前流式阶段。
 * @param activeToolLabel 当前准备/执行工具的友好标签。
 * @param thinkingSummary 思考文本。
 * @param toolTraces 工具轨迹列表。
 * @return 单行中文标题。
 */
@Composable
private fun buildExecutionHeaderLabel(
    isStreaming: Boolean,
    stage: AgentTurnStage,
    activeToolLabel: String?,
    thinkingSummary: String,
    toolTraces: List<AgentToolTrace>,
): String {
    if (isStreaming) {
        return when (stage) {
            AgentTurnStage.CONNECTING -> stringResource(Res.string.agent_stage_connecting)
            AgentTurnStage.THINKING -> stringResource(Res.string.agent_stage_thinking)
            AgentTurnStage.TOOL_PREPARING -> activeToolLabel ?: stringResource(Res.string.agent_stage_tool_preparing)
            AgentTurnStage.TOOL_RUNNING -> activeToolLabel ?: stringResource(Res.string.agent_stage_tool_running)
            AgentTurnStage.GENERATING -> stringResource(Res.string.agent_stage_generating)
        }
    }
    val traceSummary = AgentReadToolCatalog.summarizeTrajectory(toolTraces)
    return when {
        thinkingSummary.isNotBlank() && traceSummary.isNotEmpty() ->
            "${stringResource(Res.string.agent_msg_thinking_title)} · $traceSummary"
        traceSummary.isNotEmpty() -> traceSummary
        else -> stringResource(Res.string.agent_msg_thinking_title)
    }
}

/**
 * 在流式进行期间提供轻柔的呼吸脉冲透明度动画，空闲时固定返回 `1f` 零动画开销。
 *
 * @param active 是否激活呼吸动画。
 * @return 当前帧透明度。
 */
@Composable
private fun rememberPulseAlpha(active: Boolean): Float {
    if (!active) return 1f
    val transition = rememberInfiniteTransition(label = "agent-stage-pulse")
    val alpha by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 720),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "agent-stage-pulse-alpha",
    )
    return alpha
}

/**
 * 将单步工具耗时毫秒数格式化为紧凑易读文本（`< 1s` 显示 `ms`，否则保留 1 位小数秒）。
 *
 * @param millis 耗时毫秒数。
 * @return 紧凑时长文本。
 */
private fun formatTraceDuration(millis: Long): String = if (millis < 1_000L) {
    "${millis}ms"
} else {
    val tenths = (millis / 100L).toInt()
    "${tenths / 10}.${tenths % 10}s"
}
