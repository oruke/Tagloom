package com.oruke.tagloom.ui

import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.oruke.tagloom.core.model.AiAccessPolicy
import com.oruke.tagloom.core.model.Block
import com.oruke.tagloom.core.model.BlockId
import com.oruke.tagloom.core.model.BlockTypes
import com.oruke.tagloom.core.model.HeadingBlockContent
import com.oruke.tagloom.core.model.InlineRun
import com.oruke.tagloom.core.model.Note
import com.oruke.tagloom.core.model.ObjectId
import com.oruke.tagloom.core.model.RichText
import com.oruke.tagloom.core.model.RichTextBlockContent
import com.oruke.tagloom.core.workspace.WorkspaceDefaults
import com.oruke.tagloom.editor.EditorDocument
import com.oruke.tagloom.editor.TagloomEditorState
import com.oruke.tagloom.editor.resolveNoteAiAccessPolicy
import com.oruke.tagloom.editor.search.NoteSearchState
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 端到端验证笔记置顶通栏、图标+提示统一操作栏、滚过标题自动切换回顶标题以及双模式大纲与行内章节折叠交互。
 */
@OptIn(ExperimentalTestApi::class)
class EditorStickyHeaderAndOutlineUiTest {

    /**
     * 验证长笔记滚动时置顶顶栏保持固定，左栏从「笔记 / 已保存」切换为可点击回顶的标题，
     * 并覆盖右侧全图标栏（大纲、宽幅、AI 权限三态、查找、导出、更多）与通高停靠大纲的行内折叠。
     */
    @Test
    fun stickyTopBarScrollBehaviorIconsAndDockedOutlineInlineFold() {
        val snapshotDir = snapshotOutputDir()
        withChineseLocale {
            val h1Id = BlockId("blk-sec-1")
            val h1BodyId = BlockId("blk-sec-1-body")
            val h2Id = BlockId("blk-sec-1-1")
            val h2BodyId = BlockId("blk-sec-1-1-body")
            val h3Id = BlockId("blk-sec-1-1-1")
            val leafHeadingId = BlockId("blk-sec-leaf")
            val blocks = buildList {
                add(headingBlock(h1Id, "0000000001", 1, "第一章：架构基线与置顶顶栏"))
                add(textBlock(h1BodyId, "0000000002", "第一章导语内容，用于验证行内大纲折叠与自动展开恢复。"))
                add(headingBlock(h2Id, "0000000003", 2, "1.1 置顶头部交互规范"))
                add(textBlock(h2BodyId, "0000000004", "滚动正文越过笔记标题后，顶部左侧应切换为笔记标题并支持一键回到顶部。"))
                add(headingBlock(h3Id, "0000000005", 3, "1.1.1 图标与提示规范"))
                repeat(18) { index ->
                    val order = (6 + index).toString().padStart(10, '0')
                    add(
                        textBlock(
                            id = BlockId("blk-filler-$index"),
                            orderKey = order,
                            text = "长文填充段落 #$index：用于确保正文高度显著超出视口，从而真实测试置顶顶栏吸顶与滚过标题切换行为。",
                        ),
                    )
                }
                add(headingBlock(BlockId("blk-sec-2"), "0000000030", 1, "第二章：大纲双模式与避让"))
                repeat(12) { index ->
                    val order = (31 + index).toString().padStart(10, '0')
                    add(
                        textBlock(
                            id = BlockId("blk-sec2-filler-$index"),
                            orderKey = order,
                            text = "第二章长文段落 #$index：测试停靠大纲随正文滚动切换活跃项并自动滚动定位。",
                        ),
                    )
                }
                add(headingBlock(leafHeadingId, "0000000050", 2, "2.1 末尾无子块小节"))
            }
            val note = Note(
                title = "置顶顶栏与大纲验收长文档",
                directTagIds = listOf(WorkspaceDefaults.DEFAULT_NOTE_TAG_ID),
                blocks = blocks,
            )
            val docId = ObjectId("note-sticky-header-test")
            val state = TagloomEditorState.demo().apply {
                documents.clear()
                documents.add(EditorDocument(id = docId, note = note, persisted = true))
                selectDocument(docId)
            }
            val search = NoteSearchState(state)
            var exportTriggeredCount = 0
            var moreMenuTriggeredCount = 0

            runDesktopComposeUiTest(width = 1280, height = 780) {
                setContent {
                    TagloomTheme {
                        EditorPane(
                            state = state,
                            document = state.selectedDocument!!,
                            search = search,
                            onCloseSearch = {},
                            onExport = { exportTriggeredCount += 1 },
                            onSaveRequest = {},
                            onWorkspaceMenuRequest = { moreMenuTriggeredCount += 1 },
                            onSaveTagDefinition = { _, _ -> },
                            onSavePropertyDefinition = { _, _ -> },
                            onCreatePropertyOption = { _, _ -> },
                        )
                    }
                }
                waitForIdle()

                // 1. 初始位于顶部：置顶栏展示「笔记 / 已保存」，尚未切换到滚动标题态，所有右侧纯图标按钮均已就绪。
                val topBarInitialBounds = onNodeWithTag("editor-top-bar").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
                assertTrue(abs(topBarInitialBounds.top) <= 1f, "置顶顶栏应紧贴编辑区顶部")
                onNodeWithText("笔记").assertIsDisplayed()
                onNodeWithText("已保存").assertIsDisplayed()
                assertEquals(0, onAllNodesWithTag("editor-top-bar-title").fetchSemanticsNodes().size)
                onNodeWithTag("editor-outline-toggle").assertIsDisplayed()
                onNodeWithTag("editor-width-toggle").assertIsDisplayed()
                onNodeWithTag("note-ai-policy-button").assertIsDisplayed()
                onNodeWithTag("note-search-entry").assertIsDisplayed()
                onNodeWithTag("editor-export-button").assertIsDisplayed()
                onNodeWithTag("editor-more-button").assertIsDisplayed()
                onNodeWithTag("editor-outline-ticks").assertIsDisplayed()

                // 验证纯图标导出按钮与更多操作按钮真实触发。
                onNodeWithTag("editor-export-button").performClick()
                waitForIdle()
                onNodeWithText("Markdown").assertIsDisplayed().performClick()
                waitForIdle()
                assertEquals(1, exportTriggeredCount)

                onNodeWithTag("editor-more-button").performClick()
                waitForIdle()
                assertEquals(1, moreMenuTriggeredCount)

                // 验证 AI 权限纯图标三态切换菜单（ALLOW -> REFERENCE_ONLY -> LOCKED -> ALLOW）。
                onNodeWithTag("note-ai-policy-button").performClick()
                waitForIdle()
                onNodeWithTag("note-ai-policy-ref-only").performClick()
                waitForIdle()
                assertEquals(
                    AiAccessPolicy.REFERENCE_ONLY,
                    state.resolveNoteAiAccessPolicy(state.selectedDocument!!.note).effectivePolicy,
                )
                onNodeWithTag("note-ai-policy-button").performClick()
                waitForIdle()
                onNodeWithTag("note-ai-policy-locked").performClick()
                waitForIdle()
                assertEquals(
                    AiAccessPolicy.LOCKED,
                    state.resolveNoteAiAccessPolicy(state.selectedDocument!!.note).effectivePolicy,
                )
                onNodeWithTag("note-ai-policy-button").performClick()
                waitForIdle()
                onNodeWithTag("note-ai-policy-allow").performClick()
                waitForIdle()
                assertEquals(
                    AiAccessPolicy.ALLOW,
                    state.resolveNoteAiAccessPolicy(state.selectedDocument!!.note).effectivePolicy,
                )

                saveSnapshotIfRequested(snapshotDir, "sticky_header_top_floating_ticks.png")

                // 2. 点击顶栏「大纲」图标展开通高停靠右侧大纲面板，并与置顶顶栏底边无缝贴合。
                onNodeWithTag("editor-outline-toggle").performClick()
                waitForIdle()
                val outlinePanelBounds = onNodeWithTag("editor-outline-panel").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
                assertTrue(
                    abs(outlinePanelBounds.top - topBarInitialBounds.bottom) <= 2f,
                    "通高停靠大纲应紧贴置顶顶栏下方",
                )
                assertEquals(0, onAllNodesWithTag("editor-outline-ticks").fetchSemanticsNodes().size)
                // 含子块的标题展示行内折叠按钮，末尾无子块小节不展示折叠按钮。
                onNodeWithTag("outline-item-fold-${h1Id.value}").assertIsDisplayed()
                assertEquals(0, onAllNodesWithTag("outline-item-fold-${leafHeadingId.value}").fetchSemanticsNodes().size)

                // 3. 在大纲行内点击第一章折叠箭头，直接折叠第一章及其子节；点击大纲 1.1 标题自动展开并平滑滚动至 1.1 正文。
                onNodeWithTag("outline-item-fold-${h1Id.value}").performClick()
                waitForIdle()
                assertEquals(0, onAllNodesWithText("第一章导语内容", substring = true).fetchSemanticsNodes().size)
                assertEquals(0, onAllNodesWithText("滚动正文越过笔记标题后", substring = true).fetchSemanticsNodes().size)
                onNodeWithTag("outline-item-${h2Id.value}").performClick()
                waitForIdle()
                onNodeWithText("滚动正文越过笔记标题后", substring = true).assertIsDisplayed()

                // 4. 向下滚动正文越过笔记标题：置顶栏保持原位，左栏切换为笔记标题，截图采证。
                onNodeWithTag("editor-block-list").performScrollToIndex(18)
                waitForIdle()
                val topBarScrolledBounds = onNodeWithTag("editor-top-bar").fetchSemanticsNode().boundsInRoot
                assertEquals(topBarInitialBounds.top, topBarScrolledBounds.top, 1f)
                onNodeWithTag("editor-top-bar-title").assertIsDisplayed()
                // 悬停在大纲按钮上验证提示渲染不报错。
                onNodeWithTag("editor-outline-toggle").performMouseInput { moveTo(center) }
                waitForIdle()
                saveSnapshotIfRequested(snapshotDir, "sticky_header_scrolled_docked_outline.png")

                // 5. 点击置顶栏中的笔记标题，平滑回到顶部并恢复「笔记 / 已保存」面包屑。
                onNodeWithTag("editor-top-bar-title").performClick()
                waitUntil(timeoutMillis = 5_000) {
                    onAllNodesWithTag("editor-top-bar-title").fetchSemanticsNodes().isEmpty()
                }
                onNodeWithText("笔记").assertIsDisplayed()

                // 6. 大纲顶栏「全部折叠」与「全部展开」纯图标按钮可用，再次点击顶栏大纲按钮可收起侧栏。
                onNodeWithTag("outline-collapse-all").performClick()
                waitForIdle()
                assertEquals(0, onAllNodesWithText("第一章导语内容", substring = true).fetchSemanticsNodes().size)
                onNodeWithTag("outline-expand-all").performClick()
                waitForIdle()
                onNodeWithText("第一章导语内容", substring = true).assertIsDisplayed()

                onNodeWithTag("editor-outline-toggle").performClick()
                waitForIdle()
                assertEquals(0, onAllNodesWithTag("editor-outline-panel").fetchSemanticsNodes().size)
                onNodeWithTag("editor-outline-ticks").assertIsDisplayed()
            }
        }
    }

    /**
     * 验证窄屏（`420.dp`）下置顶顶栏保持单行整洁不溢出，大纲纯图标以下拉浮层形式工作，且无宽屏悬浮刻度条遮挡。
     */
    @Test
    fun narrowViewportShowsDropdownOutlineAndKeepsTopBarCompact() {
        val snapshotDir = snapshotOutputDir()
        withChineseLocale {
            val h1Id = BlockId("blk-narrow-h1")
            val h2Id = BlockId("blk-narrow-h2")
            val note = Note(
                title = "窄屏大纲与顶栏验收",
                directTagIds = listOf(WorkspaceDefaults.DEFAULT_NOTE_TAG_ID),
                blocks = listOf(
                    headingBlock(h1Id, "0000000001", 1, "窄屏第一章"),
                    textBlock(BlockId("blk-narrow-body"), "0000000002", "窄屏正文段落"),
                    headingBlock(h2Id, "0000000003", 2, "窄屏子章节"),
                ),
            )
            val docId = ObjectId("note-sticky-header-test")
            val state = TagloomEditorState.demo().apply {
                documents.clear()
                documents.add(EditorDocument(id = docId, note = note, persisted = true))
                selectDocument(docId)
            }
            val search = NoteSearchState(state)

            runDesktopComposeUiTest(width = 420, height = 740) {
                setContent {
                    TagloomTheme {
                        EditorPane(
                            state = state,
                            document = state.selectedDocument!!,
                            search = search,
                            onCloseSearch = {},
                            onExport = {},
                            onSaveRequest = {},
                            onWorkspaceMenuRequest = {},
                            onSaveTagDefinition = { _, _ -> },
                            onSavePropertyDefinition = { _, _ -> },
                            onCreatePropertyOption = { _, _ -> },
                        )
                    }
                }
                waitForIdle()

                onNodeWithTag("editor-top-bar").assertIsDisplayed()
                assertEquals(0, onAllNodesWithTag("editor-width-toggle").fetchSemanticsNodes().size)
                assertEquals(0, onAllNodesWithTag("editor-outline-ticks").fetchSemanticsNodes().size)
                onNodeWithTag("editor-outline-toggle").assertIsDisplayed().performClick()
                waitForIdle()
                onNodeWithTag("outline-item-${h1Id.value}").assertIsDisplayed()
                onNodeWithTag("outline-item-${h2Id.value}").assertIsDisplayed()
                saveSnapshotIfRequested(snapshotDir, "sticky_header_narrow_outline_menu.png")
            }
        }
    }

    /**
     * 构造测试用标题 Block。
     *
     * @param id 块稳定标识。
     * @param orderKey 块排序键。
     * @param level 标题级别（1 到 6）。
     * @param title 标题文本。
     * @return 构建完成的标题块对象。
     */
    private fun headingBlock(id: BlockId, orderKey: String, level: Int, title: String): Block = Block(
        id = id,
        type = BlockTypes.HEADING,
        orderKey = orderKey,
        content = HeadingBlockContent(level = level, richText = RichText(listOf(InlineRun(title)))),
    )

    /**
     * 构造测试用正文段落 Block。
     *
     * @param id 块稳定标识。
     * @param orderKey 块排序键。
     * @param text 正文内容。
     * @return 构建完成的正文块对象。
     */
    private fun textBlock(id: BlockId, orderKey: String, text: String): Block = Block(
        id = id,
        type = BlockTypes.PARAGRAPH,
        orderKey = orderKey,
        content = RichTextBlockContent(richText = RichText(listOf(InlineRun(text)))),
    )

    /** 在简体中文区域下执行测试并在结束后还原宿主 Locale。 */
    private fun withChineseLocale(block: () -> Unit) {
        val original = Locale.getDefault()
        try {
            Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
            block()
        } finally {
            Locale.setDefault(original)
        }
    }

    /** 解析可选视觉验收截图输出目录。 */
    private fun snapshotOutputDir(): Path? {
        val raw = System.getProperty("tagloom.stickyHeaderSnapshotDir")
            ?: System.getenv("TAGLOOM_STICKY_HEADER_SNAPSHOT_DIR")
            ?: return null
        return Path.of(raw).also { Files.createDirectories(it) }
    }

    /** 将当前桌面 Compose 画面输出为 PNG 供人工与视觉审查核验。 */
    private fun ComposeUiTest.saveSnapshotIfRequested(dir: Path?, filename: String) {
        val targetDir = dir ?: return
        val skiaBitmap = onNodeWithTag("editor-pane").captureToImage().asSkiaBitmap()
        val encoded = Image.makeFromBitmap(skiaBitmap).encodeToData(EncodedImageFormat.PNG)?.bytes ?: return
        Files.write(targetDir.resolve(filename), encoded)
    }
}
