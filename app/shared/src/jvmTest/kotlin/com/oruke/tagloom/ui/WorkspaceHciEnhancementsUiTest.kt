package com.oruke.tagloom.ui

import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.oruke.tagloom.App
import com.oruke.tagloom.core.model.*
import com.oruke.tagloom.core.workspace.WorkspaceDefaultSchemas
import com.oruke.tagloom.core.workspace.WorkspaceDefaults
import com.oruke.tagloom.theme.AppearancePreferenceStore
import com.oruke.tagloom.theme.AppearancePreferences
import com.oruke.tagloom.theme.ThemeMode
import com.oruke.tagloom.time.DateTimeEnvironment
import com.oruke.tagloom.time.DateTimePlatform
import com.oruke.tagloom.time.FileDateTimePreferenceStore
import com.oruke.tagloom.time.JvmDateTimePlatform
import com.oruke.tagloom.time.SystemDateTimeSettings
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 端到端验收人机交互细节增强四大闭环：
 * 编辑级撤销重做、统一全局命令面板（含加密 FTS 正文联动）、多笔记浏览历史穿梭、
 * 侧边栏右键/三点菜单（重命名持久化与可撤销删除保护）、底部统计胶囊与快捷键速查浮层，
 * 并导出浅色与深色双主题 Skia 截图供视觉复核。
 */
@OptIn(ExperimentalTestApi::class)
class WorkspaceHciEnhancementsUiTest {

    /**
     * 在真实加密工作区完整跑通四大 HCI 交互闭环，并在重开工作区后验证持久化一致性与浅/深双主题画面。
     */
    @Test
    fun verifiesUndoCommandPaletteHistoryContextMenuStatsAndDualThemeSnapshots() {
        val previousLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
            WorkspaceSettingsTestEnvironment().use { workspace ->
                val seeded = seedHciWorkspace(workspace)
                val platform = object : DateTimePlatform by JvmDateTimePlatform({ TEST_SYSTEM }) {
                    /** @return 固定测试时钟。 */
                    override fun currentTimestamp(): String = FIXED_NOW
                }
                val dateEnv = DateTimeEnvironment(platform, FileDateTimePreferenceStore(workspace.root.resolve("display.json")))
                val lightStore = InMemoryAppearanceStore(AppearancePreferences(themeMode = ThemeMode.LIGHT))

                runDesktopComposeUiTest(width = 1280, height = 860) {
                    setContent {
                        App(
                            capabilities = workspace.capabilities,
                            dateTimeEnvironment = dateEnv,
                            appearanceStore = lightStore,
                        )
                    }
                    waitUntil(timeoutMillis = 15_000) {
                        onAllNodesWithTag("sidebar-note-${seeded.primaryNoteId.value}").fetchSemanticsNodes().isNotEmpty()
                    }
                    onNodeWithTag("sidebar-note-${seeded.primaryNoteId.value}").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("editor-status-capsule").fetchSemanticsNodes().isNotEmpty()
                    }

                    // 1. 首屏浅色态（展示顶部历史按钮、命令面板触发框、右下角字数+阅读时长+?胶囊）
                    onNodeWithTag("editor-stats-summary", useUnmergedTree = true).assertExists()
                    onNodeWithTag("editor-shortcuts-trigger", useUnmergedTree = true).assertExists()
                    captureSnapshot("01-light-workspace-hci.png")

                    // 2. 编辑级 Undo / Redo：在标题输入框修改标题 -> Ctrl+Z 撤销 -> Ctrl+Y 重做 -> 再 Ctrl+Z 还原
                    onNodeWithTag("note-title-input").performClick()
                    onNodeWithTag("note-title-input").performTextReplacement("临时修改标题验证撤销")
                    waitUntil(timeoutMillis = 5_000) {
                        onAllNodesWithText("临时修改标题验证撤销").fetchSemanticsNodes().isNotEmpty()
                    }
                    onNodeWithTag("note-title-input").performKeyInput {
                        withKeyDown(Key.CtrlLeft) { pressKey(Key.Z) }
                    }
                    waitUntil(timeoutMillis = 5_000) {
                        onAllNodesWithText("交互增强验收主文档").fetchSemanticsNodes().isNotEmpty()
                    }
                    onNodeWithTag("note-title-input").performKeyInput {
                        withKeyDown(Key.CtrlLeft) { pressKey(Key.Y) }
                    }
                    waitUntil(timeoutMillis = 5_000) {
                        onAllNodesWithText("临时修改标题验证撤销").fetchSemanticsNodes().isNotEmpty()
                    }
                    onNodeWithTag("note-title-input").performKeyInput {
                        withKeyDown(Key.CtrlLeft) { pressKey(Key.Z) }
                    }
                    waitUntil(timeoutMillis = 5_000) {
                        onAllNodesWithText("交互增强验收主文档").fetchSemanticsNodes().isNotEmpty()
                    }

                    // 3. 统一全局命令面板（点击侧栏搜索按钮呼出 -> 截图 -> 搜笔记并跳转至笔记 B）
                    onNodeWithTag("sidebar-command-palette-trigger").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("command-palette-dialog").fetchSemanticsNodes().isNotEmpty()
                    }
                    captureSnapshot("02-light-command-palette.png")

                    onNodeWithTag("command-palette-input").performTextInput("架构决策")
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("palette-note-${seeded.secondaryNoteId.value}").fetchSemanticsNodes().isNotEmpty()
                    }
                    onNodeWithTag("palette-note-${seeded.secondaryNoteId.value}").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("command-palette-dialog").fetchSemanticsNodes().isEmpty() &&
                            onAllNodesWithText("架构决策记录与快捷键").fetchSemanticsNodes().isNotEmpty()
                    }

                    // 4. 多笔记浏览历史后退与前进（顶栏 ← / → 按钮）
                    onNodeWithTag("editor-nav-back").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithText("交互增强验收主文档").fetchSemanticsNodes().isNotEmpty()
                    }
                    onNodeWithTag("editor-nav-forward").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithText("架构决策记录与快捷键").fetchSemanticsNodes().isNotEmpty()
                    }

                    // 5. 命令面板输入 > 仅筛命令 + 验证 FTS 正文检索命中主文档
                    onNodeWithTag("sidebar-command-palette-trigger").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("command-palette-input").fetchSemanticsNodes().isNotEmpty()
                    }
                    onNodeWithTag("command-palette-input").performTextInput("量子同步引擎")
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("palette-note-${seeded.primaryNoteId.value}").fetchSemanticsNodes().isNotEmpty()
                    }
                    onNodeWithTag("command-palette-input").performTextReplacement("> 快捷键")
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("palette-cmd-open-shortcuts").fetchSemanticsNodes().isNotEmpty() &&
                            onAllNodesWithTag("palette-note-${seeded.primaryNoteId.value}").fetchSemanticsNodes().isEmpty()
                    }
                    onNodeWithTag("palette-cmd-open-shortcuts").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("shortcut-cheatsheet-dialog").fetchSemanticsNodes().isNotEmpty()
                    }
                    captureSnapshot("03-light-shortcuts-dialog.png")
                    onNodeWithTag("shortcut-cheatsheet-close").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("shortcut-cheatsheet-dialog").fetchSemanticsNodes().isEmpty()
                    }

                    // 6. 侧边栏笔记快捷菜单：展开菜单截图 -> 原位重命名笔记 B 并加密落盘
                    onNodeWithTag("sidebar-doc-more-${seeded.secondaryNoteId.value}").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("sidebar-doc-menu-${seeded.secondaryNoteId.value}").fetchSemanticsNodes().isNotEmpty()
                    }
                    captureSnapshot("04-light-sidebar-context-menu.png")
                    onNodeWithTag("sidebar-note-action-rename").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("sidebar-note-rename-input").fetchSemanticsNodes().isNotEmpty()
                    }
                    onNodeWithTag("sidebar-note-rename-input").performTextReplacement("架构决策记录（已重命名）")
                    onNodeWithTag("sidebar-note-rename-confirm").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("sidebar-note-rename-dialog").fetchSemanticsNodes().isEmpty() &&
                            onAllNodesWithText("架构决策记录（已重命名）").fetchSemanticsNodes().isNotEmpty()
                    }

                    // 7. 延迟可撤销删除保护：选中草稿笔记 C -> 右键/三点删除 -> 验证从侧栏隐藏且弹出「撤销」轻提示 -> 点击撤销无损恢复
                    onNodeWithTag("sidebar-note-${seeded.disposableNoteId.value}").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("sidebar-doc-more-${seeded.disposableNoteId.value}").fetchSemanticsNodes().isNotEmpty()
                    }
                    onNodeWithTag("sidebar-doc-more-${seeded.disposableNoteId.value}").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("sidebar-note-action-delete").fetchSemanticsNodes().isNotEmpty()
                    }
                    onNodeWithTag("sidebar-note-action-delete").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("sidebar-note-${seeded.disposableNoteId.value}").fetchSemanticsNodes().isEmpty() &&
                            onAllNodesWithText("撤销").fetchSemanticsNodes().isNotEmpty()
                    }
                    onNodeWithText("撤销").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("sidebar-note-${seeded.disposableNoteId.value}").fetchSemanticsNodes().isNotEmpty()
                    }

                    waitUntil(timeoutMillis = 15_000) {
                        onAllNodesWithText("已保存").fetchSemanticsNodes().isNotEmpty()
                    }
                }

                // 锁定并重开加密工作区：核对侧边栏重命名已加密持久化，且被撤销删除的笔记 C 完整留存。
                runBlocking {
                    workspace.gateway.lock()
                    val unlocked = workspace.gateway.openRecentWorkspace()
                    val renamed = unlocked.notes.single { it.id == seeded.secondaryNoteId }.note
                    assertEquals("架构决策记录（已重命名）", renamed.title)
                    assertTrue(unlocked.notes.any { it.id == seeded.disposableNoteId })
                    workspace.gateway.lock()
                }

                // 8. 深色模式验收与截图导出（工作区 + 命令面板 + 快捷键指南）
                val darkStore = InMemoryAppearanceStore(AppearancePreferences(themeMode = ThemeMode.DARK))
                runDesktopComposeUiTest(width = 1280, height = 860) {
                    setContent {
                        App(
                            capabilities = workspace.capabilities,
                            dateTimeEnvironment = dateEnv,
                            appearanceStore = darkStore,
                        )
                    }
                    waitUntil(timeoutMillis = 15_000) {
                        onAllNodesWithTag("sidebar-note-${seeded.primaryNoteId.value}").fetchSemanticsNodes().isNotEmpty()
                    }
                    onNodeWithTag("sidebar-note-${seeded.primaryNoteId.value}").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("editor-status-capsule").fetchSemanticsNodes().isNotEmpty()
                    }
                    captureSnapshot("05-dark-workspace-hci.png")

                    onNodeWithTag("sidebar-command-palette-trigger").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("command-palette-dialog").fetchSemanticsNodes().isNotEmpty()
                    }
                    captureSnapshot("06-dark-command-palette.png")
                    onNodeWithTag("command-palette-input").performTextReplacement("> 快捷键")
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("palette-cmd-open-shortcuts").fetchSemanticsNodes().isNotEmpty()
                    }
                    onNodeWithTag("palette-cmd-open-shortcuts").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("shortcut-cheatsheet-dialog").fetchSemanticsNodes().isNotEmpty()
                    }
                    captureSnapshot("07-dark-shortcuts-dialog.png")
                }
            }
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    /** 预置测试笔记集合标识。 */
    private data class SeededNotes(
        /** 主验收笔记 ID（含待办、代码块、正文 FTS 关键词）。 */
        val primaryNoteId: ObjectId,
        /** 第二篇笔记 ID（验证历史穿梭与侧栏重命名）。 */
        val secondaryNoteId: ObjectId,
        /** 第三篇笔记 ID（验证延迟删除与轻提示撤销恢复）。 */
        val disposableNoteId: ObjectId,
    )

    /**
     * 向真实加密工作区写入 3 篇结构丰富的测试笔记，供全部 HCI 流程与 FTS 检索验收。
     *
     * @param env 隔离工作区环境。
     * @return 写入后的三篇笔记 ID 集合。
     */
    private fun seedHciWorkspace(env: WorkspaceSettingsTestEnvironment): SeededNotes = runBlocking {
        env.gateway.openRecentWorkspace()
        val tagsDef = WorkspaceDefaultSchemas.ordinaryTagsPropertyDefinition().copy(
            options = listOf(
                PropertyOption("tag-hci", "交互设计", colorToken = "indigo"),
                PropertyOption("tag-kbd", "键盘效率", colorToken = "teal"),
            ),
        )
        env.gateway.savePropertyDefinition(tagsDef)

        val primary = Note(
            title = "交互增强验收主文档",
            directTagIds = listOf(WorkspaceDefaults.DEFAULT_NOTE_TAG_ID),
            propertyValues = mapOf(
                WorkspaceDefaults.DEFAULT_TEXT_PROPERTY_ID to NotePropertyValue(
                    value = JsonPrimitive("验证编辑级撤销重做、全局命令面板、浏览历史与底部阅读统计胶囊。"),
                    source = PropertyValueSource.USER,
                    updatedAt = FIXED_NOW,
                ),
                WorkspaceDefaults.DEFAULT_TAGS_PROPERTY_ID to NotePropertyValue(
                    value = JsonArray(listOf(JsonPrimitive("tag-hci"), JsonPrimitive("tag-kbd"))),
                    source = PropertyValueSource.USER,
                    updatedAt = FIXED_NOW,
                ),
            ),
            blocks = listOf(
                Block(
                    id = BlockId("hci-h2-1"),
                    type = BlockTypes.HEADING,
                    orderKey = "a0",
                    content = HeadingBlockContent(level = 2, richText = RichText(listOf(InlineRun("一、键盘流与防误操作体系")))),
                ),
                Block(
                    id = BlockId("hci-p-1"),
                    type = BlockTypes.PARAGRAPH,
                    orderKey = "a1",
                    content = RichTextBlockContent(
                        RichText(listOf(InlineRun("全文检索唯一锚点：量子同步引擎内部校验token，用于验证命令面板异步联动加密 SQLite FTS。"))),
                    ),
                ),
                Block(
                    id = BlockId("hci-todo-1"),
                    type = BlockTypes.TODO,
                    orderKey = "a2",
                    content = TodoBlockContent(checked = true, richText = RichText(listOf(InlineRun("实现 600ms 合并撤销重做栈")))),
                ),
                Block(
                    id = BlockId("hci-todo-2"),
                    type = BlockTypes.TODO,
                    orderKey = "a3",
                    content = TodoBlockContent(checked = true, richText = RichText(listOf(InlineRun("落地 Ctrl+K 全局命令面板")))),
                ),
                Block(
                    id = BlockId("hci-todo-3"),
                    type = BlockTypes.TODO,
                    orderKey = "a4",
                    content = TodoBlockContent(checked = false, richText = RichText(listOf(InlineRun("复核浅色与深色双主题视觉截图")))),
                ),
                Block(
                    id = BlockId("hci-code-1"),
                    type = BlockTypes.CODE,
                    orderKey = "a5",
                    content = CodeBlockContent(
                        language = "kotlin",
                        text = "val stats = DocumentStatisticsCalculator.compute(note)\nprintln(stats.estimatedReadMinutes)",
                    ),
                ),
            ),
        )

        val secondary = Note(
            title = "架构决策记录与快捷键",
            directTagIds = listOf(WorkspaceDefaults.DEFAULT_NOTE_TAG_ID),
            blocks = listOf(
                Block(
                    id = BlockId("sec-p-1"),
                    type = BlockTypes.PARAGRAPH,
                    orderKey = "a0",
                    content = RichTextBlockContent(RichText(listOf(InlineRun("按 Alt+← / Alt+→ 或鼠标侧键可在历史访问过的多篇笔记间高速穿梭。")))),
                ),
            ),
        )

        val disposable = Note(
            title = "临时草稿待清理",
            directTagIds = listOf(WorkspaceDefaults.DEFAULT_NOTE_TAG_ID),
            blocks = listOf(
                Block(
                    id = BlockId("disp-p-1"),
                    type = BlockTypes.PARAGRAPH,
                    orderKey = "a0",
                    content = RichTextBlockContent(RichText(listOf(InlineRun("通过侧边栏右键删除后可在底部轻提示窗口内一键撤销恢复。")))),
                ),
            ),
        )

        val savedPrimary = env.gateway.saveNote(objectId = null, note = primary, expectedRevision = null)
        val savedSecondary = env.gateway.saveNote(objectId = null, note = secondary, expectedRevision = null)
        val savedDisposable = env.gateway.saveNote(objectId = null, note = disposable, expectedRevision = null)
        env.gateway.lock()
        SeededNotes(savedPrimary.id, savedSecondary.id, savedDisposable.id)
    }

    /**
     * 导出当前窗口及弹窗浮层的 Skia PNG 截图到独立报告目录，供人工逐张审阅。
     *
     * @param name 输出 PNG 文件名。
     */
    private fun ComposeUiTest.captureSnapshot(name: String) {
        val directory = Path.of("build", "reports", "ui-hci-enhancements")
        Files.createDirectories(directory)
        val roots = onAllNodes(isRoot()).fetchSemanticsNodes()
        roots.indices.forEach { index ->
            Image.makeFromBitmap(onAllNodes(isRoot())[index].captureToImage().asSkiaBitmap()).use { image ->
                image.encodeToData(EncodedImageFormat.PNG)!!.use { data ->
                    val prefix = if (roots.size == 1) "" else "root$index-"
                    Files.write(directory.resolve("$prefix$name"), data.bytes)
                }
            }
        }
    }

    /**
     * 供测试注入浅色或深色主题的内存外观偏好存储。
     *
     * @param initial 初始外观偏好。
     */
    private class InMemoryAppearanceStore(initial: AppearancePreferences) : AppearancePreferenceStore {
        private var current = initial

        /** @return 当前内存外观偏好。 */
        override suspend fun load(): AppearancePreferences = current

        /** @param preferences 更新后的外观偏好。 */
        override suspend fun save(preferences: AppearancePreferences) {
            current = preferences
        }
    }

    private companion object {
        /** 脱敏固定时间戳。 */
        const val FIXED_NOW = "2026-09-30T14:30:00Z"

        /** 隔离中文日期时间环境。 */
        val TEST_SYSTEM = SystemDateTimeSettings("zh-CN", "Asia/Shanghai", "yyyy/M/d", "HH:mm")
    }
}
