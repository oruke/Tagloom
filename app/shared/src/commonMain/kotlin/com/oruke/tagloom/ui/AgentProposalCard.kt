package com.oruke.tagloom.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.oruke.tagloom.core.ai.AgentMutationProposal
import com.oruke.tagloom.core.ai.AgentProposalKind
import com.oruke.tagloom.core.ai.AgentProposalStatus
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import tagloom.app.shared.generated.resources.Res
import tagloom.app.shared.generated.resources.agent_proposal_action_copy_text
import tagloom.app.shared.generated.resources.agent_proposal_action_discard
import tagloom.app.shared.generated.resources.agent_proposal_action_quick_apply
import tagloom.app.shared.generated.resources.agent_proposal_action_recalc
import tagloom.app.shared.generated.resources.agent_proposal_applied_label
import tagloom.app.shared.generated.resources.agent_proposal_card_create_title
import tagloom.app.shared.generated.resources.agent_proposal_card_patch_title
import tagloom.app.shared.generated.resources.agent_proposal_compact_applied_count
import tagloom.app.shared.generated.resources.agent_proposal_compact_blocks_only
import tagloom.app.shared.generated.resources.agent_proposal_compact_create
import tagloom.app.shared.generated.resources.agent_proposal_compact_meta_blocks
import tagloom.app.shared.generated.resources.agent_proposal_compact_meta_only
import tagloom.app.shared.generated.resources.agent_proposal_copied_toast
import tagloom.app.shared.generated.resources.agent_proposal_dirty_soft_hint
import tagloom.app.shared.generated.resources.agent_proposal_discarded_label
import tagloom.app.shared.generated.resources.agent_proposal_expired_badge
import tagloom.app.shared.generated.resources.agent_proposal_expired_label
import tagloom.app.shared.generated.resources.agent_proposal_expired_soft_hint
import tagloom.app.shared.generated.resources.agent_proposal_missing_soft_hint
import tagloom.app.shared.generated.resources.agent_proposal_review_left
import tagloom.app.shared.generated.resources.agent_proposal_review_right
import tagloom.app.shared.generated.resources.agent_proposal_reviewing_active
import tagloom.app.shared.generated.resources.agent_proposal_status_base_ok
import tagloom.app.shared.generated.resources.agent_proposal_status_dirty
import tagloom.app.shared.generated.resources.agent_proposal_status_missing
import tagloom.app.shared.generated.resources.agent_proposal_status_new_draft
import tagloom.app.shared.generated.resources.agent_proposal_summary_blocks_only
import tagloom.app.shared.generated.resources.agent_proposal_summary_both
import tagloom.app.shared.generated.resources.agent_proposal_summary_create
import tagloom.app.shared.generated.resources.agent_proposal_summary_meta_only
import tagloom.app.shared.generated.resources.ic_check
import tagloom.app.shared.generated.resources.ic_copy
import tagloom.app.shared.generated.resources.ic_diff
import tagloom.app.shared.generated.resources.ic_refresh

/**
 * 渲染单条助手消息下挂载的全部结构化修改提案（按 ADR-022 四级展示形态自动分流）。
 *
 * @param controller 双形态 Agent 控制器。
 * @param messageId 助手回复消息 ID。
 * @param isStreaming 当前消息是否仍在流式生成中。
 * @param inFullScreenHub 当前宿主是否为中央全屏 Agent 工作台（决定审阅按钮方向文案）。
 * @param onNotice 复制建议文本后的轻量提示回调。
 */
@Composable
internal fun AgentProposalCardList(
    controller: WorkspaceAgentHarnessController,
    messageId: String,
    isStreaming: Boolean,
    inFullScreenHub: Boolean,
    onNotice: (String) -> Unit,
) {
    val proposals = controller.proposalsForMessage(messageId, isStreaming)
    if (proposals.isEmpty()) return
    val scope = rememberCoroutineScope()
    val copiedToast = stringResource(Res.string.agent_proposal_copied_toast)

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        proposals.forEach { proposal ->
            val conflict = controller.evaluateProposalConflict(proposal)
            val displayMode = controller.resolveProposalDisplayModeForSelectedThread(
                proposal = proposal,
                conflict = conflict,
                isStreaming = isStreaming,
            )
            val isReviewing = controller.activeReviewProposalId == proposal.id &&
                proposal.status == AgentProposalStatus.PENDING
            AgentProposalSummaryCard(
                proposal = proposal,
                conflict = conflict,
                displayMode = displayMode,
                inFullScreenHub = inFullScreenHub,
                isReviewing = isReviewing,
                actionsEnabled = !isStreaming && !controller.proposalBusy,
                onQuickApply = { scope.launch { controller.applyProposal(proposal.id, applyAll = true) } },
                onOpenDiff = { controller.openProposalDiff(proposal.id) },
                onDiscard = { scope.launch { controller.discardProposal(proposal.id) } },
                onRecalculate = { scope.launch { controller.recalculateProposal(proposal.id) } },
                onCopiedText = { onNotice(copiedToast) },
            )
        }
    }
}

/**
 * 按 [AgentProposalDisplayMode] 渲染对话流中的结构化修改提案：
 * - 活跃待审阅提案展示完整操作卡；
 * - 最新一轮手改过期提案展示去红降噪的温和恢复卡（隐藏审阅按钮）；
 * - 历史过期提案默认折叠为低调灰色单行条，点击可就地展开重算/复制/放弃；
 * - 已应用与已放弃提案统一收口为简洁单行记录条。
 *
 * @param proposal 修改提案载荷。
 * @param conflict 与当前编辑器的实时修订号冲突评估结果。
 * @param displayMode 依据轮次与状态计算出的展示分级。
 * @param inFullScreenHub 当前宿主是否为中央全屏工作台。
 * @param isReviewing 当前是否正处于 Diff 审阅焦点态。
 * @param actionsEnabled 动作按钮是否可用。
 * @param onQuickApply 一键应用全部变更回调。
 * @param onOpenDiff 打开原位/右侧对照 Diff 审阅回调。
 * @param onDiscard 放弃提案回调。
 * @param onRecalculate 基于最新笔记内容重算提案回调。
 * @param onCopiedText 已复制建议文本回调。
 */
@Composable
internal fun AgentProposalSummaryCard(
    proposal: AgentMutationProposal,
    conflict: AgentProposalConflictState,
    displayMode: AgentProposalDisplayMode,
    inFullScreenHub: Boolean,
    isReviewing: Boolean,
    actionsEnabled: Boolean,
    onQuickApply: () -> Unit,
    onOpenDiff: () -> Unit,
    onDiscard: () -> Unit,
    onRecalculate: () -> Unit,
    onCopiedText: () -> Unit,
) {
    when (displayMode) {
        AgentProposalDisplayMode.APPLIED_COMPACT -> CompactSettledProposalRow(
            proposal = proposal,
            applied = true,
        )
        AgentProposalDisplayMode.DISCARDED_COMPACT -> CompactSettledProposalRow(
            proposal = proposal,
            applied = false,
        )
        AgentProposalDisplayMode.EXPIRED_COLLAPSED -> CollapsedExpiredProposalCard(
            proposal = proposal,
            conflict = conflict,
            actionsEnabled = actionsEnabled,
            onDiscard = onDiscard,
            onRecalculate = onRecalculate,
            onCopiedText = onCopiedText,
        )
        AgentProposalDisplayMode.EXPIRED_LATEST_SOFT,
        AgentProposalDisplayMode.ACTIVE_FULL,
        -> ExpandedProposalCard(
            proposal = proposal,
            conflict = conflict,
            displayMode = displayMode,
            inFullScreenHub = inFullScreenHub,
            isReviewing = isReviewing,
            actionsEnabled = actionsEnabled,
            onQuickApply = onQuickApply,
            onOpenDiff = onOpenDiff,
            onDiscard = onDiscard,
            onRecalculate = onRecalculate,
            onCopiedText = onCopiedText,
        )
    }
}

/**
 * 渲染已结案提案（已应用 / 已放弃）的简洁单行历史记录条，降低长会话流视觉噪音。
 *
 * @param proposal 已结案的修改提案。
 * @param applied 为 `true` 表示已应用，为 `false` 表示已放弃。
 */
@Composable
private fun CompactSettledProposalRow(
    proposal: AgentMutationProposal,
    applied: Boolean,
) {
    val bgColor = if (applied) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.24f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerLow
    }
    val borderColor = if (applied) {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.26f)
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
    }
    val statusColor = if (applied) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    val statusTag = if (applied) {
        "agent-proposal-compact-applied-${proposal.id}"
    } else {
        "agent-proposal-compact-discarded-${proposal.id}"
    }

    Surface(
        modifier = Modifier.fillMaxWidth().testTag(statusTag),
        color = bgColor,
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(0.6.dp, borderColor),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                painter = painterResource(if (applied) Res.drawable.ic_check else Res.drawable.ic_diff),
                contentDescription = null,
                modifier = Modifier.size(13.dp),
                tint = statusColor,
            )
            Text(
                text = stringResource(
                    if (applied) Res.string.agent_proposal_applied_label
                    else Res.string.agent_proposal_discarded_label,
                ),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = statusColor,
                maxLines = 1,
            )
            Text(
                text = "· ${proposal.noteTitle}",
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.labelSmall,
                color = if (applied) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = formatCompactProposalMeta(proposal, applied = applied),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                maxLines = 1,
            )
        }
    }
}

/**
 * 渲染历史轮次或已被更新提案覆盖的「已过期提案」低调单行折叠条，点击可就地展开温和说明与重算/复制/放弃操作。
 *
 * @param proposal 已过期的历史修改提案。
 * @param conflict 实时冲突评估结果。
 * @param actionsEnabled 动作按钮是否可用。
 * @param onDiscard 放弃提案回调。
 * @param onRecalculate 基于最新笔记重算提案回调。
 * @param onCopiedText 已复制建议文本回调。
 */
@Composable
private fun CollapsedExpiredProposalCard(
    proposal: AgentMutationProposal,
    conflict: AgentProposalConflictState,
    actionsEnabled: Boolean,
    onDiscard: () -> Unit,
    onRecalculate: () -> Unit,
    onCopiedText: () -> Unit,
) {
    var expanded by remember(proposal.id) { mutableStateOf(false) }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("agent-proposal-compact-expired-${proposal.id}"),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.72f)),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 10.dp, vertical = 7.dp)
                    .testTag("agent-proposal-expired-toggle-${proposal.id}"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    painter = painterResource(Res.drawable.ic_diff),
                    contentDescription = null,
                    modifier = Modifier.size(13.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                )
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    shape = RoundedCornerShape(4.dp),
                ) {
                    Text(
                        text = stringResource(Res.string.agent_proposal_expired_label),
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                    )
                }
                Text(
                    text = proposal.noteTitle,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = formatCompactProposalMeta(proposal, applied = false),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.82f),
                    maxLines = 1,
                )
                Text(
                    text = if (expanded) "▴" else "▾",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (expanded) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                        .testTag("agent-proposal-expired-body-${proposal.id}"),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = formatSoftConflictMessage(conflict),
                        modifier = Modifier.testTag("agent-proposal-conflict-warning-${proposal.id}"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    ExpiredProposalActionRow(
                        proposal = proposal,
                        conflict = conflict,
                        actionsEnabled = actionsEnabled,
                        onRecalculate = onRecalculate,
                        onDiscard = onDiscard,
                        onCopiedText = onCopiedText,
                    )
                }
            }
        }
    }
}

/**
 * 渲染活跃待审阅提案或最新一轮温和过期提案的展开卡片（过期态不展示失效的审阅 Diff 按钮且去红降噪）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExpandedProposalCard(
    proposal: AgentMutationProposal,
    conflict: AgentProposalConflictState,
    displayMode: AgentProposalDisplayMode,
    inFullScreenHub: Boolean,
    isReviewing: Boolean,
    actionsEnabled: Boolean,
    onQuickApply: () -> Unit,
    onOpenDiff: () -> Unit,
    onDiscard: () -> Unit,
    onRecalculate: () -> Unit,
    onCopiedText: () -> Unit,
) {
    val isExpiredSoft = displayMode == AgentProposalDisplayMode.EXPIRED_LATEST_SOFT
    val accentColor = if (isExpiredSoft) {
        MaterialTheme.colorScheme.onSurfaceVariant
    } else {
        MaterialTheme.colorScheme.primary
    }

    Surface(
        modifier = Modifier.fillMaxWidth().testTag("agent-proposal-card-${proposal.id}"),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(
            width = if (isReviewing && !isExpiredSoft) 1.2.dp else 0.8.dp,
            color = if (isReviewing && !isExpiredSoft) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.outlineVariant
            },
        ),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    painter = painterResource(Res.drawable.ic_diff),
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = accentColor,
                )
                Text(
                    text = if (proposal.kind == AgentProposalKind.CREATE_NOTE) {
                        stringResource(Res.string.agent_proposal_card_create_title, proposal.noteTitle)
                    } else {
                        stringResource(Res.string.agent_proposal_card_patch_title, proposal.noteTitle)
                    },
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                ProposalStatusBadge(proposal = proposal, conflict = conflict)
            }

            Text(
                text = formatProposalSummaryLine(proposal),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (conflict.hasConflict) {
                Surface(
                    modifier = Modifier.fillMaxWidth().testTag("agent-proposal-conflict-warning-${proposal.id}"),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    shape = RoundedCornerShape(6.dp),
                    border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.72f)),
                ) {
                    Text(
                        text = formatSoftConflictMessage(conflict),
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (isExpiredSoft) {
                ExpiredProposalActionRow(
                    proposal = proposal,
                    conflict = conflict,
                    actionsEnabled = actionsEnabled,
                    onRecalculate = onRecalculate,
                    onDiscard = onDiscard,
                    onCopiedText = onCopiedText,
                )
            } else {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val reviewButtonTag = if (inFullScreenHub) {
                        "agent-proposal-review-right-${proposal.id}"
                    } else {
                        "agent-proposal-review-left-${proposal.id}"
                    }
                    if (!conflict.hasConflict && proposal.items.isNotEmpty()) {
                        Button(
                            onClick = onQuickApply,
                            enabled = actionsEnabled,
                            modifier = Modifier.height(32.dp).testTag("agent-proposal-quick-apply-${proposal.id}"),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary,
                            ),
                        ) {
                            Text(
                                text = stringResource(Res.string.agent_proposal_action_quick_apply),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }

                    OutlinedButton(
                        onClick = onOpenDiff,
                        enabled = actionsEnabled,
                        modifier = Modifier.height(32.dp).testTag(reviewButtonTag),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        border = BorderStroke(
                            width = if (isReviewing) 1.2.dp else 0.8.dp,
                            color = if (isReviewing) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                        ),
                    ) {
                        val label = when {
                            isReviewing -> stringResource(Res.string.agent_proposal_reviewing_active)
                            inFullScreenHub -> stringResource(Res.string.agent_proposal_review_right)
                            else -> stringResource(Res.string.agent_proposal_review_left)
                        }
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (isReviewing) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (isReviewing) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        )
                    }

                    if (conflict.kind == AgentProposalConflictKind.UNSAVED_EDITOR_DIRTY) {
                        OutlinedButton(
                            onClick = onRecalculate,
                            enabled = actionsEnabled,
                            modifier = Modifier.height(32.dp).testTag("agent-proposal-recalc-${proposal.id}"),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Icon(painterResource(Res.drawable.ic_refresh), null, Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(
                                stringResource(Res.string.agent_proposal_action_recalc),
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    }

                    TextButton(
                        onClick = onDiscard,
                        enabled = actionsEnabled,
                        modifier = Modifier.height(32.dp).testTag("agent-proposal-discard-${proposal.id}"),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text(
                            stringResource(Res.string.agent_proposal_action_discard),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

/**
 * 渲染过期提案专用的恢复操作栏（重算、复制建议文本、放弃；刻意省略失效的审阅 Diff 入口）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Suppress("DEPRECATION")
@Composable
private fun ExpiredProposalActionRow(
    proposal: AgentMutationProposal,
    conflict: AgentProposalConflictState,
    actionsEnabled: Boolean,
    onRecalculate: () -> Unit,
    onDiscard: () -> Unit,
    onCopiedText: () -> Unit,
) {
    val clipboard = LocalClipboardManager.current
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (conflict.kind != AgentProposalConflictKind.TARGET_MISSING) {
            OutlinedButton(
                onClick = onRecalculate,
                enabled = actionsEnabled,
                modifier = Modifier.height(30.dp).testTag("agent-proposal-recalc-${proposal.id}"),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = MaterialTheme.colorScheme.primary,
                ),
            ) {
                Icon(painterResource(Res.drawable.ic_refresh), null, Modifier.size(13.dp))
                Spacer(Modifier.width(4.dp))
                Text(
                    stringResource(Res.string.agent_proposal_action_recalc),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
        TextButton(
            onClick = {
                runCatching {
                    clipboard.setText(AnnotatedString(formatProposalSuggestedText(proposal)))
                }
                onCopiedText()
            },
            modifier = Modifier.height(30.dp).testTag("agent-proposal-copy-${proposal.id}"),
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
            colors = ButtonDefaults.textButtonColors(
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            ),
        ) {
            Icon(painterResource(Res.drawable.ic_copy), null, Modifier.size(13.dp))
            Spacer(Modifier.width(4.dp))
            Text(
                stringResource(Res.string.agent_proposal_action_copy_text),
                style = MaterialTheme.typography.labelMedium,
            )
        }
        TextButton(
            onClick = onDiscard,
            enabled = actionsEnabled,
            modifier = Modifier.height(30.dp).testTag("agent-proposal-discard-${proposal.id}"),
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
        ) {
            Text(
                stringResource(Res.string.agent_proposal_action_discard),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * 渲染展开提案卡右上角的克制状态徽标（去除大红错误胶囊，采用温和中性标签）。
 */
@Composable
private fun ProposalStatusBadge(
    proposal: AgentMutationProposal,
    conflict: AgentProposalConflictState,
) {
    val (bgColor: Color, fgColor: Color, text: String) = when (conflict.kind) {
        AgentProposalConflictKind.STALE_REVISION -> Triple(
            MaterialTheme.colorScheme.surfaceContainerHighest,
            MaterialTheme.colorScheme.onSurfaceVariant,
            stringResource(Res.string.agent_proposal_expired_badge),
        )
        AgentProposalConflictKind.UNSAVED_EDITOR_DIRTY -> Triple(
            MaterialTheme.colorScheme.surfaceContainerHighest,
            MaterialTheme.colorScheme.onSurfaceVariant,
            stringResource(Res.string.agent_proposal_status_dirty),
        )
        AgentProposalConflictKind.TARGET_MISSING -> Triple(
            MaterialTheme.colorScheme.surfaceContainerHighest,
            MaterialTheme.colorScheme.onSurfaceVariant,
            stringResource(Res.string.agent_proposal_status_missing),
        )
        AgentProposalConflictKind.NONE -> if (proposal.kind == AgentProposalKind.CREATE_NOTE) {
            Triple(
                MaterialTheme.colorScheme.secondaryContainer,
                MaterialTheme.colorScheme.onSecondaryContainer,
                stringResource(Res.string.agent_proposal_status_new_draft),
            )
        } else {
            Triple(
                MaterialTheme.colorScheme.surface,
                MaterialTheme.colorScheme.onSurfaceVariant,
                stringResource(Res.string.agent_proposal_status_base_ok, formatShortRevision(proposal.expectedRevision)),
            )
        }
    }

    Surface(
        color = bgColor,
        contentColor = fgColor,
        shape = MaterialTheme.shapes.extraSmall,
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
        )
    }
}

/**
 * 返回温和去噪的冲突或过期说明文案，替代旧版暴露内部修订号的大红报错语句。
 */
@Composable
private fun formatSoftConflictMessage(conflict: AgentProposalConflictState): String = when (conflict.kind) {
    AgentProposalConflictKind.STALE_REVISION -> stringResource(Res.string.agent_proposal_expired_soft_hint)
    AgentProposalConflictKind.UNSAVED_EDITOR_DIRTY -> stringResource(Res.string.agent_proposal_dirty_soft_hint)
    AgentProposalConflictKind.TARGET_MISSING -> stringResource(Res.string.agent_proposal_missing_soft_hint)
    AgentProposalConflictKind.NONE -> ""
}

/**
 * 格式化展开提案卡包含的元数据与局部块补丁统计摘要行。
 */
@Composable
private fun formatProposalSummaryLine(proposal: AgentMutationProposal): String {
    if (proposal.kind == AgentProposalKind.CREATE_NOTE) {
        return stringResource(Res.string.agent_proposal_summary_create, proposal.items.size)
    }
    val metaCount = proposal.metadataItemCount
    val blockCount = proposal.blockItemCount
    return when {
        metaCount > 0 && blockCount > 0 -> stringResource(Res.string.agent_proposal_summary_both, metaCount, blockCount)
        metaCount > 0 -> stringResource(Res.string.agent_proposal_summary_meta_only, metaCount)
        else -> stringResource(Res.string.agent_proposal_summary_blocks_only, blockCount)
    }
}

/**
 * 格式化紧凑单行记录条右侧的简短变更数量摘要。
 */
@Composable
private fun formatCompactProposalMeta(
    proposal: AgentMutationProposal,
    applied: Boolean,
): String {
    if (applied && !proposal.appliedSummary.isNullOrBlank()) {
        val raw = proposal.appliedSummary!!.trim()
        return if (raw.all { it.isDigit() || it == '/' || it == ' ' }) {
            stringResource(Res.string.agent_proposal_compact_applied_count, raw)
        } else {
            raw
        }
    }
    if (proposal.kind == AgentProposalKind.CREATE_NOTE) {
        return stringResource(Res.string.agent_proposal_compact_create, proposal.items.size)
    }
    val metaCount = proposal.metadataItemCount
    val blockCount = proposal.blockItemCount
    return when {
        metaCount > 0 && blockCount > 0 -> stringResource(Res.string.agent_proposal_compact_meta_blocks, metaCount, blockCount)
        metaCount > 0 -> stringResource(Res.string.agent_proposal_compact_meta_only, metaCount)
        else -> stringResource(Res.string.agent_proposal_compact_blocks_only, blockCount)
    }
}
