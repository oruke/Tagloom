package com.oruke.tagloom.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.oruke.tagloom.core.model.AiAccessPolicy
import com.oruke.tagloom.core.model.BlockId
import com.oruke.tagloom.editor.EditorDocument
import com.oruke.tagloom.editor.OutlineHeadingItem
import com.oruke.tagloom.editor.TagloomEditorState
import com.oruke.tagloom.editor.peekBackDocument
import com.oruke.tagloom.editor.peekForwardDocument
import com.oruke.tagloom.editor.resolveNoteAiAccessPolicy
import com.oruke.tagloom.platform.DocumentExportFormat
import com.oruke.tagloom.ui.search.LocalNoteSearch
import com.oruke.tagloom.ui.search.NoteSearchEntry
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import tagloom.app.shared.generated.resources.Res
import tagloom.app.shared.generated.resources.agent_organize_button
import tagloom.app.shared.generated.resources.agent_organize_button_tooltip
import tagloom.app.shared.generated.resources.agent_organize_locked_tooltip
import tagloom.app.shared.generated.resources.agent_organize_no_changes
import tagloom.app.shared.generated.resources.agent_organize_running
import tagloom.app.shared.generated.resources.agent_toggle_companion
import tagloom.app.shared.generated.resources.editor_export_html_description
import tagloom.app.shared.generated.resources.editor_export_html_name
import tagloom.app.shared.generated.resources.editor_export_markdown_description
import tagloom.app.shared.generated.resources.editor_export_markdown_name
import tagloom.app.shared.generated.resources.editor_export_pdf_description
import tagloom.app.shared.generated.resources.editor_export_pdf_name
import tagloom.app.shared.generated.resources.editor_export_word_description
import tagloom.app.shared.generated.resources.editor_export_word_name
import tagloom.app.shared.generated.resources.editor_page_breadcrumb_note
import tagloom.app.shared.generated.resources.editor_page_export
import tagloom.app.shared.generated.resources.editor_page_more_actions
import tagloom.app.shared.generated.resources.editor_page_saved
import tagloom.app.shared.generated.resources.editor_page_saving
import tagloom.app.shared.generated.resources.editor_page_unsaved
import tagloom.app.shared.generated.resources.editor_sidebar_untitled_note
import tagloom.app.shared.generated.resources.editor_topbar_export_tooltip
import tagloom.app.shared.generated.resources.editor_topbar_outline_close
import tagloom.app.shared.generated.resources.editor_topbar_outline_empty
import tagloom.app.shared.generated.resources.editor_topbar_outline_open
import tagloom.app.shared.generated.resources.editor_topbar_scroll_to_top
import tagloom.app.shared.generated.resources.ic_ai_organize
import tagloom.app.shared.generated.resources.ic_arrow_back
import tagloom.app.shared.generated.resources.ic_export
import tagloom.app.shared.generated.resources.editor_nav_back
import tagloom.app.shared.generated.resources.editor_nav_back_to
import tagloom.app.shared.generated.resources.editor_nav_forward
import tagloom.app.shared.generated.resources.editor_nav_forward_to
import tagloom.app.shared.generated.resources.ic_more
import tagloom.app.shared.generated.resources.ic_outline
import tagloom.app.shared.generated.resources.ic_pin
import tagloom.app.shared.generated.resources.ic_sparkle
import tagloom.app.shared.generated.resources.note_pin_action
import tagloom.app.shared.generated.resources.note_unpin_action

/** 桌面端笔记置顶顶栏高度（与右侧 `AgentCompanionPane` 顶栏严格平齐）。 */
internal val EDITOR_TOP_BAR_HEIGHT_DESKTOP = 46.dp

/** 触控端笔记置顶顶栏高度，兼顾手指点击热区与窄屏紧凑排布。 */
internal val EDITOR_TOP_BAR_HEIGHT_TOUCH = 50.dp

/** 顶栏标准矢量图标尺寸。 */
internal val EDITOR_TOP_BAR_ICON_SIZE = 17.dp

/**
 * 渲染编辑器始终置顶的通栏头部条（固定于正文滚动容器上方，并与右侧伴随栏顶栏高度和分隔线平齐）。
 *
 * 左侧在位于顶部时展示「笔记 / 保存状态」，当正文滚过文档标题或处于原位 Diff 审阅态时平滑切换为当前笔记标题
 * （点击可平滑回到顶部）与保存状态指示点；右侧全量遵循「纯矢量图标 + 下方悬停提示」优先规范，
 * 按「视图结构 | AI 与权限 | 页面操作」三组排布。
 *
 * @param state 编辑器状态。
 * @param document 当前选中文档。
 * @param saving 当前是否正在落盘写入加密快照。
 * @param scrolledPastTitle 正文是否已滚动越过笔记标题区域。
 * @param hasScrolled 正文是否已产生向下滚动（用于浮现底部细分隔线）。
 * @param wideViewport 当前编辑视口是否属于宽屏（`>= 600.dp`）。
 * @param isDiffReview 当前是否处于原位 Diff 审阅模式。
 * @param outlineItems 实时扫描出的当前笔记标题大纲列表。
 * @param activeOutlineHeadingId 当前阅读视口对应的活跃大纲标题 ID。
 * @param outlinePinned 宽屏右侧常驻大纲面板是否展开钉住。
 * @param onToggleOutlinePinned 切换宽屏右侧常驻大纲面板显隐。
 * @param onSelectOutlineItem 点击大纲条目跳转到对应标题的回调。
 * @param onToggleHeadingFold 在大纲行内直接折叠或展开指定标题章节的回调。
 * @param onCollapseAllHeadings 一键折叠全部标题章节的回调。
 * @param onExpandAll 一键展开全部折叠块的回调。
 * @param onScrollToTop 点击置顶标题平滑滚回笔记顶部的回调。
 * @param onExport 请求按指定格式导出当前笔记的回调。
 * @param onSaveRequest 请求立即保存当前笔记的回调。
 * @param onWorkspaceMenuRequest 打开更多笔记操作菜单的回调。
 * @param searchMenu 可选工作区全文搜索浮层。
 * @param workspaceMenu 可选更多笔记操作下拉菜单浮层。
 * @param searchEntryModifier 笔记内查找图标用于上报锚点位置的修饰符。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EditorStickyTopBar(
    state: TagloomEditorState,
    document: EditorDocument,
    saving: Boolean,
    scrolledPastTitle: Boolean,
    hasScrolled: Boolean,
    wideViewport: Boolean,
    isDiffReview: Boolean = false,
    outlineItems: List<OutlineHeadingItem>,
    activeOutlineHeadingId: BlockId?,
    outlinePinned: Boolean,
    onToggleOutlinePinned: () -> Unit,
    onSelectOutlineItem: (OutlineHeadingItem) -> Unit,
    onToggleHeadingFold: (BlockId) -> Unit,
    onCollapseAllHeadings: () -> Unit,
    onExpandAll: () -> Unit,
    onScrollToTop: () -> Unit,
    onExport: (DocumentExportFormat) -> Unit,
    onSaveRequest: () -> Unit,
    onWorkspaceMenuRequest: (() -> Unit)? = null,
    searchMenu: (@Composable () -> Unit)? = null,
    workspaceMenu: (@Composable () -> Unit)? = null,
    searchEntryModifier: Modifier = Modifier,
    onNavigateBack: (() -> Unit)? = null,
    onNavigateForward: (() -> Unit)? = null,
    onTogglePin: (() -> Unit)? = null,
) {
    var exportMenuOpen by remember(document.id) { mutableStateOf(false) }
    val agentController = LocalWorkspaceAgentHarness.current?.takeIf { it.available }
    val saveStatusLabel = when {
        saving -> stringResource(Res.string.editor_page_saving)
        document.dirty -> stringResource(Res.string.editor_page_unsaved)
        else -> stringResource(Res.string.editor_page_saved)
    }
    val displayTitle = document.note.title.trim().ifEmpty {
        stringResource(Res.string.editor_sidebar_untitled_note)
    }
    val revSuffix = if (isDiffReview) {
        document.revision?.let { " · ${formatShortRevision("${it.actorId.value}:${it.sequence}")}" }.orEmpty()
    } else {
        ""
    }
    // 未滚动时展示极克制的 0.48 细分隔线清晰界定置顶功能栏与正文画布；滚动、Diff 审阅或展开大纲时加强至 1.0。
    val dividerAlpha by animateFloatAsState(
        targetValue = if (hasScrolled || isDiffReview || (wideViewport && outlinePinned && outlineItems.isNotEmpty())) 1f else 0.48f,
        animationSpec = tween(durationMillis = 160),
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .testTag("editor-top-bar"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(if (PlatformUsesTouchTargets) EDITOR_TOP_BAR_HEIGHT_TOUCH else EDITOR_TOP_BAR_HEIGHT_DESKTOP)
                .padding(horizontal = if (wideViewport) 16.dp else 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            // 0. 左侧历史穿梭按钮组（Alt+← / Alt+→，悬停展示目标笔记标题，无历史时柔和禁用占位零跳动）。
            if (onNavigateBack != null && onNavigateForward != null && !isDiffReview) {
                val backDoc = state.peekBackDocument()
                val forwardDoc = state.peekForwardDocument()
                val untitledFallback = stringResource(Res.string.editor_sidebar_untitled_note)
                val backTooltip = backDoc?.let { doc ->
                    stringResource(Res.string.editor_nav_back_to, doc.note.title.trim().ifEmpty { untitledFallback })
                } ?: stringResource(Res.string.editor_nav_back)
                val forwardTooltip = forwardDoc?.let { doc ->
                    stringResource(Res.string.editor_nav_forward_to, doc.note.title.trim().ifEmpty { untitledFallback })
                } ?: stringResource(Res.string.editor_nav_forward)

                Row(
                    modifier = Modifier.padding(end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(1.dp),
                ) {
                    EditorTopBarIconButton(
                        tooltip = backTooltip,
                        contentDescription = stringResource(Res.string.editor_nav_back),
                        enabled = backDoc != null,
                        buttonSize = 26.dp,
                        onClick = onNavigateBack,
                        modifier = Modifier.testTag("editor-nav-back"),
                    ) { tint ->
                        Icon(
                            painter = painterResource(Res.drawable.ic_arrow_back),
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                            tint = tint,
                        )
                    }
                    EditorTopBarIconButton(
                        tooltip = forwardTooltip,
                        contentDescription = stringResource(Res.string.editor_nav_forward),
                        enabled = forwardDoc != null,
                        buttonSize = 26.dp,
                        onClick = onNavigateForward,
                        modifier = Modifier.testTag("editor-nav-forward"),
                    ) { tint ->
                        Icon(
                            painter = painterResource(Res.drawable.ic_arrow_back),
                            contentDescription = null,
                            modifier = Modifier.size(14.dp).rotate(180f),
                            tint = tint,
                        )
                    }
                }
            }

            // 1. 左侧动态上下文区：顶处展示「笔记 / 保存状态」，滚过标题后平滑切为可点回顶的当前笔记标题。
            Box(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                AnimatedContent(
                    targetState = scrolledPastTitle || isDiffReview,
                    transitionSpec = {
                        (fadeIn(tween(160)) + slideInVertically(tween(160)) { it / 4 }) togetherWith
                            (fadeOut(tween(120)) + slideOutVertically(tween(120)) { -it / 4 })
                    },
                ) { showTitleMode ->
                    if (!showTitleMode) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = stringResource(Res.string.editor_page_breadcrumb_note),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                            Text(
                                text = "/",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.outline,
                            )
                            SaveStatusDot(
                                dirtyOrSaving = document.dirty || saving,
                                description = saveStatusLabel,
                            )
                            Text(
                                text = saveStatusLabel,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (document.dirty || saving) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    } else {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            val titleInteraction = remember { MutableInteractionSource() }
                            val titleHovered by titleInteraction.collectIsHoveredAsState()
                            val titleBg by animateColorAsState(
                                targetValue = if (titleHovered && !isDiffReview) {
                                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
                                } else {
                                    Color.Transparent
                                },
                                animationSpec = tween(120),
                            )
                            val titleContent: @Composable () -> Unit = {
                                Text(
                                    text = displayTitle,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(titleBg)
                                        .then(
                                            if (!isDiffReview) {
                                                Modifier
                                                    .hoverable(titleInteraction)
                                                    .clickable(
                                                        interactionSource = titleInteraction,
                                                        indication = null,
                                                        onClick = onScrollToTop,
                                                    )
                                                    .pointerHoverIcon(PointerIcon.Hand)
                                            } else {
                                                Modifier
                                            },
                                        )
                                        .padding(horizontal = 6.dp, vertical = 4.dp)
                                        .testTag("editor-top-bar-title"),
                                )
                            }
                            Box(Modifier.weight(1f, fill = false)) {
                                if (!isDiffReview) {
                                    AgentIconTooltip(
                                        text = stringResource(Res.string.editor_topbar_scroll_to_top),
                                        position = TooltipAnchorPosition.Below,
                                        content = titleContent,
                                    )
                                } else {
                                    titleContent()
                                }
                            }
                            AgentIconTooltip(
                                text = saveStatusLabel + revSuffix,
                                position = TooltipAnchorPosition.Below,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier
                                        .padding(horizontal = 2.dp)
                                        .testTag("editor-top-bar-save-status"),
                                ) {
                                    SaveStatusDot(
                                        dirtyOrSaving = document.dirty || saving,
                                        description = saveStatusLabel,
                                    )
                                    if (document.dirty || saving || isDiffReview) {
                                        Text(
                                            text = saveStatusLabel + revSuffix,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (document.dirty || saving) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                            maxLines = 1,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 2. 右侧三分组纯图标操作栏：视图结构 | AI 与权限 | 页面操作。
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                // 2.1 视图结构组：大纲目录 + 宽幅切换
                if (!isDiffReview) {
                    if (wideViewport) {
                        val hasOutline = outlineItems.isNotEmpty()
                        val outlineTooltip = when {
                            !hasOutline -> stringResource(Res.string.editor_topbar_outline_empty)
                            outlinePinned -> stringResource(Res.string.editor_topbar_outline_close)
                            else -> stringResource(Res.string.editor_topbar_outline_open)
                        }
                        EditorTopBarIconButton(
                            tooltip = outlineTooltip,
                            contentDescription = outlineTooltip,
                            enabled = hasOutline,
                            active = outlinePinned && hasOutline,
                            onClick = onToggleOutlinePinned,
                            modifier = Modifier.testTag("editor-outline-toggle"),
                        ) { tint ->
                            Icon(
                                painter = painterResource(Res.drawable.ic_outline),
                                contentDescription = null,
                                modifier = Modifier.size(EDITOR_TOP_BAR_ICON_SIZE),
                                tint = tint,
                            )
                        }
                    } else {
                        EditorNarrowOutlineButton(
                            items = outlineItems,
                            activeHeadingId = activeOutlineHeadingId,
                            onSelectHeading = onSelectOutlineItem,
                            onToggleHeadingFold = onToggleHeadingFold,
                            onCollapseAllHeadings = onCollapseAllHeadings,
                            onExpandAll = onExpandAll,
                        )
                    }
                }
                if (wideViewport) {
                    EditorWidthToggleButton()
                    TopBarGroupDivider()
                }

                // 2.2 AI 与权限组：AI 权限策略 + AI 智能整理 + 右侧伴随对话
                NoteAiAccessPolicyControl(
                    state = state,
                    document = document,
                    onSaveRequest = onSaveRequest,
                )
                if (agentController != null) {
                    if (!isDiffReview && agentController.enabledModels.isNotEmpty()) {
                        val organizeScope = rememberCoroutineScope()
                        val notePolicy = state.resolveNoteAiAccessPolicy(document.note).effectivePolicy
                        val isLocked = notePolicy == AiAccessPolicy.LOCKED
                        val noChangesToast = stringResource(Res.string.agent_organize_no_changes)
                        val lockedToast = stringResource(Res.string.agent_organize_locked_tooltip)
                        val organizeTooltip = when {
                            isLocked -> lockedToast
                            agentController.noteOrganizeBusy -> stringResource(Res.string.agent_organize_running)
                            else -> stringResource(Res.string.agent_organize_button_tooltip)
                        }
                        EditorTopBarIconButton(
                            tooltip = organizeTooltip,
                            contentDescription = stringResource(Res.string.agent_organize_button),
                            enabled = !isLocked && !agentController.noteOrganizeBusy && !agentController.proposalBusy,
                            active = agentController.noteOrganizeBusy,
                            onClick = {
                                organizeScope.launch {
                                    agentController.organizeNoteInEditor(
                                        noteId = document.id,
                                        noChangesToast = noChangesToast,
                                        lockedToast = lockedToast,
                                    )
                                }
                            },
                            modifier = Modifier.testTag("editor-ai-organize-button"),
                        ) { tint ->
                            if (agentController.noteOrganizeBusy) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(14.dp),
                                    strokeWidth = 1.8.dp,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            } else {
                                Icon(
                                    painter = painterResource(Res.drawable.ic_ai_organize),
                                    contentDescription = null,
                                    modifier = Modifier.size(EDITOR_TOP_BAR_ICON_SIZE),
                                    tint = tint,
                                )
                            }
                        }
                    }

                    EditorTopBarIconButton(
                        tooltip = stringResource(Res.string.agent_toggle_companion),
                        contentDescription = stringResource(Res.string.agent_toggle_companion),
                        active = agentController.companionVisible,
                        onClick = agentController::toggleCompanionPane,
                        modifier = Modifier.testTag("editor-companion-toggle"),
                    ) { tint ->
                        Icon(
                            painter = painterResource(Res.drawable.ic_sparkle),
                            contentDescription = null,
                            modifier = Modifier.size(EDITOR_TOP_BAR_ICON_SIZE),
                            tint = tint,
                        )
                    }
                }

                // 2.3 页面操作组：置顶 + 页内查找 + 导出 + 更多操作
                if (!isDiffReview) {
                    if (wideViewport) {
                        TopBarGroupDivider()
                    }
                    if (onTogglePin != null) {
                        val pinTooltip = stringResource(
                            if (document.note.pinned) Res.string.note_unpin_action else Res.string.note_pin_action,
                        )
                        EditorTopBarIconButton(
                            tooltip = pinTooltip,
                            contentDescription = pinTooltip,
                            active = document.note.pinned,
                            onClick = onTogglePin,
                            modifier = Modifier.testTag("editor-pin-toggle"),
                        ) { tint ->
                            Icon(
                                painter = painterResource(Res.drawable.ic_pin),
                                contentDescription = null,
                                modifier = Modifier.size(EDITOR_TOP_BAR_ICON_SIZE),
                                tint = tint,
                            )
                        }
                    }
                    Box {
                        LocalNoteSearch.current?.let { search ->
                            NoteSearchEntry(
                                active = search.isOpen,
                                onClick = search::open,
                                modifier = searchEntryModifier,
                            )
                        }
                        searchMenu?.invoke()
                    }
                    Box {
                        EditorTopBarIconButton(
                            tooltip = stringResource(Res.string.editor_topbar_export_tooltip),
                            contentDescription = stringResource(Res.string.editor_page_export),
                            active = exportMenuOpen,
                            onClick = { exportMenuOpen = true },
                            modifier = Modifier.testTag("editor-export-button"),
                        ) { tint ->
                            Icon(
                                painter = painterResource(Res.drawable.ic_export),
                                contentDescription = null,
                                modifier = Modifier.size(EDITOR_TOP_BAR_ICON_SIZE),
                                tint = tint,
                            )
                        }
                        TagloomDropdownMenu(
                            expanded = exportMenuOpen,
                            onDismissRequest = { exportMenuOpen = false },
                        ) {
                            ExportMenuItem(
                                label = stringResource(Res.string.editor_export_markdown_name),
                                description = stringResource(Res.string.editor_export_markdown_description),
                                format = DocumentExportFormat.MARKDOWN,
                            ) {
                                exportMenuOpen = false
                                onExport(it)
                            }
                            ExportMenuItem(
                                label = stringResource(Res.string.editor_export_html_name),
                                description = stringResource(Res.string.editor_export_html_description),
                                format = DocumentExportFormat.HTML,
                            ) {
                                exportMenuOpen = false
                                onExport(it)
                            }
                            ExportMenuItem(
                                label = stringResource(Res.string.editor_export_pdf_name),
                                description = stringResource(Res.string.editor_export_pdf_description),
                                format = DocumentExportFormat.PDF,
                            ) {
                                exportMenuOpen = false
                                onExport(it)
                            }
                            ExportMenuItem(
                                label = stringResource(Res.string.editor_export_word_name),
                                description = stringResource(Res.string.editor_export_word_description),
                                format = DocumentExportFormat.WORD,
                            ) {
                                exportMenuOpen = false
                                onExport(it)
                            }
                        }
                    }
                    if (onWorkspaceMenuRequest != null || workspaceMenu != null) {
                        Box {
                            if (onWorkspaceMenuRequest != null) {
                                EditorTopBarIconButton(
                                    tooltip = stringResource(Res.string.editor_page_more_actions),
                                    contentDescription = stringResource(Res.string.editor_page_more_actions),
                                    onClick = onWorkspaceMenuRequest,
                                    modifier = Modifier.testTag("editor-more-button"),
                                ) { tint ->
                                    Icon(
                                        painter = painterResource(Res.drawable.ic_more),
                                        contentDescription = null,
                                        modifier = Modifier.size(EDITOR_TOP_BAR_ICON_SIZE),
                                        tint = tint,
                                    )
                                }
                            }
                            workspaceMenu?.invoke()
                        }
                    }
                }
            }
        }
        HorizontalDivider(
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = dividerAlpha),
        )
    }
}

/**
 * 编辑器顶栏与大纲工具栏复用的统一无边框矢量图标按钮（带悬停柔光圆角底、激活高亮态与悬停提示气泡）。
 *
 * @param tooltip 悬停/长按时弹出的完整中文或英文提示文案。
 * @param contentDescription 无障碍与语义树操作名称。
 * @param onClick 点击动作回调。
 * @param modifier 外部修饰符与测试锚点。
 * @param enabled 是否允许点击；禁用时仍保留悬停提示以告知原因。
 * @param active 当前功能是否处于激活/高亮状态。
 * @param buttonSize 按钮外框正方形尺寸，默认桌面 `32.dp`、触控 `36.dp`。
 * @param tooltipPosition 提示气泡弹出方向，默认位于按钮正下方以免贴顶裁切。
 * @param activeContainerColor 激活态容器背景色。
 * @param activeContentColor 激活态图标着色。
 * @param containerColor 常规态容器背景色（默认透明无边框）。
 * @param contentColor 常规态图标着色。
 * @param content 接收计算后图标着色的矢量图形内容。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EditorTopBarIconButton(
    tooltip: String,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    active: Boolean = false,
    buttonSize: Dp = if (PlatformUsesTouchTargets) 36.dp else 32.dp,
    tooltipPosition: TooltipAnchorPosition = TooltipAnchorPosition.Below,
    activeContainerColor: Color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
    activeContentColor: Color = MaterialTheme.colorScheme.primary,
    containerColor: Color = Color.Transparent,
    contentColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    content: @Composable (tint: Color) -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val background by animateColorAsState(
        targetValue = when {
            !enabled -> Color.Transparent
            active && hovered -> activeContainerColor.copy(alpha = (activeContainerColor.alpha + 0.18f).coerceAtMost(1f))
            active -> activeContainerColor
            hovered -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f)
            else -> containerColor
        },
        animationSpec = tween(durationMillis = 120),
    )
    val iconTint by animateColorAsState(
        targetValue = when {
            !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.36f)
            active -> activeContentColor
            hovered -> MaterialTheme.colorScheme.onSurface
            else -> contentColor
        },
        animationSpec = tween(durationMillis = 120),
    )
    AgentIconTooltip(text = tooltip, position = tooltipPosition) {
        Box(
            modifier = modifier
                .size(buttonSize)
                .clip(RoundedCornerShape(TagloomSurfaceTokens.ControlCornerRadius))
                .background(background)
                .hoverable(interaction)
                .clickable(
                    enabled = enabled,
                    interactionSource = interaction,
                    indication = null,
                    onClick = onClick,
                )
                .then(if (enabled) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
                .semantics {
                    this.contentDescription = contentDescription
                    this.role = Role.Button
                },
            contentAlignment = Alignment.Center,
        ) {
            content(iconTint)
        }
    }
}

/**
 * 渲染顶栏左侧用于表达已保存与未保存/正在保存状态的紧凑指示圆点。
 *
 * @param dirtyOrSaving 当前是否处于未保存或正在落盘状态。
 * @param description 本地化的状态无障碍说明。
 */
@Composable
private fun SaveStatusDot(
    dirtyOrSaving: Boolean,
    description: String,
) {
    val dotColor by animateColorAsState(
        targetValue = if (dirtyOrSaving) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.outline.copy(alpha = 0.50f)
        },
        animationSpec = tween(150),
    )
    Box(
        modifier = Modifier
            .size(6.dp)
            .clip(CircleShape)
            .background(dotColor)
            .semantics { contentDescription = description },
    )
}

/**
 * 渲染顶栏右侧分组之间的极细垂直分隔线，强化三组动作的视觉扫描节奏。
 */
@Composable
private fun TopBarGroupDivider() {
    Box(
        modifier = Modifier
            .padding(horizontal = 4.dp)
            .width(1.dp)
            .height(14.dp)
            .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)),
    )
}

/**
 * 渲染导出下拉菜单中的格式名称与一句话用途。
 *
 * @param label 格式名称。
 * @param description 格式用途说明。
 * @param format 平台导出格式。
 * @param onClick 用户选择动作。
 */
@Composable
private fun ExportMenuItem(
    label: String,
    description: String,
    format: DocumentExportFormat,
    onClick: (DocumentExportFormat) -> Unit,
) {
    TagloomMenuItem(
        text = label,
        description = description,
        onClick = { onClick(format) },
    )
}
