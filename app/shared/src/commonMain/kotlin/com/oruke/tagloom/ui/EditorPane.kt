package com.oruke.tagloom.ui

import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.oruke.tagloom.core.model.BlockId
import com.oruke.tagloom.core.model.CodeBlockContent
import com.oruke.tagloom.core.model.PropertyDefinition
import com.oruke.tagloom.core.model.PropertyId
import com.oruke.tagloom.core.model.TagDefinition
import com.oruke.tagloom.editor.EditorCursorTarget
import com.oruke.tagloom.editor.EditorDocument
import com.oruke.tagloom.editor.EditorFoldState
import com.oruke.tagloom.editor.EditorFoldingEngine
import com.oruke.tagloom.editor.OutlineHeadingItem
import com.oruke.tagloom.editor.PropertyDefinitionDestination
import com.oruke.tagloom.editor.TagloomEditorState
import com.oruke.tagloom.editor.editableRichText
import com.oruke.tagloom.editor.insertImportedAttachments
import com.oruke.tagloom.editor.revealLinkBlock
import com.oruke.tagloom.editor.search.NoteSearchState
import com.oruke.tagloom.editor.selectTab
import com.oruke.tagloom.editor.visibleBlockDepth
import com.oruke.tagloom.editor.visibleEditorBlocks
import com.oruke.tagloom.editor.visibleRootEditorBlocks
import com.oruke.tagloom.platform.DocumentExportFormat
import com.oruke.tagloom.theme.LocalAppearanceSettings
import com.oruke.tagloom.ui.search.LocalNoteSearch
import com.oruke.tagloom.ui.search.NoteSearchOverlay
import kotlinx.coroutines.launch

/**
 * 渲染以连续写作为主、顶部通栏始终置顶且右侧支持双模式大纲的页面编辑器。
 *
 * @param state 编辑器状态。
 * @param document 当前选中文档。
 * @param search 当前笔记的临时查找会话。
 * @param onCloseSearch 关闭查找并恢复宿主键盘焦点。
 * @param databaseController Database Block 使用的目录和写入控制器。
 * @param onCreateDatabaseBlock 通过指定文本 Block 创建并绑定 Database 的动作。
 * @param onExport 请求按目标格式导出当前页面。
 * @param onSaveRequest 请求立即保存当前页面。
 * @param onWorkspaceMenuRequest 可选工作区维护菜单入口。
 * @param onSaveTagDefinition 持久化工作区标签定义。
 * @param onSavePropertyDefinition 持久化工作区属性定义。
 * @param onCreatePropertyOption 持久化并选择一个自由属性选项。
 * @param saving 当前是否正在写入加密快照。
 * @param modifier 外部布局修饰符。
 * @param searchMenu 搜索入口关联的浮层。
 * @param workspaceMenu 工作区操作入口关联的浮层。
 */
@Composable
internal fun EditorPane(
    state: TagloomEditorState,
    document: EditorDocument,
    search: NoteSearchState,
    onCloseSearch: () -> Unit,
    databaseController: DatabaseEditorController? = null,
    onCreateDatabaseBlock: (BlockId) -> Unit = {},
    onExport: (DocumentExportFormat) -> Unit,
    onSaveRequest: () -> Unit,
    onWorkspaceMenuRequest: (() -> Unit)? = null,
    onSaveTagDefinition: (TagDefinition, Boolean) -> Unit,
    onSavePropertyDefinition: (PropertyDefinition, PropertyDefinitionDestination) -> Unit,
    onCreatePropertyOption: (PropertyId, String) -> Unit,
    saving: Boolean = false,
    modifier: Modifier = Modifier,
    searchMenu: (@Composable () -> Unit)? = null,
    workspaceMenu: (@Composable () -> Unit)? = null,
    outlineToggleSignal: Long = 0L,
    onNavigateBack: (() -> Unit)? = null,
    onNavigateForward: (() -> Unit)? = null,
    onOpenShortcuts: (() -> Unit)? = null,
    onTogglePin: (() -> Unit)? = null,
) {
    var cursorRequest by remember(document.id) { mutableStateOf<EditorCursorTarget?>(null) }
    var commandMenuBlockId by remember(document.id) { mutableStateOf<BlockId?>(null) }
    val foldState = remember(document.id) { EditorFoldState() }
    var outlinePinned by remember(document.id) { mutableStateOf(false) }
    LaunchedEffect(state.pendingCursorTarget) {
        val pending = state.pendingCursorTarget ?: return@LaunchedEffect
        cursorRequest = pending
        state.pendingCursorTarget = null
    }
    LaunchedEffect(outlineToggleSignal) {
        if (outlineToggleSignal > 0L) {
            outlinePinned = !outlinePinned
        }
    }
    val paneScope = rememberCoroutineScope()
    val allVisibleBlocks = state.visibleEditorBlocks(document.note)
    val rootBlocks = state.visibleRootEditorBlocks(document.note)
    val activeBlocks = remember(document.note.blocks) { document.note.blocks.filterNot { it.deleted } }
    val hiddenRootIds = EditorFoldingEngine.computeHiddenBlockIds(rootBlocks, activeBlocks, foldState)
    val displayedRootBlocks = rootBlocks.filterNot { it.id in hiddenRootIds }
    val outlineItems = EditorFoldingEngine.extractOutline(state, document.note, foldState)
    val firstBlock = allVisibleBlocks.firstOrNull { block ->
        block.editableRichText() != null || block.content is CodeBlockContent
    }
    val listState = rememberLazyListState()
    val hasScrolled by remember(document.id) {
        derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 4 }
    }
    val scrolledPastTitle by remember(document.id) {
        derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 72 }
    }
    val activeOutlineHeadingId by remember(outlineItems, displayedRootBlocks) {
        derivedStateOf {
            if (outlineItems.isEmpty()) return@derivedStateOf null
            val firstBlockIndex = (listState.firstVisibleItemIndex - 1).coerceAtLeast(0)
            val outlineByRoot = outlineItems.associateBy { it.rootBlockId }
            var matched: BlockId? = null
            for (i in 0..firstBlockIndex.coerceAtMost(displayedRootBlocks.lastIndex)) {
                outlineByRoot[displayedRootBlocks[i].id]?.let { matched = it.blockId }
            }
            matched ?: outlineItems.firstOrNull()?.blockId
        }
    }
    val links = LocalWorkspaceLinks.current
    val attachments = LocalWorkspaceAttachments.current
    val agentController = LocalWorkspaceAgentHarness.current
    LaunchedEffect(document.id) {
        if (agentController?.saveOrganizeBanner?.proposal?.noteId != document.id) {
            agentController?.dismissSaveOrganizeBanner()
        }
    }
    val activeDiffProposal = agentController?.activeReviewProposalForEditor(document.id)
    val agentHighlight = agentController?.highlightedCitation
    LaunchedEffect(agentHighlight?.version, document.id) {
        val highlight = agentHighlight ?: return@LaunchedEffect
        if (highlight.noteId != document.id) return@LaunchedEffect
        val targetBlockId = highlight.blockId
        if (targetBlockId == null) {
            listState.scrollToItem(0)
            return@LaunchedEffect
        }
        val rootId = state.revealLinkBlock(targetBlockId) ?: targetBlockId
        foldState.revealBlock(rootId, rootBlocks, activeBlocks)
        val refreshedHidden = EditorFoldingEngine.computeHiddenBlockIds(rootBlocks, activeBlocks, foldState)
        val position = rootBlocks.filterNot { it.id in refreshedHidden }.indexOfFirst { it.id == rootId }
        if (position >= 0) {
            listState.scrollToItem(position + 1)
        }
    }
    LaunchedEffect(links?.revealBlockId, document.id) {
        val target = links?.revealBlockId ?: return@LaunchedEffect
        val root = state.revealLinkBlock(target) ?: return@LaunchedEffect
        foldState.revealBlock(root, rootBlocks, activeBlocks)
        val refreshedHidden = EditorFoldingEngine.computeHiddenBlockIds(rootBlocks, activeBlocks, foldState)
        val position = rootBlocks.filterNot { it.id in refreshedHidden }.indexOfFirst { it.id == root }
        if (position >= 0) {
            listState.scrollToItem(position + 1)
            links.revealBlockId = null
        }
    }
    LaunchedEffect(search.active, search.navigationVersion) {
        val text = search.activeText ?: return@LaunchedEffect
        search.revealTabs()
        text.rootBlockId?.let { foldState.revealBlock(it, rootBlocks, activeBlocks) }
        val refreshedHidden = EditorFoldingEngine.computeHiddenBlockIds(rootBlocks, activeBlocks, foldState)
        val position = if (text.rootBlockId == null) 0 else rootBlocks.filterNot { it.id in refreshedHidden }
            .indexOfFirst { it.id == text.rootBlockId }.takeIf { it >= 0 }?.plus(1) ?: return@LaunchedEffect
        listState.scrollToItem(position)
        search.revealedVersion = search.navigationVersion
    }
    LaunchedEffect(search.focusReturnVersion) {
        if (search.isOpen || search.focusReturnVersion == 0) return@LaunchedEffect
        val text = search.returnText ?: return@LaunchedEffect
        // 原输入框可能已被 LazyColumn 回收或藏在其他页签，先重新创建它，再恢复真实输入焦点。
        text.tabs.forEach { state.selectTab(it.containerId, it.tabId) }
        search.restoreReturnSelection()
        text.rootBlockId?.let { foldState.revealBlock(it, rootBlocks, activeBlocks) }
        val refreshedHidden = EditorFoldingEngine.computeHiddenBlockIds(rootBlocks, activeBlocks, foldState)
        val position = if (text.rootBlockId == null) 0 else rootBlocks.filterNot { it.id in refreshedHidden }
            .indexOfFirst { it.id == text.rootBlockId }.takeIf { it >= 0 }?.plus(1) ?: return@LaunchedEffect
        listState.scrollToItem(position)
        search.revealedFocusVersion = search.focusReturnVersion
    }

    val onSelectOutlineItem: (OutlineHeadingItem) -> Unit = { item ->
        state.revealLinkBlock(item.blockId)
        foldState.revealBlock(item.rootBlockId, rootBlocks, activeBlocks)
        val refreshedHidden = EditorFoldingEngine.computeHiddenBlockIds(rootBlocks, activeBlocks, foldState)
        val position = rootBlocks.filterNot { it.id in refreshedHidden }
            .indexOfFirst { it.id == item.rootBlockId }
        if (position >= 0) {
            paneScope.launch { listState.animateScrollToItem(position + 1) }
        }
    }
    val onToggleHeadingFold: (BlockId) -> Unit = { targetId ->
        activeBlocks.firstOrNull { it.id == targetId }?.let(foldState::toggle)
    }

    CompositionLocalProvider(
        LocalNoteSearch provides search,
        LocalEditorFoldState provides foldState,
    ) {
        EditorBlockDragScope(state, document.id, listState, modifier) {
            DocumentSelectionScope(state, listState, onCursorRequest = { cursorRequest = it }) {
                val drag = LocalEditorBlockDrag.current
                val dropAnchorId = state.selection.blockId ?: rootBlocks.lastOrNull()?.id
                Surface(
                    Modifier
                        .fillMaxSize()
                        .externalAttachmentDropTarget(
                            enabled = attachments != null && dropAnchorId != null && activeDiffProposal == null,
                            onFilesDropped = { droppedFiles ->
                                val gateway = attachments ?: return@externalAttachmentDropTarget
                                val anchorId = dropAnchorId ?: return@externalAttachmentDropTarget
                                paneScope.launch {
                                    val imported = droppedFiles.mapNotNull { item ->
                                        runCatching { gateway.importBytes(item.fileName, item.mimeType, item.bytes) }.getOrNull()
                                    }
                                    if (imported.isNotEmpty()) {
                                        state.insertImportedAttachments(anchorId, imported)
                                    }
                                }
                            },
                        )
                        .testTag("editor-pane"),
                    color = MaterialTheme.colorScheme.surface,
                ) {
                    val editorFullWidth = LocalAppearanceSettings.current.preferences.editorFullWidth
                    if (activeDiffProposal != null) {
                        BoxWithConstraints(Modifier.fillMaxSize()) {
                            val wideViewport = maxWidth >= 600.dp
                            Column(
                                modifier = Modifier.fillMaxSize().testTag("editor-inplace-diff-container"),
                            ) {
                                EditorStickyTopBar(
                                    state = state,
                                    document = document,
                                    saving = saving,
                                    scrolledPastTitle = true,
                                    hasScrolled = true,
                                    wideViewport = wideViewport,
                                    isDiffReview = true,
                                    outlineItems = outlineItems,
                                    activeOutlineHeadingId = activeOutlineHeadingId,
                                    outlinePinned = outlinePinned,
                                    onToggleOutlinePinned = { outlinePinned = !outlinePinned },
                                    onSelectOutlineItem = onSelectOutlineItem,
                                    onToggleHeadingFold = onToggleHeadingFold,
                                    onCollapseAllHeadings = { foldState.collapseAllHeadings(rootBlocks) },
                                    onExpandAll = { foldState.expandAll(activeBlocks) },
                                    onScrollToTop = {},
                                    onExport = onExport,
                                    onSaveRequest = onSaveRequest,
                                    onWorkspaceMenuRequest = onWorkspaceMenuRequest,
                                    searchMenu = searchMenu,
                                    workspaceMenu = workspaceMenu,
                                )
                                CenteredEditorContent(modifier = Modifier.weight(1f)) { _ ->
                                    AgentSharedDiffDocumentView(
                                        controller = agentController,
                                        proposal = activeDiffProposal,
                                        targetDocument = document,
                                        contentPadding = PaddingValues(top = 12.dp, bottom = 48.dp),
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                }
                            }
                        }
                    } else {
                        NoteSearchOverlay(search, onCloseSearch) { searchEntryModifier ->
                            BoxWithConstraints(Modifier.fillMaxSize()) {
                                val wideViewport = maxWidth >= 600.dp
                                Column(Modifier.fillMaxSize()) {
                                    EditorStickyTopBar(
                                        state = state,
                                        document = document,
                                        saving = saving,
                                        scrolledPastTitle = scrolledPastTitle,
                                        hasScrolled = hasScrolled,
                                        wideViewport = wideViewport,
                                        isDiffReview = false,
                                        outlineItems = outlineItems,
                                        activeOutlineHeadingId = activeOutlineHeadingId,
                                        outlinePinned = outlinePinned,
                                        onToggleOutlinePinned = { outlinePinned = !outlinePinned },
                                        onSelectOutlineItem = onSelectOutlineItem,
                                        onToggleHeadingFold = onToggleHeadingFold,
                                        onCollapseAllHeadings = { foldState.collapseAllHeadings(rootBlocks) },
                                        onExpandAll = { foldState.expandAll(activeBlocks) },
                                        onScrollToTop = { paneScope.launch { listState.animateScrollToItem(0) } },
                                        onExport = onExport,
                                        onSaveRequest = onSaveRequest,
                                        onWorkspaceMenuRequest = onWorkspaceMenuRequest,
                                        searchMenu = searchMenu,
                                        workspaceMenu = workspaceMenu,
                                        searchEntryModifier = searchEntryModifier,
                                        onNavigateBack = onNavigateBack,
                                        onNavigateForward = onNavigateForward,
                                        onTogglePin = onTogglePin,
                                    )
                                    Row(Modifier.weight(1f).fillMaxWidth()) {
                                        Box(Modifier.weight(1f).fillMaxSize()) {
                                            LazyColumn(
                                                modifier = Modifier.fillMaxSize().testTag("editor-block-list"),
                                                state = listState,
                                                contentPadding = PaddingValues(top = 20.dp, bottom = 64.dp),
                                            ) {
                                                item(key = "page-header") {
                                                    CenteredEditorContent { _ ->
                                                        PageHeader(
                                                            state = state,
                                                            document = document,
                                                            firstBlock = firstBlock,
                                                            onCursorRequest = { target -> cursorRequest = target },
                                                            onSaveRequest = onSaveRequest,
                                                            onSaveTagDefinition = onSaveTagDefinition,
                                                            onSavePropertyDefinition = onSavePropertyDefinition,
                                                            onCreatePropertyOption = onCreatePropertyOption,
                                                        )
                                                    }
                                                }
                                                itemsIndexed(
                                                    items = displayedRootBlocks,
                                                    key = { _, block -> block.id.value },
                                                ) { _, block ->
                                                    CenteredEditorContent(
                                                        includeGutter = true,
                                                        modifier = Modifier.zIndex(if (block.id in drag?.liftedIds.orEmpty()) 1f else 0f)
                                                            // 只动画重排，避免 Markdown 转换替换输入框时延迟销毁旧焦点节点。
                                                            .animateItem(
                                                                fadeInSpec = null,
                                                                fadeOutSpec = null,
                                                                placementSpec = if (drag?.activeId != null || drag?.releasedPositions?.isNotEmpty() == true) {
                                                                    null
                                                                } else {
                                                                    tween(220)
                                                                },
                                                            ),
                                                    ) { _ ->
                                                        EditorBlockRow(
                                                            state = state,
                                                            databaseController = databaseController,
                                                            block = block,
                                                            depth = state.visibleBlockDepth(block, document.note),
                                                            cursorRequest = cursorRequest,
                                                            commandMenuBlockId = commandMenuBlockId,
                                                            onCursorRequest = { target -> cursorRequest = target },
                                                            onCursorConsumed = { cursorRequest = null },
                                                            onCommandMenuRequest = { blockId -> commandMenuBlockId = blockId },
                                                            onCommandMenuDismiss = { commandMenuBlockId = null },
                                                            onCreateDatabaseBlock = onCreateDatabaseBlock,
                                                            onOpenNote = state::selectDocument,
                                                            onSaveRequest = onSaveRequest,
                                                        )
                                                    }
                                                }
                                            }
                                            // 标准阅读宽且未钉住时保留右侧悬浮刻度条；宽幅模式正文铺满右侧，自动避让改由顶栏图标开关大纲。
                                            if (wideViewport && !outlinePinned && !editorFullWidth && outlineItems.isNotEmpty()) {
                                                EditorFloatingOutlineRail(
                                                    items = outlineItems,
                                                    activeHeadingId = activeOutlineHeadingId,
                                                    onPinOutline = { outlinePinned = true },
                                                    onSelectHeading = onSelectOutlineItem,
                                                    onToggleHeadingFold = onToggleHeadingFold,
                                                    onCollapseAllHeadings = { foldState.collapseAllHeadings(rootBlocks) },
                                                    onExpandAll = { foldState.expandAll(activeBlocks) },
                                                    modifier = Modifier
                                                        .align(Alignment.TopEnd)
                                                        .padding(top = 20.dp, end = 12.dp),
                                                )
                                            }
                                            if (state.selection.isNotEmpty && !search.isOpen) {
                                                SelectionFormattingToolbar(state = state)
                                            }
                                            if (agentController != null) {
                                                EditorAgentQuickAttachToast(
                                                    controller = agentController,
                                                    documentId = document.id,
                                                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 18.dp),
                                                )
                                            }
                                            DocumentTimestamps(
                                                document = document,
                                                onOpenShortcuts = onOpenShortcuts,
                                                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = 12.dp),
                                            )
                                        }
                                        if (wideViewport && outlinePinned && outlineItems.isNotEmpty()) {
                                            EditorDockedOutlinePanel(
                                                items = outlineItems,
                                                activeHeadingId = activeOutlineHeadingId,
                                                onClose = { outlinePinned = false },
                                                onSelectHeading = onSelectOutlineItem,
                                                onToggleHeadingFold = onToggleHeadingFold,
                                                onCollapseAllHeadings = { foldState.collapseAllHeadings(rootBlocks) },
                                                onExpandAll = { foldState.expandAll(activeBlocks) },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 将标题、属性和正文放入同一阅读栏（支持「标准居中 760dp / 宽幅铺满」切换），并为 Block 操作保留对称边距。
 *
 * @param includeGutter 是否将手柄及对称留白纳入真实布局范围。
 * @param modifier 外层列表位移动画与绘制顺序。
 * @param content 阅读栏内的编辑内容，接收当前编辑视口是否具备宽幅切换意义的布尔值（`maxWidth >= 600.dp`）。
 */
@Composable
private fun CenteredEditorContent(
    includeGutter: Boolean = false,
    modifier: Modifier = Modifier,
    content: @Composable (canToggleWidth: Boolean) -> Unit,
) {
    val editorFullWidth = LocalAppearanceSettings.current.preferences.editorFullWidth
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val canToggleWidth = maxWidth >= 600.dp
        // 宽幅与标准模式均需保留 >= BLOCK_GUTTER_WIDTH 的对称外边距，且宽幅模式外边距不大于标准模式，
        // 确保标题栏与带手柄/折叠槽位的正文严格对齐，且切换宽幅时阅读栏只增不减。
        val horizontalPadding = when {
            !canToggleWidth || editorFullWidth -> BLOCK_GUTTER_WIDTH
            else -> (BLOCK_GUTTER_WIDTH + 8.dp).coerceAtLeast(48.dp)
        }
        val availableWidth = (maxWidth - horizontalPadding * 2).coerceAtLeast(0.dp)
        val contentWidth = if (editorFullWidth) {
            availableWidth
        } else {
            availableWidth.coerceAtMost(EDITOR_CONTENT_WIDTH)
        }
        val columnWidth = if (includeGutter) {
            (contentWidth + BLOCK_GUTTER_WIDTH * 2).coerceAtMost(maxWidth)
        } else {
            contentWidth
        }
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .width(columnWidth)
                .testTag("editor-reading-column"),
        ) {
            content(canToggleWidth)
        }
    }
}

/** 编辑正文的最大舒适宽度。 */
private val EDITOR_CONTENT_WIDTH = 760.dp
