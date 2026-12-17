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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.oruke.tagloom.core.ai.AgentExecutionStep
import com.oruke.tagloom.core.ai.AgentExecutionStepKind
import com.oruke.tagloom.core.ai.AgentReadToolCatalog
import com.oruke.tagloom.core.ai.AgentToolCategory
import com.oruke.tagloom.core.ai.AgentToolTrace
import com.oruke.tagloom.core.ai.AgentToolTraceStatus
import com.oruke.tagloom.core.ai.AgentTurnStage
import com.oruke.tagloom.core.ai.AgentWebSource
import com.oruke.tagloom.core.ai.AgentWebToolCatalog
import com.oruke.tagloom.core.model.ObjectId
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import tagloom.app.shared.generated.resources.Res
import tagloom.app.shared.generated.resources.agent_msg_thinking_title
import tagloom.app.shared.generated.resources.agent_stage_connecting
import tagloom.app.shared.generated.resources.agent_stage_connecting_elapsed
import tagloom.app.shared.generated.resources.agent_stage_generating
import tagloom.app.shared.generated.resources.agent_stage_retrying_elapsed
import tagloom.app.shared.generated.resources.agent_stage_retrying_no_elapsed
import tagloom.app.shared.generated.resources.agent_stage_thinking
import tagloom.app.shared.generated.resources.agent_stage_tool_preparing
import tagloom.app.shared.generated.resources.agent_stage_tool_running
import tagloom.app.shared.generated.resources.agent_stage_waiting_first_token_elapsed
import tagloom.app.shared.generated.resources.agent_timeline_parallel_badge
import tagloom.app.shared.generated.resources.agent_timeline_summary_thought
import tagloom.app.shared.generated.resources.agent_timeline_thinking_step
import tagloom.app.shared.generated.resources.agent_web_sources_title
import tagloom.app.shared.generated.resources.ic_book
import tagloom.app.shared.generated.resources.ic_bulb
import tagloom.app.shared.generated.resources.ic_diff
import tagloom.app.shared.generated.resources.ic_globe
import tagloom.app.shared.generated.resources.ic_menu
import tagloom.app.shared.generated.resources.ic_search
import tagloom.app.shared.generated.resources.ic_sparkle

/**
 * 渲染助手回合的极简左竖线执行过程时间轴（无厚重外框，按真实时序交错呈现深度思考与单步/并行工具组）。
 *
 * 交互节奏：
 * 1. 流式执行期间自动展开，突出展示当前活动步骤；
 * 2. 回合结束后若用户未手动操作，自动折叠为清爽一行摘要条（如 `✦ 已思考 · 检索 2 步 · 1.4s ▾`）；
 * 3. 单击每步工具或思考节点支持手风琴展开参数摘要、脱敏详情与可点击跳转的关联笔记胶囊。
 *
 * @param messageId 当前消息唯一 ID。
 * @param isStreaming 是否正处于流式推理中。
 * @param stage 当前流式阶段。
 * @param activeToolLabel 当前准备或执行中工具的中文动态描述。
 * @param thinkingSummary 思考推理摘要文本（兼容历史快照兜底）。
 * @param toolTraces 工具调用轨迹列表（兼容历史快照兜底）。
 * @param executionSteps 按真实时序交错记录的执行步骤列表。
 * @param retryAttempt 首字前自动重试当前序号（`0` 表示非重试态）。
 * @param retryMaxAttempts 首字前自动重试最大次数。
 * @param retryReasonCode 触发自动重试的脱敏原因编码。
 * @param onJumpToNote 点击步骤关联笔记胶囊时的跳转回调。
 */
@Composable
internal fun AgentExecutionTimelineCard(
    messageId: String,
    isStreaming: Boolean,
    stage: AgentTurnStage,
    activeToolLabel: String?,
    thinkingSummary: String,
    toolTraces: List<AgentToolTrace>,
    executionSteps: List<AgentExecutionStep> = emptyList(),
    retryAttempt: Int = 0,
    retryMaxAttempts: Int = 0,
    retryReasonCode: String? = null,
    onJumpToNote: ((ObjectId) -> Unit)? = null,
) {
    val resolvedSteps = remember(executionSteps, thinkingSummary, toolTraces) {
        resolveDisplaySteps(executionSteps, thinkingSummary, toolTraces)
    }
    val hasProcessContent = isStreaming || resolvedSteps.isNotEmpty()
    if (!hasProcessContent) return

    var userToggled by remember(messageId) { mutableStateOf(false) }
    var expanded by remember(messageId) { mutableStateOf(isStreaming) }
    var waitElapsedSeconds by remember(messageId, stage, retryAttempt) { mutableStateOf(0) }
    LaunchedEffect(isStreaming, resolvedSteps.size) {
        if (!userToggled) {
            expanded = isStreaming
        }
    }
    // 仅在等待连接首字或自动退避重试期间按秒推进读秒，切入思考/工具/正文后自动停止零开销
    LaunchedEffect(isStreaming, stage, retryAttempt) {
        waitElapsedSeconds = 0
        if (isStreaming && (stage == AgentTurnStage.CONNECTING || stage == AgentTurnStage.RETRYING)) {
            while (true) {
                delay(1_000L)
                waitElapsedSeconds += 1
            }
        }
    }

    val headerLabel = buildExecutionHeaderLabel(
        isStreaming = isStreaming,
        stage = stage,
        activeToolLabel = activeToolLabel,
        thinkingSummary = thinkingSummary,
        toolTraces = toolTraces,
        steps = resolvedSteps,
        waitElapsedSeconds = waitElapsedSeconds,
        retryAttempt = retryAttempt,
        retryMaxAttempts = retryMaxAttempts,
        retryReasonCode = retryReasonCode,
    )
    val hasExpandableDetails = resolvedSteps.isNotEmpty()
    val pulseAlpha = rememberPulseAlpha(active = isStreaming)
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val successColor = if (isDark) TagloomSemanticColors.SuccessDark else TagloomSemanticColors.SuccessLight
    val railColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.72f)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("agent-trajectory-strip-$messageId"),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        // 1. 极简无边框顶部摘要条（悬停感柔和，不打断对话阅读流）
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(6.dp))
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
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .alpha(if (isStreaming) pulseAlpha else 1f)
                    .clip(CircleShape)
                    .background(if (isStreaming) MaterialTheme.colorScheme.primary else successColor),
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

        // 2. 展开态：极简左侧 1.5dp 柔灰竖线 + 真实交错的思考/工具步骤流（采用 drawBehind 零 Intrinsic 冲突）
        AnimatedVisibility(visible = expanded && hasExpandableDetails) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 7.dp, top = 2.dp, bottom = 4.dp)
                    .drawBehind {
                        drawRect(
                            color = railColor,
                            topLeft = Offset.Zero,
                            size = Size(width = 1.5.dp.toPx(), height = size.height),
                        )
                    }
                    .padding(start = 11.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                resolvedSteps.forEachIndexed { idx, step ->
                    val isLatestStep = idx == resolvedSteps.lastIndex
                    when (step.kind) {
                        AgentExecutionStepKind.THINKING -> {
                            ThinkingRailStepNode(
                                messageId = messageId,
                                step = step,
                                isLiveActive = isStreaming && isLatestStep && stage == AgentTurnStage.THINKING,
                                isFirstThinking = resolvedSteps.indexOfFirst { it.kind == AgentExecutionStepKind.THINKING } == idx,
                            )
                        }
                        AgentExecutionStepKind.TOOL_GROUP -> {
                            ToolGroupRailStepNode(
                                step = step,
                                pulseAlpha = pulseAlpha,
                                successColor = successColor,
                                onJumpToNote = onJumpToNote,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 渲染时间轴上的单个「深度思考」手风琴节点（流式进行中自动展开实时推理，结束后默认折叠为精炼首行）。 */
@Composable
private fun ThinkingRailStepNode(
    messageId: String,
    step: AgentExecutionStep,
    isLiveActive: Boolean,
    isFirstThinking: Boolean,
) {
    var detailExpanded by remember(step.id) { mutableStateOf(isLiveActive) }
    LaunchedEffect(isLiveActive) {
        if (isLiveActive) detailExpanded = true
    }

    val snippet = remember(step.thinkingText) {
        step.thinkingText.replace(Regex("\\s+"), " ").trim()
    }
    val tagModifier = if (isFirstThinking) {
        Modifier.testTag("agent-thinking-strip-$messageId")
    } else {
        Modifier
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(tagModifier),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(4.dp))
                .clickable { detailExpanded = !detailExpanded }
                .padding(vertical = 1.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                painter = painterResource(Res.drawable.ic_sparkle),
                contentDescription = null,
                modifier = Modifier.size(12.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
            )
            Text(
                text = stringResource(Res.string.agent_timeline_thinking_step),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!detailExpanded && snippet.isNotEmpty()) {
                Text(
                    text = "· $snippet",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.labelSmall.copy(fontStyle = FontStyle.Italic),
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            } else {
                Box(Modifier.weight(1f))
            }
            step.durationMillis?.let { ms ->
                Text(
                    text = formatTraceDuration(ms),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline,
                )
            }
            Text(
                text = if (detailExpanded) "▴" else "▾",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.outline,
            )
        }

        AnimatedVisibility(visible = detailExpanded && step.thinkingText.isNotBlank()) {
            val scrollState = rememberScrollState()
            LaunchedEffect(step.thinkingText.length, isLiveActive) {
                if (isLiveActive) {
                    scrollState.scrollTo(scrollState.maxValue)
                }
            }
            Text(
                text = step.thinkingText,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 18.dp, top = 2.dp, bottom = 2.dp)
                    .heightIn(max = 160.dp)
                    .verticalScroll(scrollState),
                style = MaterialTheme.typography.bodySmall.copy(fontStyle = FontStyle.Italic),
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
            )
        }
    }
}

/** 渲染时间轴上的单步或并行工具调用组（多调用并发时附轻巧「并行 N 项」标签，每项可独立点击展开详情与笔记链接）。 */
@Composable
private fun ToolGroupRailStepNode(
    step: AgentExecutionStep,
    pulseAlpha: Float,
    successColor: Color,
    onJumpToNote: ((ObjectId) -> Unit)?,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (step.traces.size > 1) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = RoundedCornerShape(4.dp),
                ) {
                    Text(
                        text = stringResource(Res.string.agent_timeline_parallel_badge, step.traces.size),
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                step.durationMillis?.let { ms ->
                    Text(
                        text = formatTraceDuration(ms),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.outline,
                    )
                }
            }
        }
        step.traces.forEach { trace ->
            ToolTraceRailRow(
                trace = trace,
                pulseAlpha = pulseAlpha,
                successColor = successColor,
                onJumpToNote = onJumpToNote,
            )
        }
    }
}

/** 渲染单条工具执行行：语义分类图标 + 中文摘要 + 状态/耗时 + 点击展开参数与可跳转关联笔记胶囊。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ToolTraceRailRow(
    trace: AgentToolTrace,
    pulseAlpha: Float,
    successColor: Color,
    onJumpToNote: ((ObjectId) -> Unit)?,
) {
    val hasInspectableDetails = !trace.argumentPreview.isNullOrBlank() ||
        !trace.detail.isNullOrBlank() ||
        trace.targetNotes.isNotEmpty()
    var rowExpanded by remember(trace.callId) { mutableStateOf(false) }

    val statusColor = when (trace.status) {
        AgentToolTraceStatus.RUNNING -> MaterialTheme.colorScheme.primary
        AgentToolTraceStatus.SUCCEEDED -> successColor
        AgentToolTraceStatus.FAILED -> MaterialTheme.colorScheme.error
    }
    val categoryIcon = resolveToolCategoryIcon(trace.category, trace.toolName)

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(4.dp))
                .then(
                    if (hasInspectableDetails) {
                        Modifier.clickable { rowExpanded = !rowExpanded }
                    } else {
                        Modifier
                    },
                )
                .padding(vertical = 1.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                painter = painterResource(categoryIcon),
                contentDescription = null,
                modifier = Modifier
                    .size(13.dp)
                    .alpha(if (trace.status == AgentToolTraceStatus.RUNNING) pulseAlpha else 1f),
                tint = if (trace.status == AgentToolTraceStatus.SUCCEEDED) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    statusColor
                },
            )
            Text(
                text = trace.summary,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.labelSmall,
                color = if (trace.status == AgentToolTraceStatus.FAILED) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                maxLines = if (rowExpanded) 3 else 1,
                overflow = TextOverflow.Ellipsis,
            )
            trace.durationMillis?.let { ms ->
                Text(
                    text = formatTraceDuration(ms),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline,
                )
            }
            if (trace.status == AgentToolTraceStatus.FAILED) {
                Text(
                    text = "✕",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }

        AnimatedVisibility(visible = rowExpanded && hasInspectableDetails) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 19.dp, bottom = 2.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                trace.argumentPreview?.takeIf(String::isNotBlank)?.let { args ->
                    Text(
                        text = args,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                trace.detail?.takeIf(String::isNotBlank)?.let { detail ->
                    Text(
                        text = detail,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                    )
                }
                if (trace.targetNotes.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        trace.targetNotes.forEach { link ->
                            Surface(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .then(
                                        if (onJumpToNote != null) {
                                            Modifier.clickable { onJumpToNote(link.noteId) }
                                        } else {
                                            Modifier
                                        },
                                    )
                                    .testTag("agent-trace-note-link-${link.noteId.value}"),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                shape = RoundedCornerShape(4.dp),
                                border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant),
                            ) {
                                Text(
                                    text = "📄 ${link.title}",
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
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

/** 优先使用真实交错记录的 [executionSteps]；历史旧快照自动兼容降级为思考 + 工具组步骤。 */
private fun resolveDisplaySteps(
    executionSteps: List<AgentExecutionStep>,
    thinkingSummary: String,
    toolTraces: List<AgentToolTrace>,
): List<AgentExecutionStep> {
    if (executionSteps.isNotEmpty()) return executionSteps
    return buildList {
        if (thinkingSummary.isNotBlank()) {
            add(
                AgentExecutionStep(
                    id = "legacy-thinking",
                    kind = AgentExecutionStepKind.THINKING,
                    thinkingText = thinkingSummary.trim(),
                ),
            )
        }
        if (toolTraces.isNotEmpty()) {
            add(
                AgentExecutionStep(
                    id = "legacy-tools",
                    kind = AgentExecutionStepKind.TOOL_GROUP,
                    traces = toolTraces,
                ),
            )
        }
    }
}

/** 将工具语义分类映射为统一的极简线框图标资源。 */
private fun resolveToolCategoryIcon(
    category: AgentToolCategory,
    toolName: String,
): DrawableResource {
    val resolved = if (category == AgentToolCategory.OTHER) {
        AgentReadToolCatalog.categorizeTool(toolName)
    } else {
        category
    }
    return when (resolved) {
        AgentToolCategory.SEARCH -> Res.drawable.ic_search
        AgentToolCategory.READ -> Res.drawable.ic_book
        AgentToolCategory.OUTLINE -> Res.drawable.ic_menu
        AgentToolCategory.MEMORY -> Res.drawable.ic_bulb
        AgentToolCategory.WRITE -> Res.drawable.ic_diff
        AgentToolCategory.WEB -> Res.drawable.ic_globe
        AgentToolCategory.OTHER -> Res.drawable.ic_sparkle
    }
}

/** 组合执行时间轴顶部的一行实时阶段（含首字等待读秒与自动重试原因）或完成态精炼摘要（含总耗时）。 */
@Composable
private fun buildExecutionHeaderLabel(
    isStreaming: Boolean,
    stage: AgentTurnStage,
    activeToolLabel: String?,
    thinkingSummary: String,
    toolTraces: List<AgentToolTrace>,
    steps: List<AgentExecutionStep>,
    waitElapsedSeconds: Int,
    retryAttempt: Int,
    retryMaxAttempts: Int,
    retryReasonCode: String?,
): String {
    if (isStreaming) {
        return when (stage) {
            AgentTurnStage.CONNECTING -> when {
                waitElapsedSeconds >= SLOW_FIRST_TOKEN_THRESHOLD_SECONDS ->
                    stringResource(Res.string.agent_stage_waiting_first_token_elapsed, waitElapsedSeconds)
                waitElapsedSeconds >= 1 ->
                    stringResource(Res.string.agent_stage_connecting_elapsed, waitElapsedSeconds)
                else -> stringResource(Res.string.agent_stage_connecting)
            }
            AgentTurnStage.RETRYING -> {
                val reasonLabel = formatLocalizedRetryReason(retryReasonCode)
                val attempt = retryAttempt.coerceAtLeast(1)
                val maxAttempts = retryMaxAttempts.coerceAtLeast(attempt)
                if (waitElapsedSeconds >= 1) {
                    stringResource(
                        Res.string.agent_stage_retrying_elapsed,
                        reasonLabel,
                        attempt,
                        maxAttempts,
                        waitElapsedSeconds,
                    )
                } else {
                    stringResource(
                        Res.string.agent_stage_retrying_no_elapsed,
                        reasonLabel,
                        attempt,
                        maxAttempts,
                    )
                }
            }
            AgentTurnStage.THINKING -> stringResource(Res.string.agent_stage_thinking)
            AgentTurnStage.TOOL_PREPARING -> activeToolLabel ?: stringResource(Res.string.agent_stage_tool_preparing)
            AgentTurnStage.TOOL_RUNNING -> activeToolLabel ?: stringResource(Res.string.agent_stage_tool_running)
            AgentTurnStage.GENERATING -> stringResource(Res.string.agent_stage_generating)
        }
    }
    val parts = mutableListOf<String>()
    val hasThinking = thinkingSummary.isNotBlank() || steps.any { it.kind == AgentExecutionStepKind.THINKING }
    if (hasThinking) {
        parts += stringResource(Res.string.agent_timeline_summary_thought)
    }
    val traceSummary = AgentReadToolCatalog.summarizeTrajectory(toolTraces)
    if (traceSummary.isNotEmpty()) {
        parts += traceSummary
    }
    val totalMillis = steps.mapNotNull { it.durationMillis }.sum()
        .takeIf { it > 0L }
        ?: toolTraces.mapNotNull { it.durationMillis }.sum().takeIf { it > 0L }
    if (totalMillis != null) {
        parts += formatTraceDuration(totalMillis)
    }
    return if (parts.isEmpty()) stringResource(Res.string.agent_msg_thinking_title) else parts.joinToString(" · ")
}

/** 在流式进行期间提供轻柔的呼吸脉冲透明度动画，空闲时固定返回 `1f` 零动画开销。 */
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

/** 等待首字节超过该秒数后，顶部状态文案自动由「正在连接模型…」切换为「等待模型首字响应…」。 */
private const val SLOW_FIRST_TOKEN_THRESHOLD_SECONDS: Int = 10

/** 将耗时毫秒数格式化为紧凑易读文本（`< 1s` 显示 `ms`，否则保留 1 位小数秒）。 */
private fun formatTraceDuration(millis: Long): String = if (millis < 1_000L) {
    "${millis}ms"
} else {
    val tenths = (millis / 100L).toInt()
    "${tenths / 10}.${tenths % 10}s"
}
