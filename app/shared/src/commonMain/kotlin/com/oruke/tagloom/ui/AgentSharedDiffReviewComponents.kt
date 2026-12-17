package com.oruke.tagloom.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.oruke.tagloom.core.ai.AgentMutationProposal
import com.oruke.tagloom.core.ai.AgentProposalItemKind
import com.oruke.tagloom.core.model.Block
import com.oruke.tagloom.editor.EditorDocument
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import tagloom.app.shared.generated.resources.Res
import tagloom.app.shared.generated.resources.agent_diff_apply_all
import tagloom.app.shared.generated.resources.agent_diff_apply_selected
import tagloom.app.shared.generated.resources.agent_diff_error_apply_failed
import tagloom.app.shared.generated.resources.agent_diff_exit_review
import tagloom.app.shared.generated.resources.agent_diff_expand_unchanged
import tagloom.app.shared.generated.resources.agent_diff_mode_preview
import tagloom.app.shared.generated.resources.agent_diff_mode_source
import tagloom.app.shared.generated.resources.agent_diff_nav_counter
import tagloom.app.shared.generated.resources.agent_diff_nav_next
import tagloom.app.shared.generated.resources.agent_diff_nav_prev
import tagloom.app.shared.generated.resources.agent_diff_selected_count
import tagloom.app.shared.generated.resources.agent_diff_single_applied_toast
import tagloom.app.shared.generated.resources.agent_diff_untouched_caption
import tagloom.app.shared.generated.resources.agent_proposal_action_copy_text
import tagloom.app.shared.generated.resources.agent_proposal_action_recalc
import tagloom.app.shared.generated.resources.agent_proposal_copied_toast
import tagloom.app.shared.generated.resources.agent_proposal_dirty_soft_hint
import tagloom.app.shared.generated.resources.agent_proposal_expired_soft_hint
import tagloom.app.shared.generated.resources.agent_proposal_missing_soft_hint
import tagloom.app.shared.generated.resources.ic_copy
import tagloom.app.shared.generated.resources.ic_refresh

/**
 * 全屏 Agent 工作台右侧滑出面板与笔记编辑页左侧正文区 100% 共用的 IDEA 风格原位对照 Diff 文档视图。
 *
 * 布局结构：
 * 1. 顶部**永久吸顶工具栏**（位于滚动列表之外）：变更计数与 `↑/↓` 导航、`渲染预览 | 源码 Diff` 双视图切换、
 *    `应用所选变更 (N)` / `全部应用` 与 `退出审阅` 始终常驻可见，不再随长笔记滚动消失；
 * 2. 下方滚动文档流：自动折叠远离变更的长段未改动上下文，变更块支持逐项勾选与「应用此块 ✓」立即单块原子落盘。
 *
 * @param controller 双形态 Agent 控制器。
 * @param proposal 当前正在审阅的修改提案。
 * @param targetDocument 编辑器中的目标笔记快照（新建笔记提案或目标缺失时为空）。
 * @param contentPadding 滚动容器内边距。
 * @param modifier 外部布局修饰符。
 */
@Composable
internal fun AgentSharedDiffDocumentView(
    controller: WorkspaceAgentHarnessController,
    proposal: AgentMutationProposal,
    targetDocument: EditorDocument?,
    contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val conflict = controller.evaluateProposalConflict(proposal)
    var viewMode by remember { mutableStateOf(AgentDiffViewMode.RENDERED_PREVIEW) }
    var expandedGroupIds by remember(proposal.id) { mutableStateOf<Set<String>>(emptySet()) }
    var activeChangeIndex by remember(proposal.id) { mutableIntStateOf(0) }
    var feedbackToast by remember { mutableStateOf<String?>(null) }

    val copiedLabel = stringResource(Res.string.agent_proposal_copied_toast)
    val singleAppliedLabel = stringResource(Res.string.agent_diff_single_applied_toast)

    val titleItem = remember(proposal.items) {
        proposal.items.firstOrNull { it.kind == AgentProposalItemKind.TITLE }
    }
    val blocksById = remember(targetDocument?.note?.blocks) {
        targetDocument?.note?.blocks.orEmpty().associateBy(Block::id)
    }
    val rows = remember(proposal, targetDocument?.note, expandedGroupIds, titleItem != null) {
        buildDiffCanvasRows(
            proposal = proposal,
            targetDocument = targetDocument,
            expandedGroupIds = expandedGroupIds,
            titleChangeCount = if (titleItem != null) 1 else 0,
        )
    }

    // 计算每一处变更项在 LazyColumn 中的精确位置下标（header 占 index 0），支持 ↑ / ↓ 快速定位
    val changeListPositions = remember(rows, titleItem != null) {
        buildList {
            if (titleItem != null) add(0)
            rows.forEachIndexed { idx, row ->
                if (row is DiffCanvasRow.PatchItemRow) add(idx + 1)
            }
        }
    }
    val totalChanges = changeListPositions.size
    if (totalChanges > 0 && activeChangeIndex >= totalChanges) {
        activeChangeIndex = totalChanges - 1
    }

    fun jumpToChange(targetIdx: Int) {
        if (totalChanges == 0) return
        val clamped = targetIdx.coerceIn(0, totalChanges - 1)
        activeChangeIndex = clamped
        val listIndex = changeListPositions[clamped]
        scope.launch { listState.animateScrollToItem(listIndex) }
    }

    if (feedbackToast != null) {
        LaunchedEffect(feedbackToast) {
            delay(1800)
            feedbackToast = null
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        // 永久吸顶审阅工具栏（不随文档滚动消失）
        AgentDiffStickyToolbar(
            proposal = proposal,
            conflict = conflict,
            viewMode = viewMode,
            activeChangeIndex = activeChangeIndex,
            totalChanges = totalChanges,
            busy = controller.proposalBusy,
            errorNoticeCode = controller.proposalNoticeCode,
            feedbackToast = feedbackToast,
            onViewModeChange = { viewMode = it },
            onPrevChange = { jumpToChange(if (activeChangeIndex <= 0) totalChanges - 1 else activeChangeIndex - 1) },
            onNextChange = { jumpToChange(if (activeChangeIndex >= totalChanges - 1) 0 else activeChangeIndex + 1) },
            onApplySelected = { scope.launch { controller.applyProposal(proposal.id, applyAll = false) } },
            onApplyAll = { scope.launch { controller.applyProposal(proposal.id, applyAll = true) } },
            onExitReview = controller::closeProposalDiff,
            onRecalculate = { scope.launch { controller.recalculateProposal(proposal.id) } },
            onCopiedText = { feedbackToast = copiedLabel },
        )

        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .testTag("agent-shared-diff-canvas"),
            contentPadding = contentPadding,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item(key = "diff-note-title-header") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = proposal.noteTitle,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    if (titleItem != null) {
                        AgentIdeaDiffItemCard(
                            item = titleItem,
                            viewMode = viewMode,
                            anchorBlock = null,
                            canCommit = !conflict.hasConflict,
                            enabled = !controller.proposalBusy,
                            highlighted = totalChanges > 1 && activeChangeIndex == 0,
                            onToggleAccepted = { accepted ->
                                scope.launch { controller.toggleProposalItem(proposal.id, titleItem.id, accepted) }
                            },
                            onApplySingle = {
                                scope.launch {
                                    if (controller.applyProposalItem(proposal.id, titleItem.id)) {
                                        feedbackToast = singleAppliedLabel
                                    }
                                }
                            },
                        )
                    }
                }
            }

            items(rows, key = { it.key }) { row ->
                when (row) {
                    is DiffCanvasRow.PatchItemRow -> {
                        val anchor = row.item.targetBlockId?.let { blocksById[it] }
                        AgentIdeaDiffItemCard(
                            item = row.item,
                            viewMode = viewMode,
                            anchorBlock = anchor,
                            canCommit = !conflict.hasConflict,
                            enabled = !controller.proposalBusy,
                            highlighted = totalChanges > 1 && activeChangeIndex == row.changeIndex,
                            onToggleAccepted = { accepted ->
                                scope.launch { controller.toggleProposalItem(proposal.id, row.item.id, accepted) }
                            },
                            onApplySingle = {
                                scope.launch {
                                    if (controller.applyProposalItem(proposal.id, row.item.id)) {
                                        feedbackToast = singleAppliedLabel
                                    }
                                }
                            },
                        )
                    }
                    is DiffCanvasRow.UntouchedBlockRow -> {
                        UntouchedContextBlockCard(row.block)
                    }
                    is DiffCanvasRow.CollapsedUntouchedGroup -> {
                        CollapsedUntouchedContextBar(
                            group = row,
                            onExpand = { expandedGroupIds = expandedGroupIds + row.id },
                        )
                    }
                }
            }
        }
    }
}

/**
 * 渲染固定在审阅视口顶部的 IDEA 风格工具栏：变更跳转导航、渲染/源码视图切换与主提交操作。
 */
@OptIn(ExperimentalLayoutApi::class)
@Suppress("DEPRECATION")
@Composable
private fun AgentDiffStickyToolbar(
    proposal: AgentMutationProposal,
    conflict: AgentProposalConflictState,
    viewMode: AgentDiffViewMode,
    activeChangeIndex: Int,
    totalChanges: Int,
    busy: Boolean,
    errorNoticeCode: String?,
    feedbackToast: String?,
    onViewModeChange: (AgentDiffViewMode) -> Unit,
    onPrevChange: () -> Unit,
    onNextChange: () -> Unit,
    onApplySelected: () -> Unit,
    onApplyAll: () -> Unit,
    onExitReview: () -> Unit,
    onRecalculate: () -> Unit,
    onCopiedText: () -> Unit,
) {
    val clipboard = LocalClipboardManager.current
    val containerColor = if (conflict.hasConflict) {
        MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.42f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerLow
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("agent-diff-review-banner"),
        color = containerColor,
        shadowElevation = 1.dp,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // 第一行：变更统计、↑ / ↓ 跳转器与「渲染预览 | 源码 Diff」分段切换
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = if (totalChanges > 0) {
                            stringResource(Res.string.agent_diff_nav_counter, activeChangeIndex + 1, totalChanges)
                        } else {
                            stringResource(
                                Res.string.agent_diff_selected_count,
                                proposal.acceptedItemCount,
                                proposal.items.size,
                            )
                        },
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                    )

                    if (totalChanges > 1) {
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            DiffNavStepButton(
                                label = "↑",
                                contentDesc = stringResource(Res.string.agent_diff_nav_prev),
                                testTag = "agent-diff-nav-prev",
                                onClick = onPrevChange,
                            )
                            DiffNavStepButton(
                                label = "↓",
                                contentDesc = stringResource(Res.string.agent_diff_nav_next),
                                testTag = "agent-diff-nav-next",
                                onClick = onNextChange,
                            )
                        }
                    }

                    Text(
                        text = "· ${stringResource(Res.string.agent_diff_selected_count, proposal.acceptedItemCount, proposal.items.size)}",
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )

                    DiffViewModeSegmentedToggle(
                        viewMode = viewMode,
                        onSelect = onViewModeChange,
                    )
                }

                // 冲突或瞬时反馈提示条（过期/脏草稿采用克制中性提示，不再使用大红字告警）
                if (conflict.hasConflict) {
                    val conflictMsg = when (conflict.kind) {
                        AgentProposalConflictKind.STALE_REVISION -> stringResource(Res.string.agent_proposal_expired_soft_hint)
                        AgentProposalConflictKind.UNSAVED_EDITOR_DIRTY -> stringResource(Res.string.agent_proposal_dirty_soft_hint)
                        AgentProposalConflictKind.TARGET_MISSING -> stringResource(Res.string.agent_proposal_missing_soft_hint)
                        AgentProposalConflictKind.NONE -> ""
                    }
                    Surface(
                        modifier = Modifier.fillMaxWidth().testTag("agent-diff-banner-conflict"),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        shape = RoundedCornerShape(6.dp),
                        border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.72f)),
                    ) {
                        Text(
                            text = conflictMsg,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else if (errorNoticeCode == "apply_failed") {
                    Text(
                        text = stringResource(Res.string.agent_diff_error_apply_failed),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                } else if (feedbackToast != null) {
                    Text(
                        text = feedbackToast,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Medium,
                    )
                }

                // 第二行：提交与退出操作按钮
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Button(
                        onClick = onApplySelected,
                        enabled = !busy && !conflict.hasConflict && proposal.acceptedItemCount > 0,
                        modifier = Modifier.height(32.dp).testTag("agent-diff-apply-button"),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = stringResource(Res.string.agent_diff_apply_selected, proposal.acceptedItemCount),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }

                    if (!conflict.hasConflict && proposal.acceptedItemCount < proposal.items.size) {
                        OutlinedButton(
                            onClick = onApplyAll,
                            enabled = !busy,
                            modifier = Modifier.height(32.dp).testTag("agent-diff-apply-all-button"),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Text(
                                text = stringResource(Res.string.agent_diff_apply_all),
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    }

                    OutlinedButton(
                        onClick = onExitReview,
                        enabled = !busy,
                        modifier = Modifier.height(32.dp).testTag("agent-diff-exit-button"),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = stringResource(Res.string.agent_diff_exit_review),
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }

                    if (conflict.hasConflict && conflict.kind != AgentProposalConflictKind.TARGET_MISSING) {
                        OutlinedButton(
                            onClick = onRecalculate,
                            enabled = !busy,
                            modifier = Modifier.height(32.dp).testTag("agent-diff-recalc-button"),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Icon(painterResource(Res.drawable.ic_refresh), null, Modifier.size(13.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(
                                stringResource(Res.string.agent_proposal_action_recalc),
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    }

                    if (conflict.hasConflict) {
                        TextButton(
                            onClick = {
                                runCatching { clipboard.setText(AnnotatedString(formatProposalSuggestedText(proposal))) }
                                onCopiedText()
                            },
                            modifier = Modifier.height(32.dp).testTag("agent-diff-copy-button"),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        ) {
                            Icon(painterResource(Res.drawable.ic_copy), null, Modifier.size(13.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(
                                stringResource(Res.string.agent_proposal_action_copy_text),
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    }
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

/** 渲染「上一处 / 下一处变更」紧凑步进按钮。 */
@Composable
private fun DiffNavStepButton(
    label: String,
    contentDesc: String,
    testTag: String,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .clip(RoundedCornerShape(5.dp))
            .clickable(onClick = onClick)
            .testTag(testTag),
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(5.dp),
        border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Box(
            modifier = Modifier.size(width = 24.dp, height = 22.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

/** 渲染「渲染预览 | 源码 Diff」紧凑双态分段开关。 */
@Composable
private fun DiffViewModeSegmentedToggle(
    viewMode: AgentDiffViewMode,
    onSelect: (AgentDiffViewMode) -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(6.dp),
        border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(
            modifier = Modifier.padding(2.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            DiffModeChip(
                text = stringResource(Res.string.agent_diff_mode_preview),
                selected = viewMode == AgentDiffViewMode.RENDERED_PREVIEW,
                testTag = "agent-diff-mode-preview",
                onClick = { onSelect(AgentDiffViewMode.RENDERED_PREVIEW) },
            )
            DiffModeChip(
                text = stringResource(Res.string.agent_diff_mode_source),
                selected = viewMode == AgentDiffViewMode.IDEA_SOURCE,
                testTag = "agent-diff-mode-source",
                onClick = { onSelect(AgentDiffViewMode.IDEA_SOURCE) },
            )
        }
    }
}

/** 渲染单个视图模式分段胶囊项。 */
@Composable
private fun DiffModeChip(
    text: String,
    selected: Boolean,
    testTag: String,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .clickable(onClick = onClick)
            .testTag(testTag),
        color = if (selected) MaterialTheme.colorScheme.surface else androidx.compose.ui.graphics.Color.Transparent,
        contentColor = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        shape = RoundedCornerShape(4.dp),
        shadowElevation = if (selected) 0.5.dp else 0.dp,
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
        )
    }
}

/**
 * 渲染紧邻变更的未改动上下文段落（干净低噪，彻底移除原始 `BlockId:` 技术标识）。
 */
@Composable
private fun UntouchedContextBlockCard(block: Block) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 2.dp)
            .testTag("agent-diff-untouched-${block.id.value}"),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = formatBlockContextText(block),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.82f),
        )
    }
}

/**
 * 渲染被折叠收纳的长段未改动上下文提示条，点击后就地展开全部原段落。
 */
@Composable
private fun CollapsedUntouchedContextBar(
    group: DiffCanvasRow.CollapsedUntouchedGroup,
    onExpand: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .clickable(onClick = onExpand)
            .testTag("agent-diff-expand-group-${group.id}"),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(6.dp),
        border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Text(
                text = "⋯ ${stringResource(Res.string.agent_diff_expand_unchanged, group.blocks.size)} · ${stringResource(Res.string.agent_diff_untouched_caption)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
