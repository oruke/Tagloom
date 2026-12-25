package com.oruke.tagloom.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.oruke.tagloom.core.model.ObjectId
import com.oruke.tagloom.core.model.SystemDatabaseDefinitions
import com.oruke.tagloom.core.model.objectTypeState
import com.oruke.tagloom.core.workspace.WorkspaceDefaults
import com.oruke.tagloom.editor.EditorDocument
import com.oruke.tagloom.editor.TagloomEditorState
import com.oruke.tagloom.platform.WorkspaceSearchHit
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import tagloom.app.shared.generated.resources.*

/**
 * 描述全局命令面板中的一条可执行快捷命令。
 */
internal data class CommandPaletteAction(
    /** 稳定命令标识，用于过滤与测试定位。 */
    val id: String,
    /** 面向用户的本地化命令名称。 */
    val label: String,
    /** 用于模糊匹配的补充中英文关键词。 */
    val keywords: String,
    /** 右侧展示的快捷键提示文本，可为空。 */
    val shortcut: String? = null,
    /** 用户回车或点击后执行的回调。 */
    val onExecute: () -> Unit,
)

/**
 * 命令面板列表中的渲染条目，统一用于键盘 `↑/↓/Enter` 线性选择导航。
 */
private sealed interface PaletteEntry {
    /** 列表稳定 key。 */
    val key: String

    /** 笔记跳转项。 */
    data class NoteItem(
        /** 目标笔记文档。 */
        val document: EditorDocument,
        /** 可选正文全文检索摘要或标签补充说明。 */
        val subtitle: String?,
        /** 笔记类型图标键。 */
        val typeIconKey: String?,
        /** 笔记类型颜色 token。 */
        val typeColorToken: String?,
    ) : PaletteEntry {
        override val key: String = "note-${document.id.value}"
    }

    /** 快捷命令执行项。 */
    data class CommandItem(
        /** 命令定义。 */
        val action: CommandPaletteAction,
    ) : PaletteEntry {
        override val key: String = "cmd-${action.id}"
    }
}

/**
 * 渲染全局统一浮动命令面板（`Ctrl+K` 搜笔记/标签/正文/命令；输入 `>` 或 `Ctrl+Shift+P` 仅筛选命令）。
 *
 * 全程支持 `↑ / ↓ / Enter / Esc` 零鼠标导航，并异步联动加密 SQLite FTS 全文检索补充正文命中片段。
 *
 * @param state 当前编辑器状态（含内存笔记、标签与类型目录）。
 * @param initialQuery 打开时的初始查询文本（`Ctrl+Shift+P` 可传入 `"> "`）。
 * @param actions 当前工作区上下文可用的快捷命令列表。
 * @param onSelectNote 选择某篇笔记后关闭面板并跳转的回调。
 * @param onDismiss 关闭命令面板回调。
 */
@Composable
internal fun CommandPaletteDialog(
    state: TagloomEditorState,
    initialQuery: String = "",
    actions: List<CommandPaletteAction>,
    onSelectNote: (ObjectId) -> Unit,
    onDismiss: () -> Unit,
) {
    val noteActions = LocalWorkspaceNoteActions.current
    var query by remember(initialQuery) { mutableStateOf(initialQuery) }
    var selectedIndex by remember { mutableIntStateOf(0) }
    var keyboardScrollTick by remember { mutableIntStateOf(0) }
    var ftsHits by remember { mutableStateOf<List<WorkspaceSearchHit>>(emptyList()) }
    val focusRequester = remember { FocusRequester() }
    val listState = rememberLazyListState()

    val commandsOnly = query.trimStart().startsWith(">")
    val effectiveQuery = if (commandsOnly) query.trimStart().removePrefix(">").trim() else query.trim()

    // 异步联动加密 SQLite FTS 全文索引，防抖 120ms 兼顾即时手感与零主线程阻塞。
    LaunchedEffect(effectiveQuery, commandsOnly, noteActions) {
        if (commandsOnly || effectiveQuery.isEmpty() || noteActions == null) {
            ftsHits = emptyList()
            return@LaunchedEffect
        }
        delay(120L)
        ftsHits = noteActions.searchQuickHits(effectiveQuery)
    }

    val untitledLabel = stringResource(Res.string.editor_sidebar_untitled_note)
    val noteEntries = remember(state.documents.toList(), state.tagDefinitions.toList(), state.propertyDefinitions.toList(), effectiveQuery, commandsOnly, ftsHits, untitledLabel) {
        if (commandsOnly) {
            emptyList()
        } else {
            buildMatchingNoteEntries(
                state = state,
                query = effectiveQuery,
                ftsHits = ftsHits,
                untitledLabel = untitledLabel,
            )
        }
    }
    val commandEntries = remember(actions, effectiveQuery, commandsOnly) {
        val matched = actions.filter { action ->
            effectiveQuery.isEmpty() ||
                action.label.contains(effectiveQuery, ignoreCase = true) ||
                action.keywords.contains(effectiveQuery, ignoreCase = true) ||
                action.shortcut?.contains(effectiveQuery, ignoreCase = true) == true
        }
        val capped = if (!commandsOnly && effectiveQuery.isEmpty()) matched.take(6) else matched
        capped.map(PaletteEntry::CommandItem)
    }
    val allEntries: List<PaletteEntry> = remember(noteEntries, commandEntries) {
        noteEntries + commandEntries
    }

    LaunchedEffect(allEntries.size, query) {
        selectedIndex = selectedIndex.coerceIn(0, (allEntries.size - 1).coerceAtLeast(0))
    }
    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }
    LaunchedEffect(query) {
        if (allEntries.isNotEmpty()) {
            listState.scrollToItem(0)
        }
    }
    // 仅在键盘方向键切换时自动滚入可见区，避免鼠标悬停或点击瞬间把命令项从指针下方拉走。
    LaunchedEffect(keyboardScrollTick) {
        if (keyboardScrollTick > 0 && allEntries.isNotEmpty() && selectedIndex in allEntries.indices) {
            listState.animateScrollToItem(selectedIndex)
        }
    }

    /**
     * 执行当前高亮项或鼠标点选项并关闭命令面板。
     *
     * @param entry 被选中的笔记或命令条目。
     */
    fun activateEntry(entry: PaletteEntry) {
        onDismiss()
        when (entry) {
            is PaletteEntry.NoteItem -> onSelectNote(entry.document.id)
            is PaletteEntry.CommandItem -> entry.action.onExecute()
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .widthIn(max = 580.dp)
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .testTag("command-palette-dialog"),
            shape = RoundedCornerShape(TagloomSurfaceTokens.PanelCornerRadius),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(TagloomSurfaceTokens.HairlineBorderWidth, MaterialTheme.colorScheme.outlineVariant),
            tonalElevation = 0.dp,
            shadowElevation = 10.dp,
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // 1. 顶部搜索输入框与快捷键导航拦截
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        painter = painterResource(Res.drawable.ic_search),
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    BasicTextField(
                        value = query,
                        onValueChange = {
                            query = it
                            selectedIndex = 0
                        },
                        modifier = Modifier
                            .weight(1f)
                            .focusRequester(focusRequester)
                            .onPreviewKeyEvent { event ->
                                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                when (event.key) {
                                    Key.Escape -> {
                                        onDismiss()
                                        true
                                    }
                                    Key.DirectionDown -> {
                                        if (allEntries.isNotEmpty()) {
                                            selectedIndex = (selectedIndex + 1) % allEntries.size
                                            keyboardScrollTick += 1
                                        }
                                        true
                                    }
                                    Key.DirectionUp -> {
                                        if (allEntries.isNotEmpty()) {
                                            selectedIndex = (selectedIndex - 1 + allEntries.size) % allEntries.size
                                            keyboardScrollTick += 1
                                        }
                                        true
                                    }
                                    Key.Enter, Key.NumPadEnter -> {
                                        allEntries.getOrNull(selectedIndex)?.let(::activateEntry)
                                        true
                                    }
                                    else -> false
                                }
                            }
                            .testTag("command-palette-input"),
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        decorationBox = { innerTextField ->
                            Box {
                                if (query.isEmpty()) {
                                    Text(
                                        text = stringResource(Res.string.command_palette_placeholder),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                innerTextField()
                            }
                        },
                    )
                    if (query.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .size(22.dp)
                                .clip(RoundedCornerShape(5.dp))
                                .tagloomHandPointer()
                                .clickable(role = Role.Button) {
                                    query = ""
                                    selectedIndex = 0
                                }
                                .testTag("command-palette-clear"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painter = painterResource(Res.drawable.ic_close),
                                contentDescription = stringResource(Res.string.editor_action_clear),
                                modifier = Modifier.size(12.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    KeycapBadge(text = "ESC")
                }

                HorizontalDivider(
                    thickness = TagloomSurfaceTokens.HairlineBorderWidth,
                    color = tagloomSubtleDividerColor(),
                )

                // 2. 分组结果列表（最近/匹配笔记 + 快捷命令）
                if (allEntries.isEmpty()) {
                    Box(
                        modifier = Modifier.fillMaxWidth().height(120.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(Res.string.command_palette_empty),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    val notesHeader = stringResource(
                        if (effectiveQuery.isEmpty()) Res.string.command_palette_section_recent_notes
                        else Res.string.command_palette_section_notes,
                    )
                    val commandsHeader = stringResource(Res.string.command_palette_section_commands)
                    val firstCommandIndex = noteEntries.size

                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp),
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        itemsIndexed(allEntries, key = { _, entry -> entry.key }) { index, entry ->
                            if (index == 0 && noteEntries.isNotEmpty()) {
                                PaletteSectionTitle(notesHeader)
                            }
                            if (index == firstCommandIndex && commandEntries.isNotEmpty()) {
                                if (noteEntries.isNotEmpty()) {
                                    HorizontalDivider(
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                                        thickness = TagloomSurfaceTokens.HairlineBorderWidth,
                                        color = tagloomSubtleDividerColor(),
                                    )
                                }
                                PaletteSectionTitle(commandsHeader)
                            }
                            PaletteEntryRow(
                                entry = entry,
                                untitledLabel = untitledLabel,
                                selected = index == selectedIndex,
                                onHover = { selectedIndex = index },
                                onClick = { activateEntry(entry) },
                            )
                        }
                    }
                }

                HorizontalDivider(
                    thickness = TagloomSurfaceTokens.HairlineBorderWidth,
                    color = tagloomSubtleDividerColor(),
                )

                // 3. 底部极简键盘导航提示栏
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(tagloomPanelContainerColor())
                        .padding(horizontal = 14.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(Res.string.command_palette_footer_hint),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/**
 * 渲染命令面板分组小标题。
 *
 * @param title 分组名称。
 */
@Composable
private fun PaletteSectionTitle(title: String) {
    Text(
        text = title,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Medium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/**
 * 渲染命令面板单条结果行（笔记或命令），鼠标悬停同步切换高亮索引以与键盘导航统一。
 *
 * @param entry 当前条目。
 * @param untitledLabel 无标题回退文案。
 * @param selected 当前是否为键盘/悬停高亮项。
 * @param onHover 鼠标移入时同步选中索引。
 * @param onClick 点击执行该项。
 */
@Composable
private fun PaletteEntryRow(
    entry: PaletteEntry,
    untitledLabel: String,
    selected: Boolean,
    onHover: () -> Unit,
    onClick: () -> Unit,
) {
    val interaction = remember(entry.key) { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    LaunchedEffect(hovered) {
        if (hovered) onHover()
    }
    val bg by animateFlatInteractiveSurfaceColor(
        hovered = hovered,
        selected = selected,
    )
    val tag = when (entry) {
        is PaletteEntry.NoteItem -> "palette-note-${entry.document.id.value}"
        is PaletteEntry.CommandItem -> "palette-cmd-${entry.action.id}"
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(TagloomSurfaceTokens.ControlCornerRadius))
            .background(bg)
            .hoverable(interaction)
            .tagloomHandPointer()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        when (entry) {
            is PaletteEntry.NoteItem -> {
                val hasColor = TagloomColorPalette.swatchFor(entry.typeColorToken) != null
                val colors = resolveTagloomChipColors(entry.typeColorToken)
                Box(modifier = Modifier.size(18.dp), contentAlignment = Alignment.Center) {
                    if (entry.typeIconKey != null) {
                        SupertagIcon(
                            key = entry.typeIconKey,
                            modifier = Modifier.size(15.dp),
                            tint = if (hasColor) colors.content else MaterialTheme.colorScheme.primary,
                        )
                    } else if (hasColor) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(colors.dot),
                        )
                    } else {
                        Icon(
                            painter = painterResource(Res.drawable.ic_supertag),
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text(
                        text = entry.document.note.title.ifBlank { untitledLabel },
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    entry.subtitle?.takeIf(String::isNotBlank)?.let { sub ->
                        Text(
                            text = sub,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            is PaletteEntry.CommandItem -> {
                Box(modifier = Modifier.size(18.dp), contentAlignment = Alignment.Center) {
                    Text(
                        text = "›",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    text = entry.action.label,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                entry.action.shortcut?.let { keycap ->
                    KeycapBadge(text = keycap)
                }
            }
        }
    }
}

/**
 * 渲染紧凑扁平快捷键键帽徽标（用于命令面板与快捷键速查弹窗）。
 *
 * @param text 键帽显示文本（如 `Ctrl+K`、`ESC`）。
 * @param modifier 外部修饰符。
 */
@Composable
internal fun KeycapBadge(
    text: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(4.dp),
        border = BorderStroke(TagloomSurfaceTokens.HairlineBorderWidth, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * 融合内存笔记元信息（标题、普通 `#标签`、笔记类型）与加密 SQLite FTS 正文命中片段构建有序笔记结果列表。
 *
 * @param state 编辑器状态。
 * @param query 去除 `>` 后的查询词。
 * @param ftsHits FTS 索引返回的正文命中列表。
 * @param untitledLabel 无标题回退名称。
 * @return 去重并按相关度排序的笔记候选列表（最多 8 条）。
 */
private fun buildMatchingNoteEntries(
    state: TagloomEditorState,
    query: String,
    ftsHits: List<WorkspaceSearchHit>,
    untitledLabel: String,
): List<PaletteEntry.NoteItem> {
    val nonSystem = state.documents.filterNot { SystemDatabaseDefinitions.isProtectedSystemPage(it.id) }
    val tagsById = state.tagDefinitions.associateBy { it.id }
    val ordinaryTagOptions = state.propertyDefinitions
        .firstOrNull { it.id == WorkspaceDefaults.DEFAULT_TAGS_PROPERTY_ID }
        ?.options
        ?.associateBy { it.id }
        .orEmpty()
    val ftsSnippetById = ftsHits.associate { it.noteId to it.snippet.trim() }

    /**
     * 将单篇内存笔记转换为命令面板渲染条目。
     *
     * @param doc 内存文档。
     * @param snippet 可选全文命中摘要。
     * @return 带类型图标、颜色与标签摘要的 [PaletteEntry.NoteItem]。
     */
    fun toEntry(doc: EditorDocument, snippet: String?): PaletteEntry.NoteItem {
        val appliedTypeId = doc.note.objectTypeState(WorkspaceDefaults.DEFAULT_NOTE_TAG_ID).appliedTypeId
        val appliedType = appliedTypeId?.let(tagsById::get)
        val tagLabels = state.propertyEditor.stringListValue(doc.note, WorkspaceDefaults.DEFAULT_TAGS_PROPERTY_ID)
            .mapNotNull { id -> ordinaryTagOptions[id]?.label }
            .take(3)
            .joinToString(" ") { "#$it" }
        val subtitle = snippet?.takeIf(String::isNotBlank)
            ?: listOfNotNull(appliedType?.name, tagLabels.takeIf(String::isNotBlank)).joinToString(" · ").takeIf(String::isNotBlank)
        return PaletteEntry.NoteItem(
            document = doc,
            subtitle = subtitle,
            typeIconKey = appliedType?.iconKey,
            typeColorToken = appliedType?.colorToken,
        )
    }

    if (query.isEmpty()) {
        return nonSystem
            .sortedByDescending { it.updatedAt }
            .take(6)
            .map { doc -> toEntry(doc, snippet = null) }
    }

    val scored = nonSystem.mapNotNull { doc ->
        val title = doc.note.title.ifBlank { untitledLabel }
        val appliedTypeId = doc.note.objectTypeState(WorkspaceDefaults.DEFAULT_NOTE_TAG_ID).appliedTypeId
        val typeName = appliedTypeId?.let(tagsById::get)?.name.orEmpty()
        val tagNames = state.propertyEditor.stringListValue(doc.note, WorkspaceDefaults.DEFAULT_TAGS_PROPERTY_ID)
            .mapNotNull { id -> ordinaryTagOptions[id]?.label }
        val snippet = ftsSnippetById[doc.id]

        val score = when {
            title.equals(query, ignoreCase = true) -> 100
            title.startsWith(query, ignoreCase = true) -> 85
            title.contains(query, ignoreCase = true) -> 70
            tagNames.any { it.contains(query, ignoreCase = true) } -> 55
            typeName.contains(query, ignoreCase = true) -> 45
            snippet != null -> 35
            else -> 0
        }
        if (score > 0) score to toEntry(doc, snippet) else null
    }
    return scored
        .sortedByDescending { it.first }
        .take(8)
        .map { it.second }
}
