package com.oruke.tagloom.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import com.oruke.tagloom.core.ai.AgentContextRef
import com.oruke.tagloom.core.ai.AgentContextRefKind
import com.oruke.tagloom.core.ai.AgentThread
import com.oruke.tagloom.core.ai.AgentThreadMessage
import com.oruke.tagloom.core.ai.AiChatRole
import com.oruke.tagloom.core.model.ActorId
import com.oruke.tagloom.core.model.Block
import com.oruke.tagloom.core.model.BlockId
import com.oruke.tagloom.core.model.BlockTypes
import com.oruke.tagloom.core.model.CodeBlockContent
import com.oruke.tagloom.core.model.HeadingBlockContent
import com.oruke.tagloom.core.model.InlineRun
import com.oruke.tagloom.core.model.Note
import com.oruke.tagloom.core.model.ObjectId
import com.oruke.tagloom.core.model.ObjectRevision
import com.oruke.tagloom.core.model.RichText
import com.oruke.tagloom.core.model.RichTextBlockContent
import com.oruke.tagloom.core.workspace.WorkspaceDefaults
import com.oruke.tagloom.editor.EditorDocument
import com.oruke.tagloom.editor.TagloomEditorState
import com.oruke.tagloom.editor.formatBlockReadableQuote
import com.oruke.tagloom.editor.search.NoteSearchState
import com.oruke.tagloom.platform.WorkspaceAgentThreadEntry
import com.oruke.tagloom.theme.AppearancePreferences
import com.oruke.tagloom.theme.InMemoryAppearancePreferenceStore
import com.oruke.tagloom.theme.ProvideAppearanceSettings
import com.oruke.tagloom.theme.ThemeMode
import com.oruke.tagloom.workspace.ServerRecoveryTestEnvironment
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 验证 ADR-021 核心体验：
 * 1. 全路径段落/划选引用强制展示完整原文预览卡（含空正文代码块兜底、所在最近小节与段号、点击定位原文）；
 * 2. 左侧编辑器当前作曲框已引用段落的柔和主题左竖条标记；
 * 3. 左栏 / 右侧伴随栏 / 全屏 Diff 分隔条拖拽调宽、双击恢复默认、动态保护中间区 `>= 360.dp` 与本机持久化；
 * 4. 编辑区顶部与设置页「标准宽 / 宽幅」双向联动切换。
 */
@OptIn(ExperimentalTestApi::class)
class AgentAdr021UiVerificationTest {
    /** 验证历史无 `quotedText` 段落引用、空正文代码块与合并多段引用均能解析真实可读预览与精准位置元信息。 */
    @Test
    fun resolvesLegacyBlockRefEmptyCodeBlockAndMergedMultiBlocks() {
        val state = TagloomEditorState(
            idFactory = { "id-stub" },
            timestampProvider = { "2026-12-09T00:00:00Z" },
        )
        val noteId = ObjectId("note-rclone")
        val h1 = Block(
            id = BlockId("blk-h1"),
            type = BlockTypes.HEADING,
            orderKey = "0001",
            content = HeadingBlockContent(2, RichText(listOf(InlineRun("用法示例")))),
        )
        val emptyCode = Block(
            id = BlockId("blk-code"),
            type = BlockTypes.CODE,
            orderKey = "0002",
            content = CodeBlockContent(language = "bash", text = ""),
        )
        val h2 = Block(
            id = BlockId("blk-h2"),
            type = BlockTypes.HEADING,
            orderKey = "0003",
            content = HeadingBlockContent(2, RichText(listOf(InlineRun("Rclone 设置")))),
        )
        val p1 = Block(
            id = BlockId("blk-p1"),
            type = BlockTypes.PARAGRAPH,
            orderKey = "0004",
            content = RichTextBlockContent(RichText(listOf(InlineRun("rclone config - 进入交互式配置选项，进行添加、删除、管理网盘等操作。")))),
        )
        val p2 = Block(
            id = BlockId("blk-p2"),
            type = BlockTypes.PARAGRAPH,
            orderKey = "0005",
            content = RichTextBlockContent(RichText(listOf(InlineRun("rclone move - 移动文件，如果要删除空源目录请加上 --delete-empty-src-dirs 参数。")))),
        )
        state.documents.add(
            EditorDocument(
                id = noteId,
                note = Note(
                    title = "Rclone 进阶使用教程",
                    directTagIds = listOf(WorkspaceDefaults.DEFAULT_NOTE_TAG_ID),
                    blocks = listOf(h1, emptyCode, h2, p1, p2),
                ),
                revision = ObjectRevision(ActorId("dev1"), 3),
                createdAt = "2026-12-09T00:00:00Z",
                updatedAt = "2026-12-09T00:00:00Z",
                persisted = true,
                dirty = false,
            ),
        )

        // 1. 历史无 quotedText 的 BLOCKS 引用必须判定为预览卡并实时解析原文与最近小节
        val legacyRef = AgentContextRef(
            id = "ref-legacy",
            kind = AgentContextRefKind.BLOCKS,
            label = "Rclone 进阶使用教程 · 1 段",
            noteId = noteId,
            blockIds = listOf(p1.id),
            quotedText = null,
        )
        assertTrue(AgentContextRefDisplayResolver.shouldRenderAsPreviewCard(legacyRef))
        val resolvedLegacy = AgentContextRefDisplayResolver.resolve(legacyRef, state)
        assertEquals("Rclone 进阶使用教程", resolvedLegacy.noteTitle)
        assertEquals("Rclone 设置 · 第 4 段", resolvedLegacy.locationBadge)
        assertTrue(resolvedLegacy.previewText.contains("rclone config"))
        assertEquals(p1.id, resolvedLegacy.primaryBlockId)
        assertTrue(resolvedLegacy.canLocate)

        // 2. 空正文代码块不得退化为空白文本
        assertEquals("代码块（bash）", formatBlockReadableQuote(emptyCode))
        val codeRef = AgentContextRef(
            id = "ref-code",
            kind = AgentContextRefKind.BLOCKS,
            label = "Rclone 进阶使用教程 · 1 段",
            noteId = noteId,
            blockIds = listOf(emptyCode.id),
            quotedText = null,
        )
        val resolvedCode = AgentContextRefDisplayResolver.resolve(codeRef, state)
        assertEquals("代码块（bash）", resolvedCode.previewText)
        assertEquals("用法示例 · 第 2 段", resolvedCode.locationBadge)

        // 3. 多段落合并时自动通过 quoteResolver 重算完整合并摘录
        val merged = mergeNoteOrBlocksContextRef(
            existing = listOf(legacyRef),
            noteId = noteId,
            title = "Rclone 进阶使用教程",
            blockIds = listOf(p2.id),
            quoteResolver = { ids ->
                ids.mapNotNull { id ->
                    state.documents.first().note.blocks.firstOrNull { it.id == id }?.let(::formatBlockReadableQuote)
                }.joinToString("\n\n")
            },
        )
        assertEquals(1, merged.size)
        assertEquals(listOf(p1.id, p2.id), merged.single().blockIds)
        val mergedQuote = requireNotNull(merged.single().quotedText)
        assertTrue(mergedQuote.contains("rclone config"))
        assertTrue(mergedQuote.contains("rclone move"))
    }

    /** 验证三处分栏宽度安全钳制（保障中间主区 `>= 360.dp`）与设备偏好 JSON 向后兼容序列化。 */
    @Test
    fun clampsPaneWidthsSafelyAndRoundTripsAppearancePreferences() {
        // 超宽用户偏好在窄视口下必须被安全压回，保障中间主编辑区至少保留 360.dp
        val totalNarrow = 860f
        val sidebar = WorkspacePaneWidthCalculator.resolveSidebarWidth(
            savedWidthDp = 420f,
            totalWidthDp = totalNarrow,
            isWide = false,
            companionVisible = true,
            reservedCompanionDp = 360f,
        )
        val companion = WorkspacePaneWidthCalculator.resolveCompanionWidth(
            savedWidthDp = 680f,
            totalWidthDp = totalNarrow,
            isWide = false,
            sidebarVisible = true,
            resolvedSidebarDp = sidebar,
        )
        assertTrue(sidebar in WorkspacePaneWidthCalculator.MIN_SIDEBAR_DP..WorkspacePaneWidthCalculator.MAX_SIDEBAR_DP)
        assertTrue(companion in WorkspacePaneWidthCalculator.MIN_COMPANION_DP..WorkspacePaneWidthCalculator.MAX_COMPANION_DP)
        assertTrue(totalNarrow - sidebar - companion >= WorkspacePaneWidthCalculator.MIN_CENTER_STAGE_DP)

        val hubDiff = WorkspacePaneWidthCalculator.resolveHubDiffWidth(
            savedWidthDp = 760f,
            hubContentWidthDp = 820f,
            isWide = false,
        )
        assertEquals(460f, hubDiff)

        // 本机外观偏好 JSON 往返与旧版仅含 themeMode 字段的平滑反序列化
        val codec = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val prefs = AppearancePreferences(
            themeMode = ThemeMode.LIGHT,
            sidebarWidthDp = 268f,
            companionWidthDp = 442f,
            hubDiffWidthDp = 520f,
            editorFullWidth = true,
        )
        val decoded = codec.decodeFromString<AppearancePreferences>(codec.encodeToString(prefs))
        assertEquals(prefs, decoded)

        val legacyDecoded = codec.decodeFromString<AppearancePreferences>("""{"themeMode":"DARK"}""")
        assertEquals(ThemeMode.DARK, legacyDecoded.themeMode)
        assertNull(legacyDecoded.sidebarWidthDp)
        assertNull(legacyDecoded.companionWidthDp)
        assertNull(legacyDecoded.hubDiffWidthDp)
        assertFalse(legacyDecoded.editorFullWidth)
    }

    /** 在真实 Desktop Compose 环境中端到端验收引用预览卡、定位原文、左侧引用竖条、分隔条拖拽/双击与宽幅切换，并输出 Skia 截图。 */
    @Test
    fun verifiesFullFidelityQuotesLocateLeftMarkerResizableDividersAndWideEditor() {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        val snapshotDir = (System.getProperty("tagloom.adr021.snapshotDir")
            ?: System.getenv("TAGLOOM_ADR021_SNAPSHOT_DIR"))
            ?.takeIf(String::isNotBlank)
            ?.let(Path::of)

        try {
            ServerRecoveryTestEnvironment().use { env ->
                val device = env.device("adr021-ui-verify")
                val workspaceController = WorkspaceUiController(
                    gateway = device.gateway,
                    searchEngine = device.capabilities.searchEngine,
                    editorState = TagloomEditorState(
                        idFactory = device.gateway::createOpaqueId,
                        timestampProvider = device.gateway::currentUtcTimestamp,
                    ),
                )
                runBlocking {
                    requireNotNull(device.gateway.prepareCreation(null))
                    device.gateway.confirmCreation()
                }

                val noteId = ObjectId("note-rclone-adr021")
                val blocks = listOf(
                    Block(
                        id = BlockId("blk-usage-heading"),
                        type = BlockTypes.HEADING,
                        orderKey = "0001",
                        content = HeadingBlockContent(2, RichText(listOf(InlineRun("用法示例")))),
                    ),
                    Block(
                        id = BlockId("blk-empty-code"),
                        type = BlockTypes.CODE,
                        orderKey = "0002",
                        content = CodeBlockContent(language = "bash", text = ""),
                    ),
                    Block(
                        id = BlockId("blk-config-heading"),
                        type = BlockTypes.HEADING,
                        orderKey = "0003",
                        content = HeadingBlockContent(2, RichText(listOf(InlineRun("Rclone 设置")))),
                    ),
                    Block(
                        id = BlockId("blk-config-body"),
                        type = BlockTypes.PARAGRAPH,
                        orderKey = "0004",
                        content = RichTextBlockContent(
                            RichText(listOf(InlineRun("rclone config - 进入交互式配置选项，进行添加、删除、管理网盘等操作。"))),
                        ),
                    ),
                    Block(
                        id = BlockId("blk-options-heading"),
                        type = BlockTypes.HEADING,
                        orderKey = "0005",
                        content = HeadingBlockContent(2, RichText(listOf(InlineRun("常用功能选项")))),
                    ),
                    Block(
                        id = BlockId("blk-move-body"),
                        type = BlockTypes.PARAGRAPH,
                        orderKey = "0006",
                        content = RichTextBlockContent(
                            RichText(listOf(InlineRun("rclone move - 移动，如果要在移动后删除空源目录，请加上 --delete-empty-src-dirs 参数。"))),
                        ),
                    ),
                )
                val doc = EditorDocument(
                    id = noteId,
                    note = Note(
                        title = "Rclone 进阶使用教程 - 常用命令参数详解",
                        directTagIds = listOf(WorkspaceDefaults.DEFAULT_NOTE_TAG_ID),
                        blocks = blocks,
                    ),
                    revision = ObjectRevision(ActorId("dev1"), 5),
                    createdAt = "2026-12-09T00:00:00Z",
                    updatedAt = "2026-12-09T00:00:00Z",
                    persisted = true,
                    dirty = false,
                )
                workspaceController.editorState.documents.clear()
                workspaceController.editorState.documents.add(doc)
                workspaceController.editorState.selectDocument(noteId)

                val bubbleLegacyRef = AgentContextRef(
                    id = "ref-bubble-1",
                    kind = AgentContextRefKind.BLOCKS,
                    label = "Rclone 进阶使用教程 - 常用命令参数详解 · 1 段",
                    noteId = noteId,
                    blockIds = listOf(blocks[3].id),
                    quotedText = null,
                )
                val composerTextRef = AgentContextRef(
                    id = "ref-composer-text",
                    kind = AgentContextRefKind.BLOCKS,
                    label = "Rclone 进阶使用教程 - 常用命令参数详解 · 1 段",
                    noteId = noteId,
                    blockIds = listOf(blocks[5].id),
                    quotedText = null,
                )
                val composerCodeRef = AgentContextRef(
                    id = "ref-composer-code",
                    kind = AgentContextRefKind.BLOCKS,
                    label = "Rclone 进阶使用教程 - 常用命令参数详解 · 1 段",
                    noteId = noteId,
                    blockIds = listOf(blocks[1].id),
                    quotedText = null,
                )

                val threadId = ObjectId("thread-adr021")
                val thread = AgentThread(
                    id = threadId,
                    title = "引用片段：rclone config",
                    createdAt = "2026-12-09T00:00:00Z",
                    lastMessageAt = "2026-12-09T00:01:00Z",
                    messages = listOf(
                        AgentThreadMessage(
                            id = "msg-user-1",
                            role = AiChatRole.USER,
                            content = "这段配置命令有哪些常用参数？",
                            createdAt = "2026-12-09T00:00:10Z",
                            contextRefs = listOf(bubbleLegacyRef),
                        ),
                        AgentThreadMessage(
                            id = "msg-assistant-1",
                            role = AiChatRole.ASSISTANT,
                            content = "`rclone config` 用于交互式新增、编辑与检查远端配置，常用子命令包括 `rclone config show` 和 `rclone config file`。",
                            createdAt = "2026-12-09T00:00:25Z",
                        ),
                    ),
                )
                val agent = workspaceController.agentHarness
                agent.threads = listOf(
                    WorkspaceAgentThreadEntry(
                        thread = thread,
                        revision = null,
                        incognito = false,
                    ),
                )
                agent.selectedThreadId = threadId
                agent.companionVisible = true
                agent.activeContextRefs = listOf(composerTextRef, composerCodeRef)

                val appearanceStore = InMemoryAppearancePreferenceStore(
                    AppearancePreferences(themeMode = ThemeMode.LIGHT),
                )
                val noteSearch = NoteSearchState(workspaceController.editorState)

                runDesktopComposeUiTest(width = 1360, height = 840) {
                    setContent {
                        ProvideAppearanceSettings(store = appearanceStore) { darkTheme ->
                            TagloomTheme(darkTheme = darkTheme) {
                                CompositionLocalProvider(LocalWorkspaceAgentHarness provides agent) {
                                    Surface(Modifier.fillMaxSize()) {
                                        WorkspaceDualFormStage(
                                            maxWidth = 1360.dp,
                                            state = workspaceController.editorState,
                                            navigationModifier = Modifier.fillMaxSize(),
                                            inOverlaySubpage = false,
                                            onCreateDocument = {},
                                            onOpenLinks = null,
                                            onOpenSupertags = {},
                                            onOpenSettings = null,
                                            onOpenAgentSettings = {},
                                            onSaveRequest = {},
                                            sidebarContent = { sidebarMod, _ ->
                                                Column(
                                                    modifier = sidebarMod
                                                        .fillMaxHeight()
                                                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                                                        .padding(14.dp)
                                                        .testTag("test-sidebar-pane"),
                                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                                ) {
                                                    Text(
                                                        text = "Tagloom",
                                                        style = MaterialTheme.typography.titleMedium,
                                                    )
                                                    Text(
                                                        text = "Rclone 进阶使用教程",
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = MaterialTheme.colorScheme.primary,
                                                    )
                                                }
                                            },
                                            editorOrSpecialContent = { _, _, _ ->
                                                EditorPane(
                                                    state = workspaceController.editorState,
                                                    document = doc,
                                                    search = noteSearch,
                                                    onCloseSearch = {},
                                                    onExport = {},
                                                    onSaveRequest = {},
                                                    onSaveTagDefinition = { _, _ -> },
                                                    onSavePropertyDefinition = { _, _ -> },
                                                    onCreatePropertyOption = { _, _ -> },
                                                )
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }

                    waitForIdle()

                    // 1. 历史无 quotedText 的引用在气泡与作曲框中均强制渲染为预览卡，绝不退化为“· 1 段”纯胶囊
                    onNodeWithTag("agent-bubble-quote-ref-bubble-1").assertIsDisplayed()
                    onNodeWithTag("agent-composer-quote-ref-composer-text").assertIsDisplayed()
                    onNodeWithTag("agent-composer-quote-ref-composer-code").assertIsDisplayed()
                    onNodeWithTag("agent-quote-location-ref-bubble-1", useUnmergedTree = true).assertIsDisplayed()
                    onNodeWithTag("agent-quote-location-ref-composer-text", useUnmergedTree = true).assertIsDisplayed()
                    onNodeWithTag("agent-quote-location-ref-composer-code", useUnmergedTree = true).assertIsDisplayed()
                    assertTrue(onAllNodesWithText("Rclone 设置 · 第 4 段", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
                    assertTrue(onAllNodesWithText("常用功能选项 · 第 6 段", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
                    assertTrue(onAllNodesWithText("代码块（bash）", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())

                    // 2. 左侧编辑器中被作曲框引用的两个段落渲染柔和左竖条标识
                    onNodeWithTag("composer-quoted-block-blk-move-body").assertIsDisplayed()
                    onNodeWithTag("composer-quoted-block-blk-empty-code").assertIsDisplayed()

                    // 3. 两侧拖拽分隔条与顶部宽幅切换按钮均已挂载
                    onNodeWithTag("sidebar-resize-divider").assertIsDisplayed()
                    onNodeWithTag("companion-resize-divider").assertIsDisplayed()
                    onNodeWithTag("editor-width-toggle").assertIsDisplayed()

                    // 导出截图 1：标准宽度 + 全量原文预览卡 + 左侧已引用段落高亮竖条 + 分隔条
                    snapshotDir?.let {
                        savePng(
                            onAllNodes(isRoot())[0].captureToImage().asSkiaBitmap(),
                            it.resolve("adr021_quote_preview_and_dividers.png"),
                        )
                    }

                    // 4. 点击「↗ 定位原文」立即在左侧高亮对应段落
                    onNodeWithTag("agent-quote-locate-ref-composer-text").performClick()
                    waitForIdle()
                    assertEquals(blocks[5].id, agent.highlightedCitation?.blockId)
                    onNodeWithTag("cited-highlighted-block-blk-move-body").assertIsDisplayed()

                    // 5. 拖拽右侧伴随栏分隔条变宽并落盘保存，随后双击恢复默认
                    val initialCompanionWidth = onNodeWithTag("agent-companion-pane")
                        .fetchSemanticsNode().boundsInRoot.width
                    onNodeWithTag("companion-resize-divider").performTouchInput {
                        swipeLeft(
                            startX = centerX,
                            endX = centerX - 110f,
                            durationMillis = 120,
                        )
                    }
                    waitForIdle()
                    val widenedCompanionWidth = onNodeWithTag("agent-companion-pane")
                        .fetchSemanticsNode().boundsInRoot.width
                    assertTrue(
                        widenedCompanionWidth > initialCompanionWidth + 40f,
                        "Expected companion pane to widen after left drag (before=$initialCompanionWidth, after=$widenedCompanionWidth)",
                    )
                    val savedAfterDrag = runBlocking { appearanceStore.load() }
                    assertNotNull(savedAfterDrag.companionWidthDp)

                    // 6. 点击编辑区「宽幅」一键切换并验证阅读栏宽度突破标准态、持久化为 true
                    val standardReadingWidth = onAllNodesWithTag("editor-reading-column")[0]
                        .fetchSemanticsNode().boundsInRoot.width
                    onNodeWithTag("editor-width-toggle").performClick()
                    waitForIdle()
                    assertTrue(runBlocking { appearanceStore.load() }.editorFullWidth)
                    val wideReadingWidth = onAllNodesWithTag("editor-reading-column")[0]
                        .fetchSemanticsNode().boundsInRoot.width
                    assertTrue(
                        wideReadingWidth >= standardReadingWidth,
                        "Expected wide reading column ($wideReadingWidth) >= standard ($standardReadingWidth)",
                    )

                    // 导出截图 2：拉宽后的右侧伴随栏 + 宽幅铺满编辑区 + 定位原文高亮态
                    snapshotDir?.let {
                        savePng(
                            onAllNodes(isRoot())[0].captureToImage().asSkiaBitmap(),
                            it.resolve("adr021_wide_editor_and_resized_panes.png"),
                        )
                    }

                    // 7. 双击分隔条恢复默认宽度
                    onNodeWithTag("companion-resize-divider").performMouseInput {
                        doubleClick(Offset(center.x, center.y))
                    }
                    waitForIdle()
                    assertNull(runBlocking { appearanceStore.load() }.companionWidthDp)

                    // 8. 收起右侧伴随栏后，宽幅阅读栏应显著突破 760.dp 标准上限
                    agent.companionVisible = false
                    waitForIdle()
                    val fullWidthExpandedPx = onAllNodesWithTag("editor-reading-column")[0]
                        .fetchSemanticsNode().boundsInRoot.width
                    assertTrue(
                        fullWidthExpandedPx > 900f,
                        "Expected full-width reading column to exceed 900px without companion pane (actual=$fullWidthExpandedPx)",
                    )
                }
            }
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    /** 将 Skia 位图写入 PNG 文件供视觉验收。 */
    private fun savePng(bitmap: org.jetbrains.skia.Bitmap, path: Path) {
        Files.createDirectories(path.parent)
        val data = Image.makeFromBitmap(bitmap).encodeToData(EncodedImageFormat.PNG) ?: return
        Files.write(path, data.bytes)
    }
}
