package com.oruke.tagloom.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.oruke.tagloom.core.model.ObjectId
import com.oruke.tagloom.core.model.SystemDatabaseDefinitions
import com.oruke.tagloom.core.workspace.MemoryNoteSchemas
import com.oruke.tagloom.core.workspace.WorkspaceDefaults
import com.oruke.tagloom.editor.EditorDocument
import com.oruke.tagloom.editor.TagloomEditorState
import com.oruke.tagloom.editor.pinnedDocuments
import com.oruke.tagloom.editor.resolveNoteAiAccessPolicy
import com.oruke.tagloom.platform.WorkspaceAgentThreadEntry
import com.oruke.tagloom.platform.WorkspaceStorageMode
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import tagloom.app.shared.generated.resources.*

/**
 * 渲染工作区唯一单左栏导航（搜索、`+ 新建笔记 / ✦ 新会话`、`全部笔记` 系统页、`最近会话 Top 5`、`最近笔记 Top 5` 与设置入口）。
 *
 * 严格去除冗余顶层「Agent 工作台」菜单项，并保障点击「最近会话」与「最近笔记」纯浏览切换时列表零跳动。
 */
@Composable
internal fun WorkspaceSidebar(
    state: TagloomEditorState,
    searchFocusRequester: FocusRequester,
    onCreateDocument: () -> Unit,
    onSelectDocument: (ObjectId) -> Unit = state::selectDocument,
    onOpenSettings: (() -> Unit)? = null,
    settingsSelected: Boolean = false,
    onOpenSupertags: () -> Unit = {},
    supertagsSelected: Boolean = false,
    modifier: Modifier = Modifier,
    storageMode: WorkspaceStorageMode = WorkspaceStorageMode.LOCAL,
    onOpenLinks: (() -> Unit)? = null,
    linksSelected: Boolean = false,
    onOpenAllNotes: (() -> Unit)? = null,
    allNotesSelected: Boolean = false,
    onOpenMemoryCenter: (() -> Unit)? = null,
    memoryCenterSelected: Boolean = false,
    onDismissSpecialPages: () -> Unit = {},
    onOpenCommandPalette: (() -> Unit)? = null,
    onDeleteDocument: ((EditorDocument) -> Unit)? = null,
    onTogglePinDocument: ((ObjectId) -> Unit)? = null,
    onMovePinnedDocument: ((ObjectId, Int) -> Unit)? = null,
    onNotify: ((String) -> Unit)? = null,
) {
    val agentController = LocalWorkspaceAgentHarness.current
    val scope = rememberCoroutineScope()
    val nonSystemNoteCount = state.documents.count { !SystemDatabaseDefinitions.isProtectedSystemPage(it.id) }
    val activeMemoryCount = state.documents.count { doc ->
        !SystemDatabaseDefinitions.isProtectedSystemPage(doc.id) &&
            MemoryNoteSchemas.isMemoryNote(doc.note, state.tagDefinitions) &&
            (MemoryNoteSchemas.stringProperty(doc.note, MemoryNoteSchemas.STATUS_PROPERTY_ID) ?: MemoryNoteSchemas.STATUS_ACTIVE) ==
            MemoryNoteSchemas.STATUS_ACTIVE
    }

    Surface(
        modifier = modifier.fillMaxHeight().testTag("workspace-sidebar"),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(Modifier.fillMaxHeight()) {
            WorkspaceIdentity()
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                SidebarSearchField(state, searchFocusRequester, onOpenCommandPalette)
                SidebarQuickActionsRow(
                    hasAgentHarness = agentController?.available == true,
                    onCreateNote = onCreateDocument,
                    onCreateThread = {
                        onDismissSpecialPages()
                        scope.launch { agentController?.startNewThread(incognito = false, openFullScreen = true) }
                    },
                )
                Column(
                    modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    if (onOpenAllNotes != null) {
                        SidebarPrimaryNavItem(
                            icon = Res.drawable.ic_database_grid,
                            label = stringResource(Res.string.agent_sidebar_all_notes_db),
                            count = nonSystemNoteCount,
                            selected = allNotesSelected,
                            testTag = "all-notes-navigation",
                            onClick = onOpenAllNotes,
                        )
                    }
                    if (onOpenMemoryCenter != null) {
                        SidebarPrimaryNavItem(
                            icon = Res.drawable.ic_sparkle,
                            label = stringResource(Res.string.memory_center_title),
                            count = activeMemoryCount,
                            selected = memoryCenterSelected,
                            testTag = "memory-center-navigation",
                            onClick = onOpenMemoryCenter,
                        )
                    }
                    if (onOpenLinks != null) {
                        SidebarPrimaryNavItem(
                            icon = Res.drawable.ic_link,
                            label = stringResource(Res.string.link_library),
                            count = null,
                            selected = linksSelected,
                            testTag = "link-navigation",
                            onClick = onOpenLinks,
                        )
                    }
                    SidebarPrimaryNavItem(
                        icon = Res.drawable.ic_supertag,
                        label = stringResource(Res.string.supertag_library),
                        count = null,
                        selected = supertagsSelected,
                        testTag = "supertag-navigation",
                        onClick = onOpenSupertags,
                    )
                }
            }

            HorizontalDivider(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                thickness = TagloomSurfaceTokens.HairlineBorderWidth,
                color = tagloomSubtleDividerColor(),
            )

            val pinnedNotes = state.pinnedDocuments()
            val topThreads = if (agentController?.available == true) agentController.recentTopThreads else emptyList()
            val displayedNotes = agentController?.recentTopNotes
                ?: state.visibleDocuments.filterNot { SystemDatabaseDefinitions.isProtectedSystemPage(it.id) }

            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (pinnedNotes.isNotEmpty()) {
                    item(key = "pinned-notes-header") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 8.dp, end = 4.dp, top = 2.dp, bottom = 4.dp)
                                .testTag("sidebar-pinned-section"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(
                                painter = painterResource(Res.drawable.ic_pin),
                                contentDescription = null,
                                modifier = Modifier.size(11.dp),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                text = stringResource(Res.string.sidebar_pinned_section),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.weight(1f))
                            Text(
                                text = pinnedNotes.size.toString(),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    items(pinnedNotes, key = { document -> "pinned-${document.id.value}" }) { document ->
                        val pinIdx = pinnedNotes.indexOfFirst { it.id == document.id }
                        val noteSelected = !settingsSelected && !supertagsSelected && !linksSelected &&
                            !allNotesSelected && !memoryCenterSelected && agentController?.fullScreenAgentActive != true &&
                            document.id == state.selectedDocumentId
                        SidebarDocumentItem(
                            state = state,
                            document = document,
                            selected = noteSelected,
                            pinnedSectionItem = true,
                            canMovePinUp = pinIdx > 0,
                            canMovePinDown = pinIdx in 0 until pinnedNotes.lastIndex,
                            onClick = { onSelectDocument(document.id) },
                            onDeleteDocument = onDeleteDocument,
                            onTogglePin = onTogglePinDocument?.let { toggle -> { toggle(document.id) } },
                            onMovePinUp = onMovePinnedDocument?.let { move -> { move(document.id, -1) } },
                            onMovePinDown = onMovePinnedDocument?.let { move -> { move(document.id, 1) } },
                            onNotify = onNotify,
                        )
                    }
                    item(key = "pinned-notes-spacer") {
                        Spacer(Modifier.height(6.dp))
                    }
                }
                if (agentController?.available == true) {
                    item(key = "recent-threads-header") {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(start = 8.dp, end = 4.dp, top = 2.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                stringResource(Res.string.agent_sidebar_recent_threads),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.weight(1f))
                            SidebarSectionIconAction(
                                icon = Res.drawable.ic_incognito,
                                description = stringResource(Res.string.agent_sidebar_incognito_thread),
                                testTag = "sidebar-new-incognito-thread",
                                onClick = {
                                    onDismissSpecialPages()
                                    scope.launch { agentController.startNewThread(incognito = true, openFullScreen = true) }
                                },
                            )
                            SidebarSectionTextAction(
                                label = stringResource(Res.string.agent_sidebar_view_all),
                                testTag = "sidebar-all-threads",
                                onClick = { agentController.historyDialogOpen = true },
                            )
                        }
                    }

                    if (topThreads.isEmpty()) {
                        item(key = "empty-threads") {
                            Text(
                                stringResource(Res.string.agent_sidebar_empty_threads),
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    } else {
                        items(topThreads, key = { "thread-${it.id.value}" }) { entry ->
                            val selected = !settingsSelected && !supertagsSelected && !linksSelected &&
                                agentController.fullScreenAgentActive && agentController.selectedThreadId == entry.id
                            SidebarThreadItem(
                                entry = entry,
                                selected = selected,
                                onClick = {
                                    onDismissSpecialPages()
                                    scope.launch { agentController.selectThreadForViewing(entry.id, openFullScreen = true) }
                                },
                            )
                        }
                    }
                }

                item(key = "recent-notes-header") {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = 8.dp, end = 4.dp, top = 10.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            stringResource(
                                if (agentController != null) Res.string.agent_sidebar_recent_notes
                                else Res.string.editor_sidebar_all_notes,
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.weight(1f))
                        if (onOpenAllNotes != null) {
                            SidebarSectionTextAction(
                                label = stringResource(Res.string.agent_sidebar_view_all),
                                testTag = "sidebar-all-notes-more",
                                onClick = onOpenAllNotes,
                            )
                        } else {
                            Text(
                                displayedNotes.size.toString(),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                items(displayedNotes, key = { document -> document.id.value }) { document ->
                    val noteSelected = !settingsSelected && !supertagsSelected && !linksSelected &&
                        !allNotesSelected && !memoryCenterSelected && agentController?.fullScreenAgentActive != true &&
                        document.id == state.selectedDocumentId
                    SidebarDocumentItem(
                        state = state,
                        document = document,
                        selected = noteSelected,
                        onClick = { onSelectDocument(document.id) },
                        onDeleteDocument = onDeleteDocument,
                        onTogglePin = onTogglePinDocument?.let { toggle -> { toggle(document.id) } },
                        onNotify = onNotify,
                    )
                }
                if (displayedNotes.isEmpty()) {
                    item(key = "empty-notes") {
                        Text(
                            if (state.filterText.isBlank()) stringResource(Res.string.editor_sidebar_empty_notes)
                            else stringResource(Res.string.editor_sidebar_no_matching_notes),
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            if (onOpenSettings != null) {
                WorkspaceSettingsEntry(
                    selected = settingsSelected,
                    onClick = onOpenSettings,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
            SidebarSessionStatus(storageMode)
        }
    }
}

/**
 * 渲染侧边栏顶部主功能导航条目（带左侧选中强调条、悬停柔光底与可选右侧数量徽标）。
 *
 * @param icon 矢量图标资源。
 * @param label 功能名称。
 * @param count 可选右侧计数。
 * @param selected 当前是否选中。
 * @param testTag 自动化测试定位标识。
 * @param onClick 点击回调。
 */
@Composable
private fun SidebarPrimaryNavItem(
    icon: DrawableResource,
    label: String,
    count: Int?,
    selected: Boolean,
    testTag: String,
    onClick: () -> Unit,
) {
    SidebarNavRow(
        selected = selected,
        onClick = onClick,
        height = 33.dp,
        modifier = Modifier.testTag(testTag),
    ) { hovered, isSelected ->
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            modifier = Modifier.size(15.dp),
            tint = when {
                isSelected -> MaterialTheme.colorScheme.primary
                hovered -> MaterialTheme.colorScheme.onSurface
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
        Text(
            text = label,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (count != null) {
            Text(
                text = count.toString(),
                style = MaterialTheme.typography.labelSmall,
                color = if (isSelected) {
                    MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
    }
}

/**
 * 渲染分组标题行右侧的紧凑矢量图标动作（如无痕新会话）。
 *
 * @param icon 图标资源。
 * @param description 无障碍说明。
 * @param testTag 自动化测试标签。
 * @param onClick 点击回调。
 */
@Composable
private fun SidebarSectionIconAction(
    icon: DrawableResource,
    description: String,
    testTag: String,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val bg by animateFlatInteractiveSurfaceColor(hovered = hovered, onChromeContainer = true)
    Box(
        modifier = Modifier
            .size(22.dp)
            .clip(RoundedCornerShape(5.dp))
            .background(bg)
            .hoverable(interaction)
            .tagloomHandPointer()
            .clickable(role = Role.Button, onClick = onClick)
            .testTag(testTag),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = description,
            modifier = Modifier.size(13.dp),
            tint = if (hovered) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * 渲染分组标题行右侧的「全部」轻交互链接。
 *
 * @param label 文案。
 * @param testTag 自动化测试标签。
 * @param onClick 点击回调。
 */
@Composable
private fun SidebarSectionTextAction(
    label: String,
    testTag: String,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val bg by animateFlatInteractiveSurfaceColor(hovered = hovered, onChromeContainer = true)
    Text(
        text = label,
        modifier = Modifier
            .clip(RoundedCornerShape(5.dp))
            .background(bg)
            .hoverable(interaction)
            .tagloomHandPointer()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 2.dp)
            .testTag(testTag),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.primary,
    )
}

/** 渲染工作区品牌身份行，使用统一品牌 Logo 图标与克制层级标题。 */
@Composable
private fun WorkspaceIdentity() {
    Row(
        modifier = Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Image(
            painter = painterResource(Res.drawable.app_logo),
            contentDescription = stringResource(Res.string.workspace_app_name),
            modifier = Modifier.size(24.dp).clip(RoundedCornerShape(6.dp)),
        )
        Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
            Text(
                text = stringResource(Res.string.workspace_app_name),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = stringResource(Res.string.editor_sidebar_tagline),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * 渲染侧边栏顶部统一搜索与命令面板触发器（支持点击或 `Ctrl+K` 呼出命令面板）；
 * 未注入命令面板回调时降级保留内联笔记过滤输入框。
 */
@Composable
private fun SidebarSearchField(
    state: TagloomEditorState,
    focusRequester: FocusRequester,
    onOpenCommandPalette: (() -> Unit)? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    if (onOpenCommandPalette != null) {
        val pressed by interaction.collectIsPressedAsState()
        val background by animateFlatInteractiveSurfaceColor(
            hovered = hovered,
            pressed = pressed,
            restingColor = MaterialTheme.colorScheme.surface,
        )
        val borderColor by animateColorAsState(
            targetValue = if (hovered) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.outlineVariant,
            animationSpec = tween(TagloomSurfaceTokens.INTERACTION_ANIMATION_MS),
            label = "sidebarPaletteTriggerBorder",
        )
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .height(32.dp)
                .hoverable(interaction)
                .tagloomHandPointer()
                .clickable(
                    interactionSource = interaction,
                    indication = null,
                    role = Role.Button,
                    onClick = onOpenCommandPalette,
                )
                .testTag("sidebar-command-palette-trigger"),
            color = background,
            shape = RoundedCornerShape(TagloomSurfaceTokens.ControlCornerRadius),
            border = BorderStroke(TagloomSurfaceTokens.HairlineBorderWidth, borderColor),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    painter = painterResource(Res.drawable.ic_search),
                    contentDescription = null,
                    modifier = Modifier.size(13.dp),
                    tint = if (hovered) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = stringResource(Res.string.command_palette_trigger_hint),
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                KeycapBadge(text = "Ctrl+K")
            }
        }
        return
    }

    var focused by remember { mutableStateOf(false) }
    val borderColor by animateColorAsState(
        targetValue = when {
            focused -> MaterialTheme.colorScheme.primary.copy(alpha = 0.72f)
            hovered -> MaterialTheme.colorScheme.outline
            else -> MaterialTheme.colorScheme.outlineVariant
        },
        animationSpec = tween(TagloomSurfaceTokens.INTERACTION_ANIMATION_MS),
        label = "sidebarSearchBorder",
    )
    Surface(
        modifier = Modifier.hoverable(interaction),
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(TagloomSurfaceTokens.ControlCornerRadius),
        border = BorderStroke(
            width = if (focused) 1.25.dp else TagloomSurfaceTokens.HairlineBorderWidth,
            color = borderColor,
        ),
    ) {
        BasicTextField(
            value = state.filterText,
            onValueChange = { value -> state.filterText = value },
            modifier = Modifier
                .fillMaxWidth()
                .height(32.dp)
                .focusRequester(focusRequester)
                .onFocusChanged { focused = it.isFocused },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodySmall.copy(color = MaterialTheme.colorScheme.onSurface),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            decorationBox = { innerTextField ->
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        painter = painterResource(Res.drawable.ic_search),
                        contentDescription = null,
                        modifier = Modifier.size(13.dp),
                        tint = if (focused) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Box(Modifier.weight(1f)) {
                        if (state.filterText.isBlank()) {
                            Text(
                                text = stringResource(Res.string.editor_sidebar_search_notes),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        innerTextField()
                    }
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        shape = RoundedCornerShape(4.dp),
                    ) {
                        Text(
                            text = "⌘K",
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            },
        )
    }
}

/** 渲染左栏顶部 `[+ 新建笔记]` 与 `[✦ 新会话]` 并排快捷按钮组（带顺滑悬停/按压态与手型光标）。 */
@Composable
private fun SidebarQuickActionsRow(
    hasAgentHarness: Boolean,
    onCreateNote: () -> Unit,
    onCreateThread: () -> Unit,
) {
    val noteInteraction = remember { MutableInteractionSource() }
    val noteHovered by noteInteraction.collectIsHoveredAsState()
    val notePressed by noteInteraction.collectIsPressedAsState()
    val noteBg by animateColorAsState(
        targetValue = when {
            notePressed -> MaterialTheme.colorScheme.primary.copy(alpha = 0.86f)
            noteHovered -> MaterialTheme.colorScheme.primary.copy(alpha = 0.92f)
            else -> MaterialTheme.colorScheme.primary
        },
        animationSpec = tween(TagloomSurfaceTokens.INTERACTION_ANIMATION_MS),
        label = "sidebarNewNoteBg",
    )

    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Surface(
            modifier = Modifier
                .weight(1f)
                .hoverable(noteInteraction)
                .tagloomHandPointer()
                .clickable(
                    interactionSource = noteInteraction,
                    indication = null,
                    role = Role.Button,
                    onClick = onCreateNote,
                )
                .testTag("sidebar-new-note"),
            color = noteBg,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            shape = RoundedCornerShape(TagloomSurfaceTokens.ControlCornerRadius),
        ) {
            Row(
                modifier = Modifier.height(31.dp).padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = if (hasAgentHarness) "+ ${stringResource(Res.string.agent_sidebar_new_note)}"
                    else stringResource(Res.string.editor_sidebar_new_note),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
        }
        if (hasAgentHarness) {
            val threadInteraction = remember { MutableInteractionSource() }
            val threadHovered by threadInteraction.collectIsHoveredAsState()
            val threadPressed by threadInteraction.collectIsPressedAsState()
            val threadBg by animateFlatInteractiveSurfaceColor(
                hovered = threadHovered,
                pressed = threadPressed,
                restingColor = MaterialTheme.colorScheme.surface,
            )
            Surface(
                modifier = Modifier
                    .weight(1f)
                    .hoverable(threadInteraction)
                    .tagloomHandPointer()
                    .clickable(
                        interactionSource = threadInteraction,
                        indication = null,
                        role = Role.Button,
                        onClick = onCreateThread,
                    )
                    .testTag("sidebar-new-thread"),
                color = threadBg,
                contentColor = MaterialTheme.colorScheme.onSurface,
                shape = RoundedCornerShape(TagloomSurfaceTokens.ControlCornerRadius),
                border = BorderStroke(
                    TagloomSurfaceTokens.HairlineBorderWidth,
                    if (threadHovered) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.outlineVariant,
                ),
            ) {
                Row(
                    modifier = Modifier.height(31.dp).padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
                ) {
                    Icon(
                        painterResource(Res.drawable.ic_sparkle),
                        null,
                        Modifier.size(13.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        stringResource(Res.string.agent_sidebar_new_thread),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/** 渲染「最近会话 Top 5」中的单条对话项（点击仅查看，绝不跳序）。 */
@Composable
private fun SidebarThreadItem(
    entry: WorkspaceAgentThreadEntry,
    selected: Boolean,
    onClick: () -> Unit,
) {
    SidebarNavRow(
        selected = selected,
        onClick = onClick,
        height = 30.dp,
        modifier = Modifier.testTag("sidebar-thread-${entry.id.value}"),
    ) { _, isSelected ->
        Icon(
            painter = painterResource(if (entry.incognito) Res.drawable.ic_incognito else Res.drawable.ic_sparkle),
            contentDescription = null,
            modifier = Modifier.size(13.dp),
            tint = if (entry.incognito) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary,
        )
        Text(
            text = entry.thread.title,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
        )
    }
}

/** 渲染侧栏「置顶」或「最近笔记」中的单篇笔记导航行、类型图标、AI 访问策略徽章及右键 / 悬停 `⋯` 快捷菜单。 */
@Composable
private fun SidebarDocumentItem(
    state: TagloomEditorState,
    document: EditorDocument,
    selected: Boolean,
    pinnedSectionItem: Boolean = false,
    canMovePinUp: Boolean = false,
    canMovePinDown: Boolean = false,
    onClick: () -> Unit,
    onDeleteDocument: ((EditorDocument) -> Unit)? = null,
    onTogglePin: (() -> Unit)? = null,
    onMovePinUp: (() -> Unit)? = null,
    onMovePinDown: (() -> Unit)? = null,
    onNotify: ((String) -> Unit)? = null,
) {
    val policy = state.resolveNoteAiAccessPolicy(document.note).effectivePolicy
    var contextMenuOpen by remember(document.id, pinnedSectionItem) { mutableStateOf(false) }
    val enableContextMenu = onDeleteDocument != null || onTogglePin != null
    val primaryTag = remember(document.note.directTagIds, state.tagDefinitions.toList()) {
        val primaryId = document.note.directTagIds.firstOrNull { it != WorkspaceDefaults.DEFAULT_NOTE_TAG_ID }
            ?: WorkspaceDefaults.DEFAULT_NOTE_TAG_ID
        state.tagDefinitions.firstOrNull { it.id == primaryId }
    }
    val rowTag = if (pinnedSectionItem) "sidebar-pinned-note-${document.id.value}" else "sidebar-note-${document.id.value}"

    SidebarNavRow(
        selected = selected,
        onClick = onClick,
        height = 31.dp,
        modifier = Modifier
            .onTagloomSecondaryClick(enabled = enableContextMenu) { contextMenuOpen = true }
            .testTag(rowTag),
    ) { hovered, isSelected ->
        if (pinnedSectionItem) {
            val tagColors = resolveTagloomChipColors(primaryTag?.colorToken)
            val hasColor = TagloomColorPalette.swatchFor(primaryTag?.colorToken) != null
            if (primaryTag?.iconKey != null) {
                SupertagIcon(
                    key = primaryTag.iconKey,
                    modifier = Modifier.size(13.dp),
                    tint = if (hasColor) tagColors.content else MaterialTheme.colorScheme.primary,
                )
            } else {
                Icon(
                    painter = painterResource(Res.drawable.ic_pin),
                    contentDescription = null,
                    modifier = Modifier.size(12.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
        }
        Text(
            text = document.note.title.ifBlank { stringResource(Res.string.editor_sidebar_untitled_note) },
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
        )
        AiAccessPolicyBadge(policy = policy, showAllow = false)
        if (document.dirty) {
            Surface(Modifier.size(6.dp), color = MaterialTheme.colorScheme.primary, shape = CircleShape) {}
        }
        if (enableContextMenu) {
            Box(contentAlignment = Alignment.Center) {
                if (hovered || isSelected || contextMenuOpen) {
                    val moreInteraction = remember { MutableInteractionSource() }
                    val moreHovered by moreInteraction.collectIsHoveredAsState()
                    val moreBg by animateFlatInteractiveSurfaceColor(
                        hovered = moreHovered || contextMenuOpen,
                        onChromeContainer = true,
                    )
                    Box(
                        modifier = Modifier
                            .size(20.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(moreBg)
                            .hoverable(moreInteraction)
                            .tagloomHandPointer()
                            .clickable(
                                interactionSource = moreInteraction,
                                indication = null,
                                role = Role.Button,
                                onClick = { contextMenuOpen = true },
                            )
                            .testTag(
                                if (pinnedSectionItem) "sidebar-pinned-more-${document.id.value}"
                                else "sidebar-doc-more-${document.id.value}",
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(Res.drawable.ic_more),
                            contentDescription = stringResource(Res.string.sidebar_note_menu_more),
                            modifier = Modifier.size(13.dp),
                            tint = when {
                                moreHovered || contextMenuOpen -> MaterialTheme.colorScheme.onSurface
                                hovered -> MaterialTheme.colorScheme.onSurfaceVariant
                                else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
                            },
                        )
                    }
                }
                SidebarNoteContextMenu(
                    state = state,
                    document = document,
                    expanded = contextMenuOpen,
                    onDismiss = { contextMenuOpen = false },
                    onRequestDelete = { target -> onDeleteDocument?.invoke(target) },
                    onNotify = { message -> onNotify?.invoke(message) },
                    onTogglePin = onTogglePin,
                    canMovePinUp = canMovePinUp,
                    canMovePinDown = canMovePinDown,
                    onMovePinUp = onMovePinUp,
                    onMovePinDown = onMovePinDown,
                )
            }
        }
    }
}

/** 渲染底部当前设备工作区解锁状态与存储模式。 */
@Composable
private fun SidebarSessionStatus(mode: WorkspaceStorageMode) {
    HorizontalDivider(thickness = TagloomSurfaceTokens.HairlineBorderWidth, color = tagloomSubtleDividerColor())
    Row(
        modifier = Modifier.fillMaxWidth().height(38.dp).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        TagloomStatusDot(active = true)
        Text(
            stringResource(
                if (mode == WorkspaceStorageMode.SERVER) Res.string.workspace_mode_server_unlocked
                else Res.string.editor_sidebar_status_local_unlocked,
            ),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
