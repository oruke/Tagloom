package com.oruke.tagloom.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.oruke.tagloom.core.ai.AgentCitationStatus
import com.oruke.tagloom.core.ai.AgentCompactionItem
import com.oruke.tagloom.core.ai.AgentContextRef
import com.oruke.tagloom.core.ai.AgentExecutionStep
import com.oruke.tagloom.core.ai.AgentHarnessProgress
import com.oruke.tagloom.core.ai.AgentSourceEntry
import com.oruke.tagloom.core.ai.AgentThreadMessage
import com.oruke.tagloom.core.ai.AgentToolTrace
import com.oruke.tagloom.core.ai.AgentTurnStage
import com.oruke.tagloom.core.ai.AgentWebSource
import com.oruke.tagloom.core.ai.AiChatRole
import com.oruke.tagloom.core.model.ObjectId
import com.oruke.tagloom.editor.TagloomEditorState
import com.oruke.tagloom.platform.WorkspaceAgentTurnRollbackOutcome
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import tagloom.app.shared.generated.resources.Res
import tagloom.app.shared.generated.resources.agent_empty_welcome_subtitle
import tagloom.app.shared.generated.resources.agent_empty_welcome_title
import tagloom.app.shared.generated.resources.agent_msg_action_append
import tagloom.app.shared.generated.resources.agent_msg_action_copy
import tagloom.app.shared.generated.resources.agent_msg_action_retry
import tagloom.app.shared.generated.resources.agent_msg_action_save_new
import tagloom.app.shared.generated.resources.agent_msg_action_withdraw
import tagloom.app.shared.generated.resources.agent_msg_appended_toast
import tagloom.app.shared.generated.resources.agent_msg_copied_toast
import tagloom.app.shared.generated.resources.agent_msg_saved_new_toast
import tagloom.app.shared.generated.resources.agent_msg_stopped_badge
import tagloom.app.shared.generated.resources.agent_saved_new_note_ai_toast
import tagloom.app.shared.generated.resources.agent_saved_new_note_plain_toast
import tagloom.app.shared.generated.resources.agent_scroll_to_bottom
import tagloom.app.shared.generated.resources.agent_tooltip_append_note
import tagloom.app.shared.generated.resources.agent_tooltip_copy_markdown
import tagloom.app.shared.generated.resources.agent_tooltip_retry_turn
import tagloom.app.shared.generated.resources.agent_tooltip_save_new_note
import tagloom.app.shared.generated.resources.agent_tooltip_withdraw_turn
import tagloom.app.shared.generated.resources.agent_turn_withdraw_failed_toast
import tagloom.app.shared.generated.resources.agent_turn_withdrawn_applied_kept_toast
import tagloom.app.shared.generated.resources.agent_turn_withdrawn_reverted_toast
import tagloom.app.shared.generated.resources.agent_turn_withdrawn_skipped_toast
import tagloom.app.shared.generated.resources.agent_turn_withdrawn_toast
import tagloom.app.shared.generated.resources.ic_arrow_back
import tagloom.app.shared.generated.resources.ic_copy
import tagloom.app.shared.generated.resources.ic_note_save
import tagloom.app.shared.generated.resources.ic_plus
import tagloom.app.shared.generated.resources.ic_refresh
import tagloom.app.shared.generated.resources.ic_sparkle

/**
 * 为纯图标操作按钮提供统一悬停 Tooltip 包装（桌面端鼠标悬停与无障碍焦点击破无文字歧义）。
 *
 * @param text 悬停提示文案。
 * @param position 提示气泡相对锚点的弹出方向，默认位于上方；顶栏按钮应显式传入 [TooltipAnchorPosition.Below] 避免顶边裁切。
 * @param content 被包裹的图标按钮内容。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AgentIconTooltip(
    text: String,
    position: TooltipAnchorPosition = TooltipAnchorPosition.Above,
    content: @Composable () -> Unit,
) {
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(position),
        tooltip = { PlainTooltip { Text(text) } },
        state = rememberTooltipState(),
    ) {
        content()
    }
}

/**
 * 渲染会话历史消息流、乐观上屏用户消息、流式实时执行过程卡片、GFM Markdown 正文、`SourceLedger` 本地角标、
 * 独立联网外链来源胶囊与纯图标消息动作栏。
 *
 * @param messages 已确认的会话消息列表。
 * @param pendingUserMessage 刚刚发送、尚待落盘的乐观上屏用户消息（为空表示无在途提问）。
 * @param compactions 历史上下文压缩摘要节点列表。
 * @param activeCompactionId 当前活跃压缩游标 ID。
 * @param liveProgress 当前在途流式推理进度状态。
 * @param citationStatuses 各来源角标与最新笔记快照比对状态映射。
 * @param onJumpToCitation 点击来源角标跳转原文的回调。
 * @param onJumpToNote 点击执行时间轴内关联笔记胶囊的跳转回调。
 * @param editorState 可选编辑器状态（用于实时反查用户气泡内段落引用的原文与所在小节）。
 * @param onLocateContextRef 点击用户气泡引用预览卡「定位原文」的跳转回调。
 * @param onAppendToNote 将回复 Markdown 追加至当前笔记的回调。
 * @param onSaveAsNewNote 将回复 Markdown 本地另存为新笔记的兜底回调。
 * @param onSaveAsNewNoteAsync 可选异步 AI 智能整理另存为新笔记回调，返回是否经 AI 整理。
 * @param turnActionsEnabled 当前是否空闲允许对最后一轮执行「重试」与「撤回」。
 * @param onRetryLastTurn 对会话最后一轮执行「撤回本轮改动并按当前模型重发」的回调。
 * @param onWithdrawLastTurn 对会话最后一轮执行「撤回问答并回滚直写改动」的回调。
 * @param proposalSlot 可选细粒度修改提案卡片槽位。
 * @param modifier 外部修饰符。
 */
@Composable
internal fun AgentMessageList(
    messages: List<AgentThreadMessage>,
    pendingUserMessage: AgentThreadMessage? = null,
    compactions: List<AgentCompactionItem> = emptyList(),
    activeCompactionId: String? = null,
    liveProgress: AgentHarnessProgress?,
    citationStatuses: Map<Int, AgentCitationStatus>,
    onJumpToCitation: (AgentSourceEntry) -> Unit,
    onJumpToNote: ((ObjectId) -> Unit)? = null,
    editorState: TagloomEditorState? = null,
    onLocateContextRef: ((AgentContextRef) -> Unit)? = null,
    onAppendToNote: (String) -> Boolean,
    onSaveAsNewNote: (String, String) -> Unit,
    onSaveAsNewNoteAsync: (suspend (String, String) -> Boolean)? = null,
    turnActionsEnabled: Boolean = true,
    onRetryLastTurn: (suspend () -> WorkspaceAgentTurnRollbackOutcome?)? = null,
    onWithdrawLastTurn: (suspend () -> WorkspaceAgentTurnRollbackOutcome?)? = null,
    proposalSlot: (@Composable (messageId: String, isStreaming: Boolean, onNotice: (String) -> Unit) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    val scrollScope = rememberCoroutineScope()
    var actionNotice by remember { mutableStateOf<String?>(null) }
    var isFollowingBottom by remember { mutableStateOf(true) }
    var programmaticScrollActive by remember { mutableStateOf(false) }
    val compactionsByMessageId = remember(compactions) { compactions.groupBy { it.upToMessageId } }

    // 一旦用户向上滚动滚轮或拖拽列表浏览历史消息，立即解除吸底跟随，绝不与用户抢滚动条
    val userScrollDetector = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && available.y > 0.5f) {
                    isFollowingBottom = false
                }
                return Offset.Zero
            }
        }
    }

    LaunchedEffect(listState) {
        snapshotFlow {
            Triple(listState.isScrollInProgress, listState.canScrollForward, isListNearBottom(listState))
        }.distinctUntilChanged().collect { (inProgress, _, nearBottom) ->
            if (!programmaticScrollActive) {
                if (inProgress && !nearBottom) {
                    isFollowingBottom = false
                } else if (!inProgress && nearBottom) {
                    isFollowingBottom = true
                }
            }
        }
    }

    // 用户发送新消息时自动恢复吸底跟随
    LaunchedEffect(pendingUserMessage?.id) {
        if (pendingUserMessage != null) {
            isFollowingBottom = true
        }
    }

    // 仅在处于吸底跟随态时精准贴合底部哨兵像素（杜绝旧 animateScrollToItem(lastIdx) 把长流式回复拉回顶部的跳动）
    LaunchedEffect(
        isFollowingBottom,
        messages.size,
        pendingUserMessage?.id,
        compactions.size,
        liveProgress?.streamingContent?.length,
        liveProgress?.streamingThinking?.length,
        liveProgress?.toolTraces?.size,
        liveProgress?.stage,
        liveProgress?.retryAttempt,
    ) {
        if (!isFollowingBottom) return@LaunchedEffect
        val total = listState.layoutInfo.totalItemsCount
        val targetIdx = if (total > 0) {
            total - 1
        } else {
            messages.size +
                (if (pendingUserMessage != null) 1 else 0) +
                (if (liveProgress != null) 1 else 0)
        }
        if (targetIdx >= 0 && (messages.isNotEmpty() || pendingUserMessage != null || liveProgress != null)) {
            programmaticScrollActive = true
            try {
                listState.scrollToItem(targetIdx, Int.MAX_VALUE)
            } finally {
                programmaticScrollActive = false
            }
        }
    }

    Box(modifier.fillMaxSize()) {
        if (messages.isEmpty() && pendingUserMessage == null && liveProgress == null) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 24.dp)
                    .testTag("agent-empty-welcome"),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(
                    painter = painterResource(Res.drawable.ic_sparkle),
                    contentDescription = null,
                    modifier = Modifier.size(28.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = stringResource(Res.string.agent_empty_welcome_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = stringResource(Res.string.agent_empty_welcome_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        } else {
            val copiedLabel = stringResource(Res.string.agent_msg_copied_toast)
            val appendedLabel = stringResource(Res.string.agent_msg_appended_toast)
            val savedNewLabel = stringResource(Res.string.agent_msg_saved_new_toast)
            val savedAiLabel = stringResource(Res.string.agent_saved_new_note_ai_toast)
            val savedPlainLabel = stringResource(Res.string.agent_saved_new_note_plain_toast)
            val withdrawnPlainLabel = stringResource(Res.string.agent_turn_withdrawn_toast)
            val withdrawFailedLabel = stringResource(Res.string.agent_turn_withdraw_failed_toast)
            val withdrawnRevertedTpl = stringResource(Res.string.agent_turn_withdrawn_reverted_toast, 0)
            val withdrawnSkippedTpl = stringResource(Res.string.agent_turn_withdrawn_skipped_toast, "%s")
            val withdrawnAppliedTpl = stringResource(Res.string.agent_turn_withdrawn_applied_kept_toast, "%s")
            var savingMessageId by remember { mutableStateOf<String?>(null) }

            // 仅对未被压缩游标锁定的最后一轮开放「重试 / 撤回」，避免误撤大段历史对话
            val lastUserIdx = remember(messages) { messages.indexOfLast { it.role == AiChatRole.USER } }
            val canRollbackLastTurn = remember(messages, compactions, lastUserIdx) {
                lastUserIdx >= 0 && compactions.none { comp ->
                    val cursorIdx = messages.indexOfFirst { it.id == comp.upToMessageId }
                    cursorIdx >= lastUserIdx
                }
            }
            val lastTurnAssistantId = if (canRollbackLastTurn && liveProgress == null && pendingUserMessage == null) {
                messages.lastOrNull()?.takeIf { it.role == AiChatRole.ASSISTANT }?.id
            } else {
                null
            }
            fun buildRollbackNotice(outcome: WorkspaceAgentTurnRollbackOutcome): String = when {
                outcome.skippedManualEditNotes.isNotEmpty() ->
                    withdrawnSkippedTpl.replace("%s", outcome.skippedManualEditNotes.joinToString("、"))
                outcome.preservedAppliedProposalNotes.isNotEmpty() ->
                    withdrawnAppliedTpl.replace("%s", outcome.preservedAppliedProposalNotes.joinToString("、"))
                outcome.revertedNoteCount > 0 ->
                    withdrawnRevertedTpl.replace("0", outcome.revertedNoteCount.toString())
                else -> withdrawnPlainLabel
            }

            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .nestedScroll(userScrollDetector)
                    .testTag("agent-message-list"),
                contentPadding = PaddingValues(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                items(messages, key = { it.id }) { msg ->
                    if (msg.role == AiChatRole.USER) {
                        UserMessageBubble(
                            message = msg,
                            editorState = editorState,
                            onLocateContextRef = onLocateContextRef,
                        )
                    } else {
                        val isLastTurnCard = msg.id == lastTurnAssistantId
                        AssistantMessageCard(
                            messageId = msg.id,
                            content = msg.content,
                            thinkingSummary = msg.thinkingSummary,
                            toolTraces = msg.toolTraces,
                            executionSteps = msg.executionSteps,
                            sources = msg.sources,
                            webSources = msg.webSources,
                            stoppedByUser = msg.stoppedByUser,
                            guardrailNotice = msg.guardrailNotice,
                            errorCode = msg.errorCode,
                            isStreaming = false,
                            stage = AgentTurnStage.GENERATING,
                            activeToolLabel = null,
                            retryAttempt = 0,
                            retryMaxAttempts = 0,
                            retryReasonCode = null,
                            isLastTurn = isLastTurnCard,
                            turnActionsEnabled = turnActionsEnabled,
                            citationStatuses = citationStatuses,
                            onJumpToCitation = onJumpToCitation,
                            onJumpToNote = onJumpToNote,
                            saveBusy = savingMessageId == msg.id,
                            onCopied = { actionNotice = copiedLabel },
                            onAppend = {
                                if (onAppendToNote(msg.content)) actionNotice = appendedLabel
                            },
                            onSaveNew = {
                                if (savingMessageId != null) return@AssistantMessageCard
                                val title = msg.content.lineSequence()
                                    .map { it.trim().removePrefix("#").trim() }
                                    .firstOrNull { it.isNotBlank() }
                                    ?.take(36)
                                    .orEmpty()
                                if (onSaveAsNewNoteAsync != null) {
                                    savingMessageId = msg.id
                                    scrollScope.launch {
                                        try {
                                            val organizedByAi = onSaveAsNewNoteAsync(msg.content, title)
                                            actionNotice = if (organizedByAi) savedAiLabel else savedPlainLabel
                                        } finally {
                                            savingMessageId = null
                                        }
                                    }
                                } else {
                                    onSaveAsNewNote(msg.content, title)
                                    actionNotice = savedNewLabel
                                }
                            },
                            onRetry = if (isLastTurnCard && onRetryLastTurn != null) {
                                {
                                    scrollScope.launch {
                                        val outcome = onRetryLastTurn()
                                        if (outcome == null) {
                                            actionNotice = withdrawFailedLabel
                                        } else if (outcome.skippedManualEditNotes.isNotEmpty() ||
                                            outcome.preservedAppliedProposalNotes.isNotEmpty()
                                        ) {
                                            actionNotice = buildRollbackNotice(outcome)
                                        }
                                    }
                                }
                            } else {
                                null
                            },
                            onWithdraw = if (isLastTurnCard && onWithdrawLastTurn != null) {
                                {
                                    scrollScope.launch {
                                        val outcome = onWithdrawLastTurn()
                                        actionNotice = if (outcome != null) {
                                            buildRollbackNotice(outcome)
                                        } else {
                                            withdrawFailedLabel
                                        }
                                    }
                                }
                            } else {
                                null
                            },
                            proposalContent = proposalSlot?.let { slot ->
                                { slot(msg.id, false) { toast -> actionNotice = toast } }
                            },
                        )
                    }
                    compactionsByMessageId[msg.id]?.forEach { compaction ->
                        AgentCompactionItemCard(
                            item = compaction,
                            isActiveCursor = compaction.id == activeCompactionId,
                            modifier = Modifier.padding(top = 12.dp),
                        )
                    }
                }
                if (pendingUserMessage != null) {
                    item(key = "pending-user-${pendingUserMessage.id}") {
                        UserMessageBubble(
                            message = pendingUserMessage,
                            editorState = editorState,
                            onLocateContextRef = onLocateContextRef,
                        )
                    }
                }
                if (liveProgress != null) {
                    item(key = "live-streaming-progress") {
                        AssistantMessageCard(
                            messageId = liveProgress.assistantMessageId,
                            content = liveProgress.streamingContent,
                            thinkingSummary = liveProgress.streamingThinking,
                            toolTraces = liveProgress.toolTraces,
                            executionSteps = liveProgress.executionSteps,
                            sources = liveProgress.sources,
                            webSources = liveProgress.webSources,
                            stoppedByUser = false,
                            guardrailNotice = null,
                            errorCode = null,
                            isStreaming = true,
                            stage = liveProgress.stage,
                            activeToolLabel = liveProgress.activeToolLabel,
                            retryAttempt = liveProgress.retryAttempt,
                            retryMaxAttempts = liveProgress.retryMaxAttempts,
                            retryReasonCode = liveProgress.retryReasonCode,
                            isLastTurn = false,
                            turnActionsEnabled = false,
                            citationStatuses = citationStatuses,
                            onJumpToCitation = onJumpToCitation,
                            onJumpToNote = onJumpToNote,
                            saveBusy = false,
                            onCopied = {},
                            onAppend = {},
                            onSaveNew = {},
                            onRetry = null,
                            onWithdraw = null,
                            proposalContent = proposalSlot?.let { slot ->
                                { slot(liveProgress.assistantMessageId, true) { toast -> actionNotice = toast } }
                            },
                        )
                    }
                }
                item(key = BOTTOM_SENTINEL_KEY) {
                    Spacer(Modifier.height(1.dp))
                }
            }

            if (!isFollowingBottom) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 10.dp, bottom = 10.dp)
                        .clickable {
                            isFollowingBottom = true
                            scrollScope.launch {
                                val lastIdx = (listState.layoutInfo.totalItemsCount - 1).coerceAtLeast(0)
                                programmaticScrollActive = true
                                try {
                                    listState.scrollToItem(lastIdx, Int.MAX_VALUE)
                                } finally {
                                    programmaticScrollActive = false
                                }
                            }
                        }
                        .testTag("agent-scroll-to-bottom-button"),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.primary,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant),
                    shadowElevation = 2.dp,
                ) {
                    Text(
                        text = "↓ ${stringResource(Res.string.agent_scroll_to_bottom)}",
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }

        actionNotice?.let { notice ->
            LaunchedEffect(notice) {
                delay(1800)
                actionNotice = null
            }
            Surface(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 8.dp)
                    .testTag("agent-action-toast"),
                color = MaterialTheme.colorScheme.inverseSurface,
                contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                shape = MaterialTheme.shapes.small,
            ) {
                Text(
                    text = notice,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
    }
}

/**
 * 渲染单条助手回复卡片：实时执行过程时间线、GFM Markdown 正文、联网外链来源胶囊与底部纯图标动作栏。
 *
 * @param messageId 助手消息唯一 ID。
 * @param content 正文 Markdown 源码。
 * @param thinkingSummary 思考推理摘要文本。
 * @param toolTraces 工具调用轨迹列表。
 * @param executionSteps 按真实时序交错记录的思考与工具调用步骤列表。
 * @param sources 本地笔记防幻觉来源台账。
 * @param webSources 联网工具真实读取到的外部网页来源。
 * @param stoppedByUser 是否由用户主动中断。
 * @param guardrailNotice 单轮步数或预算护栏提示。
 * @param errorCode 本轮重试耗尽或异常中断时的脱敏错误编码；正常完成时为空。
 * @param isStreaming 是否正处于流式推理中。
 * @param stage 当前流式阶段。
 * @param activeToolLabel 当前准备/执行中工具的中文动态描述。
 * @param retryAttempt 首字前自动重试当前序号。
 * @param retryMaxAttempts 首字前自动重试最大次数。
 * @param retryReasonCode 触发自动重试的脱敏原因编码。
 * @param isLastTurn 是否为会话中允许撤回与重试的最后一轮助手消息。
 * @param turnActionsEnabled 当前是否空闲允许点击重试或撤回。
 * @param citationStatuses 笔记来源角标实时核对状态映射。
 * @param onJumpToCitation 点击笔记角标回调。
 * @param onJumpToNote 点击执行时间轴内关联笔记胶囊的跳转回调。
 * @param saveBusy 当前消息是否正在经 AI 整理并保存为新笔记。
 * @param onCopied 点击复制回调。
 * @param onAppend 点击追加到笔记回调。
 * @param onSaveNew 点击另存为新笔记回调。
 * @param onRetry 点击「重试」撤回本轮并按当前模型重发的回调。
 * @param onWithdraw 点击「撤回」移除本轮并回滚直写改动的回调。
 * @param proposalContent 可选修改提案卡片槽位。
 */
@Suppress("DEPRECATION")
@Composable
private fun AssistantMessageCard(
    messageId: String,
    content: String,
    thinkingSummary: String,
    toolTraces: List<AgentToolTrace>,
    executionSteps: List<AgentExecutionStep>,
    sources: List<AgentSourceEntry>,
    webSources: List<AgentWebSource>,
    stoppedByUser: Boolean,
    guardrailNotice: String?,
    errorCode: String?,
    isStreaming: Boolean,
    stage: AgentTurnStage,
    activeToolLabel: String?,
    retryAttempt: Int,
    retryMaxAttempts: Int,
    retryReasonCode: String?,
    isLastTurn: Boolean,
    turnActionsEnabled: Boolean,
    citationStatuses: Map<Int, AgentCitationStatus>,
    onJumpToCitation: (AgentSourceEntry) -> Unit,
    onJumpToNote: ((ObjectId) -> Unit)?,
    saveBusy: Boolean,
    onCopied: () -> Unit,
    onAppend: () -> Unit,
    onSaveNew: () -> Unit,
    onRetry: (() -> Unit)?,
    onWithdraw: (() -> Unit)?,
    proposalContent: (@Composable () -> Unit)? = null,
) {
    val clipboard = LocalClipboardManager.current

    Column(
        modifier = Modifier.fillMaxWidth().testTag("agent-assistant-msg-$messageId"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        AgentExecutionTimelineCard(
            messageId = messageId,
            isStreaming = isStreaming,
            stage = stage,
            activeToolLabel = activeToolLabel,
            thinkingSummary = thinkingSummary,
            toolTraces = toolTraces,
            executionSteps = executionSteps,
            retryAttempt = retryAttempt,
            retryMaxAttempts = retryMaxAttempts,
            retryReasonCode = retryReasonCode,
            onJumpToNote = onJumpToNote,
        )

        if (content.isNotEmpty()) {
            AgentMarkdownContent(
                messageId = messageId,
                markdown = content,
                sources = sources,
                citationStatuses = citationStatuses,
                isStreaming = isStreaming,
                onJumpToCitation = onJumpToCitation,
            )
        }

        if (webSources.isNotEmpty()) {
            AgentWebSourcesBar(
                messageId = messageId,
                webSources = webSources,
            )
        }

        if (stoppedByUser) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shape = MaterialTheme.shapes.extraSmall,
            ) {
                Text(
                    text = stringResource(Res.string.agent_msg_stopped_badge),
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        if (!guardrailNotice.isNullOrBlank()) {
            Text(
                text = guardrailNotice,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (!isStreaming && !errorCode.isNullOrBlank()) {
            AgentInlineTurnErrorCard(
                messageId = messageId,
                errorCode = errorCode,
                isLastTurn = isLastTurn,
                actionsEnabled = turnActionsEnabled,
                onRetry = onRetry,
                onWithdraw = onWithdraw,
            )
        }

        proposalContent?.invoke()

        val showLastTurnIconActions = isLastTurn && errorCode.isNullOrBlank() && (onRetry != null || onWithdraw != null)
        if (!isStreaming && (content.isNotBlank() || showLastTurnIconActions)) {
            Row(
                modifier = Modifier.testTag("agent-msg-actions-$messageId"),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (content.isNotBlank()) {
                    AgentIconTooltip(text = stringResource(Res.string.agent_tooltip_copy_markdown)) {
                        IconButton(
                            onClick = {
                                runCatching { clipboard.setText(AnnotatedString(content)) }
                                onCopied()
                            },
                            modifier = Modifier.size(28.dp).testTag("agent-msg-copy-$messageId"),
                        ) {
                            Icon(
                                painter = painterResource(Res.drawable.ic_copy),
                                contentDescription = stringResource(Res.string.agent_msg_action_copy),
                                modifier = Modifier.size(15.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    AgentIconTooltip(text = stringResource(Res.string.agent_tooltip_append_note)) {
                        IconButton(
                            onClick = onAppend,
                            modifier = Modifier.size(28.dp).testTag("agent-msg-append-$messageId"),
                        ) {
                            Icon(
                                painter = painterResource(Res.drawable.ic_plus),
                                contentDescription = stringResource(Res.string.agent_msg_action_append),
                                modifier = Modifier.size(15.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    AgentIconTooltip(text = stringResource(Res.string.agent_tooltip_save_new_note)) {
                        IconButton(
                            onClick = onSaveNew,
                            enabled = !saveBusy,
                            modifier = Modifier.size(28.dp).testTag("agent-msg-save-new-$messageId"),
                        ) {
                            Icon(
                                painter = painterResource(Res.drawable.ic_note_save),
                                contentDescription = stringResource(Res.string.agent_msg_action_save_new),
                                modifier = Modifier.size(15.dp),
                                tint = if (saveBusy) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                if (showLastTurnIconActions) {
                    if (onRetry != null) {
                        AgentIconTooltip(text = stringResource(Res.string.agent_tooltip_retry_turn)) {
                            IconButton(
                                onClick = onRetry,
                                enabled = turnActionsEnabled,
                                modifier = Modifier.size(28.dp).testTag("agent-msg-retry-$messageId"),
                            ) {
                                Icon(
                                    painter = painterResource(Res.drawable.ic_refresh),
                                    contentDescription = stringResource(Res.string.agent_msg_action_retry),
                                    modifier = Modifier.size(15.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    if (onWithdraw != null) {
                        AgentIconTooltip(text = stringResource(Res.string.agent_tooltip_withdraw_turn)) {
                            IconButton(
                                onClick = onWithdraw,
                                enabled = turnActionsEnabled,
                                modifier = Modifier.size(28.dp).testTag("agent-msg-withdraw-$messageId"),
                            ) {
                                Icon(
                                    painter = painterResource(Res.drawable.ic_arrow_back),
                                    contentDescription = stringResource(Res.string.agent_msg_action_withdraw),
                                    modifier = Modifier.size(15.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 消息流末尾零高度底部哨兵条目键，用于精确检测视口是否贴合最底端像素。 */
private const val BOTTOM_SENTINEL_KEY: String = "__agent_bottom_sentinel__"

/**
 * 判断消息流 `LazyColumn` 当前是否处于最底端附近（允许少量像素误差，确保吸底跟随与用户自由回翻互不干扰）。
 *
 * @param state 消息列表滚动状态。
 * @return 当前已贴合底部哨兵或无法继续向下滚动时返回 `true`。
 */
private fun isListNearBottom(state: LazyListState): Boolean {
    val info = state.layoutInfo
    if (info.totalItemsCount == 0) return true
    if (!state.canScrollForward) return true
    val lastVisible = info.visibleItemsInfo.lastOrNull() ?: return true
    return lastVisible.key == BOTTOM_SENTINEL_KEY || lastVisible.index >= info.totalItemsCount - 1
}
