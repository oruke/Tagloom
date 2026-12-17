package com.oruke.tagloom.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.oruke.tagloom.core.ai.AgentAutoAppliedChange
import com.oruke.tagloom.core.ai.AgentContextRef
import com.oruke.tagloom.core.model.ObjectId
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import tagloom.app.shared.generated.resources.Res
import tagloom.app.shared.generated.resources.agent_auto_applied_open
import tagloom.app.shared.generated.resources.agent_auto_applied_undo
import tagloom.app.shared.generated.resources.agent_auto_applied_undone
import tagloom.app.shared.generated.resources.agent_auto_applied_undone_toast
import tagloom.app.shared.generated.resources.agent_composer_ref_locked_warning
import tagloom.app.shared.generated.resources.agent_quote_collapse
import tagloom.app.shared.generated.resources.agent_quote_expand
import tagloom.app.shared.generated.resources.agent_quote_locate_source
import tagloom.app.shared.generated.resources.agent_quote_locate_tooltip
import tagloom.app.shared.generated.resources.ic_check
import tagloom.app.shared.generated.resources.ic_close
import tagloom.app.shared.generated.resources.ic_sparkle

/**
 * 渲染作曲框与用户消息气泡共用的段落/划选引用预览卡（支持实时原文解析、所在小节与段号标识、全文展开及一键定位原文）。
 *
 * 左侧主题竖条采用 `drawBehind` 绘制，杜绝 `IntrinsicSize.Min` 嵌套 `verticalScroll` 引发的测量冲突。
 *
 * @param resolved 已反查补全的引用展示模型（含笔记标题、所在小节/段号与真实原文摘录）。
 * @param isLocked 是否因笔记策略收紧为 `LOCKED` 而被拦截。
 * @param inBubble 是否渲染于已发送的用户消息气泡内（决定表面层级与隐藏删除键）。
 * @param onLocate 可选点击「定位原文」跳转并高亮目标段落的回调。
 * @param onRemove 可选移除回调（仅作曲框内提供）。
 * @param modifier 外部布局修饰符。
 */
@Composable
internal fun AgentQuotePreviewCard(
    resolved: ResolvedContextRefDisplay,
    isLocked: Boolean = false,
    inBubble: Boolean = false,
    onLocate: (() -> Unit)? = null,
    onRemove: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val ref = resolved.ref
    val quotedText = resolved.previewText.trim()
    if (quotedText.isEmpty()) return
    var expanded by remember(ref.id) { mutableStateOf(false) }
    val isExpandable = quotedText.length > 86 || quotedText.count { it == '\n' } >= 2

    val containerColor = when {
        isLocked -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f)
        inBubble -> MaterialTheme.colorScheme.surface.copy(alpha = 0.88f)
        else -> MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val accentColor = if (isLocked) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    val primaryTextColor = if (isLocked) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurface
    val mutedTextColor = if (isLocked) {
        MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.82f)
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clickable(enabled = isExpandable) { expanded = !expanded }
            .testTag(if (inBubble) "agent-bubble-quote-${ref.id}" else "agent-composer-quote-${ref.id}"),
        color = containerColor,
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.72f)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .drawBehind {
                    val barWidth = 3.dp.toPx()
                    val padV = 7.dp.toPx()
                    val barHeight = (size.height - padV * 2).coerceAtLeast(12.dp.toPx())
                    drawRoundRect(
                        color = accentColor,
                        topLeft = Offset(x = 9.dp.toPx(), y = padV),
                        size = Size(width = barWidth, height = barHeight),
                        cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
                    )
                }
                .padding(start = 19.dp, end = 10.dp, top = 7.dp, bottom = 7.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            // 第一行：笔记标题 + 快捷动作（定位原文 / 展开收起 / 移除）
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = if (isLocked) {
                        "${resolved.noteTitle} · ${stringResource(Res.string.agent_composer_ref_locked_warning)}"
                    } else {
                        resolved.noteTitle
                    },
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = mutedTextColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (resolved.canLocate && onLocate != null) {
                    AgentIconTooltip(text = stringResource(Res.string.agent_quote_locate_tooltip)) {
                        Text(
                            text = "↗ ${stringResource(Res.string.agent_quote_locate_source)}",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = accentColor,
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .clickable(onClick = onLocate)
                                .padding(horizontal = 4.dp, vertical = 1.dp)
                                .testTag("agent-quote-locate-${ref.id}"),
                        )
                    }
                }
                if (isExpandable) {
                    Text(
                        text = stringResource(if (expanded) Res.string.agent_quote_collapse else Res.string.agent_quote_expand),
                        style = MaterialTheme.typography.labelSmall,
                        color = mutedTextColor,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .clickable { expanded = !expanded }
                            .padding(horizontal = 3.dp, vertical = 1.dp),
                    )
                }
                if (onRemove != null) {
                    Icon(
                        painter = painterResource(Res.drawable.ic_close),
                        contentDescription = null,
                        modifier = Modifier
                            .size(14.dp)
                            .clickable(onClick = onRemove)
                            .testTag("agent-composer-ref-remove-${ref.id}"),
                        tint = mutedTextColor,
                    )
                }
            }

            // 第二行（可选）：精准段落位置副标（如「Rclone 设置 · 第 6 段」或「划选文本 · Rclone 设置」）
            resolved.locationBadge?.takeIf(String::isNotBlank)?.let { badge ->
                Text(
                    text = badge,
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(accentColor.copy(alpha = 0.10f))
                        .padding(horizontal = 5.dp, vertical = 1.dp)
                        .testTag("agent-quote-location-${ref.id}"),
                    style = MaterialTheme.typography.labelSmall,
                    color = accentColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            // 第三行：真实引用原文摘录（默认 2 行，点击展开可滚动查阅全文）
            if (expanded) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 180.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text(
                        text = quotedText,
                        style = MaterialTheme.typography.bodySmall,
                        color = primaryTextColor,
                    )
                }
            } else {
                Text(
                    text = quotedText,
                    style = MaterialTheme.typography.bodySmall,
                    color = primaryTextColor,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * 兼容旧签名直接传入 [AgentContextRef] 的预览卡便捷重载。
 *
 * @param ref 携带 `quotedText` 或 `blockIds` 的上下文引用。
 * @param isLocked 是否因笔记策略被拦截。
 * @param inBubble 是否处于已发送用户气泡内。
 * @param onRemove 可选移除回调。
 * @param modifier 外部布局修饰符。
 */
@Composable
internal fun AgentQuotePreviewCard(
    ref: AgentContextRef,
    isLocked: Boolean = false,
    inBubble: Boolean = false,
    onRemove: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    AgentQuotePreviewCard(
        resolved = AgentContextRefDisplayResolver.resolve(ref, editorState = null),
        isLocked = isLocked,
        inBubble = inBubble,
        onLocate = null,
        onRemove = onRemove,
        modifier = modifier,
    )
}

/**
 * 在助手回复下方渲染 `AUTO_APPLY` 模式下直接落盘的变更条目列表，提供一键跳转笔记与单步原子撤销操作。
 *
 * @param controller 工作区共享 Agent 控制器。
 * @param changes 归属于当前助手消息的自动直写变更记录列表。
 * @param isStreaming 当前消息是否仍在流式推理中（流式期间禁用撤销避免并发修订冲突）。
 * @param onJumpToNote 点击「打开」跳转到目标笔记的回调。
 * @param onNotice 撤销成功后的轻提示回调。
 */
@Composable
internal fun AgentAutoAppliedChangeList(
    controller: WorkspaceAgentHarnessController,
    changes: List<AgentAutoAppliedChange>,
    isStreaming: Boolean,
    onJumpToNote: (ObjectId) -> Unit,
    onNotice: (String) -> Unit,
) {
    if (changes.isEmpty()) return
    val scope = rememberCoroutineScope()
    val undoneToast = stringResource(Res.string.agent_auto_applied_undone_toast)

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        changes.forEach { change ->
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("agent-auto-applied-${change.id}"),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = MaterialTheme.shapes.small,
                border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        painter = painterResource(if (change.undone) Res.drawable.ic_check else Res.drawable.ic_sparkle),
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        tint = if (change.undone) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = change.summary,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (change.undone) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (!change.undone) {
                        Text(
                            text = stringResource(Res.string.agent_auto_applied_open),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .clickable { onJumpToNote(change.noteId) }
                                .padding(horizontal = 4.dp, vertical = 2.dp)
                                .testTag("agent-auto-open-${change.id}"),
                        )
                        Spacer(Modifier.width(2.dp))
                        Text(
                            text = stringResource(Res.string.agent_auto_applied_undo),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = if (isStreaming || controller.proposalBusy) {
                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                            } else {
                                MaterialTheme.colorScheme.error
                            },
                            modifier = Modifier
                                .clickable(enabled = !isStreaming && !controller.proposalBusy) {
                                    scope.launch {
                                        if (controller.undoAutoAppliedChange(change.id)) {
                                            onNotice(undoneToast)
                                        }
                                    }
                                }
                                .padding(horizontal = 4.dp, vertical = 2.dp)
                                .testTag("agent-auto-undo-${change.id}"),
                        )
                    } else {
                        Text(
                            text = stringResource(Res.string.agent_auto_applied_undone),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}
