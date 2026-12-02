package com.oruke.tagloom.ui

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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.oruke.tagloom.core.ai.AgentCitationStatus
import com.oruke.tagloom.core.ai.AgentCompactionItem
import com.oruke.tagloom.core.ai.AgentHarnessProgress
import com.oruke.tagloom.core.ai.AgentSourceEntry
import com.oruke.tagloom.core.ai.AgentThreadMessage
import com.oruke.tagloom.core.ai.AgentToolTrace
import com.oruke.tagloom.core.ai.AgentTurnStage
import com.oruke.tagloom.core.ai.AgentWebSource
import com.oruke.tagloom.core.ai.AiChatRole
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import tagloom.app.shared.generated.resources.Res
import tagloom.app.shared.generated.resources.agent_empty_welcome_subtitle
import tagloom.app.shared.generated.resources.agent_empty_welcome_title
import tagloom.app.shared.generated.resources.agent_msg_action_append
import tagloom.app.shared.generated.resources.agent_msg_action_copy
import tagloom.app.shared.generated.resources.agent_msg_action_save_new
import tagloom.app.shared.generated.resources.agent_msg_appended_toast
import tagloom.app.shared.generated.resources.agent_msg_copied_toast
import tagloom.app.shared.generated.resources.agent_msg_saved_new_toast
import tagloom.app.shared.generated.resources.agent_msg_stopped_badge
import tagloom.app.shared.generated.resources.ic_copy
import tagloom.app.shared.generated.resources.ic_note_save
import tagloom.app.shared.generated.resources.ic_plus
import tagloom.app.shared.generated.resources.ic_sparkle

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
 * @param onAppendToNote 将回复 Markdown 追加至当前笔记的回调。
 * @param onSaveAsNewNote 将回复 Markdown 另存为新笔记的回调。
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
    onAppendToNote: (String) -> Boolean,
    onSaveAsNewNote: (String, String) -> Unit,
    proposalSlot: (@Composable (messageId: String, isStreaming: Boolean, onNotice: (String) -> Unit) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    var actionNotice by remember { mutableStateOf<String?>(null) }
    val compactionsByMessageId = remember(compactions) { compactions.groupBy { it.upToMessageId } }

    // 监听消息新增、用户乐观上屏、流式文本/思考/步骤推进，自动平滑跟踪最新内容底部
    LaunchedEffect(
        messages.size,
        pendingUserMessage?.id,
        compactions.size,
        liveProgress?.streamingContent?.length,
        liveProgress?.streamingThinking?.length,
        liveProgress?.toolTraces?.size,
        liveProgress?.stage,
    ) {
        val totalItems = messages.size +
            (if (pendingUserMessage != null) 1 else 0) +
            (if (liveProgress != null) 1 else 0)
        if (totalItems > 0) {
            listState.animateScrollToItem(totalItems - 1)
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
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().testTag("agent-message-list"),
                contentPadding = PaddingValues(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                items(messages, key = { it.id }) { msg ->
                    if (msg.role == AiChatRole.USER) {
                        UserMessageBubble(msg)
                    } else {
                        AssistantMessageCard(
                            messageId = msg.id,
                            content = msg.content,
                            thinkingSummary = msg.thinkingSummary,
                            toolTraces = msg.toolTraces,
                            sources = msg.sources,
                            webSources = msg.webSources,
                            stoppedByUser = msg.stoppedByUser,
                            guardrailNotice = msg.guardrailNotice,
                            isStreaming = false,
                            stage = AgentTurnStage.GENERATING,
                            activeToolLabel = null,
                            citationStatuses = citationStatuses,
                            onJumpToCitation = onJumpToCitation,
                            onCopied = { actionNotice = copiedLabel },
                            onAppend = {
                                if (onAppendToNote(msg.content)) actionNotice = appendedLabel
                            },
                            onSaveNew = {
                                val title = msg.content.lineSequence()
                                    .map { it.trim().removePrefix("#").trim() }
                                    .firstOrNull { it.isNotBlank() }
                                    ?.take(36)
                                    .orEmpty()
                                onSaveAsNewNote(msg.content, title)
                                actionNotice = savedNewLabel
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
                        UserMessageBubble(pendingUserMessage)
                    }
                }
                if (liveProgress != null) {
                    item(key = "live-streaming-progress") {
                        AssistantMessageCard(
                            messageId = liveProgress.assistantMessageId,
                            content = liveProgress.streamingContent,
                            thinkingSummary = liveProgress.streamingThinking,
                            toolTraces = liveProgress.toolTraces,
                            sources = liveProgress.sources,
                            webSources = liveProgress.webSources,
                            stoppedByUser = false,
                            guardrailNotice = null,
                            isStreaming = true,
                            stage = liveProgress.stage,
                            activeToolLabel = liveProgress.activeToolLabel,
                            citationStatuses = citationStatuses,
                            onJumpToCitation = onJumpToCitation,
                            onCopied = {},
                            onAppend = {},
                            onSaveNew = {},
                            proposalContent = proposalSlot?.let { slot ->
                                { slot(liveProgress.assistantMessageId, true) { toast -> actionNotice = toast } }
                            },
                        )
                    }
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
 * @param sources 本地笔记防幻觉来源台账。
 * @param webSources 联网工具真实读取到的外部网页来源。
 * @param stoppedByUser 是否由用户主动中断。
 * @param guardrailNotice 单轮步数或预算护栏提示。
 * @param isStreaming 是否正处于流式推理中。
 * @param stage 当前流式阶段。
 * @param activeToolLabel 当前准备/执行中工具的中文动态描述。
 * @param citationStatuses 笔记来源角标实时核对状态映射。
 * @param onJumpToCitation 点击笔记角标回调。
 * @param onCopied 点击复制回调。
 * @param onAppend 点击追加到笔记回调。
 * @param onSaveNew 点击另存为新笔记回调。
 * @param proposalContent 可选修改提案卡片槽位。
 */
@Suppress("DEPRECATION")
@Composable
private fun AssistantMessageCard(
    messageId: String,
    content: String,
    thinkingSummary: String,
    toolTraces: List<AgentToolTrace>,
    sources: List<AgentSourceEntry>,
    webSources: List<AgentWebSource>,
    stoppedByUser: Boolean,
    guardrailNotice: String?,
    isStreaming: Boolean,
    stage: AgentTurnStage,
    activeToolLabel: String?,
    citationStatuses: Map<Int, AgentCitationStatus>,
    onJumpToCitation: (AgentSourceEntry) -> Unit,
    onCopied: () -> Unit,
    onAppend: () -> Unit,
    onSaveNew: () -> Unit,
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

        proposalContent?.invoke()

        if (!isStreaming && content.isNotBlank()) {
            Row(
                modifier = Modifier.testTag("agent-msg-actions-$messageId"),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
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
                IconButton(
                    onClick = onSaveNew,
                    modifier = Modifier.size(28.dp).testTag("agent-msg-save-new-$messageId"),
                ) {
                    Icon(
                        painter = painterResource(Res.drawable.ic_note_save),
                        contentDescription = stringResource(Res.string.agent_msg_action_save_new),
                        modifier = Modifier.size(15.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
