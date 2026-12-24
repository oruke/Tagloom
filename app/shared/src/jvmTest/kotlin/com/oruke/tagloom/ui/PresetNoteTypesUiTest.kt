package com.oruke.tagloom.ui

import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.oruke.tagloom.App
import com.oruke.tagloom.core.model.HeadingBlockContent
import com.oruke.tagloom.core.workspace.PresetNoteTypeSchemas
import com.oruke.tagloom.core.workspace.WorkspaceDefaults
import com.oruke.tagloom.theme.AppearancePreferenceStore
import com.oruke.tagloom.theme.AppearancePreferences
import com.oruke.tagloom.theme.ThemeMode
import com.oruke.tagloom.time.CivilDateTimeParts
import com.oruke.tagloom.time.DateTimeEnvironment
import com.oruke.tagloom.time.DateTimePlatform
import com.oruke.tagloom.time.DateTimePreferences
import com.oruke.tagloom.time.FileDateTimePreferenceStore
import com.oruke.tagloom.time.JvmDateTimePlatform
import com.oruke.tagloom.time.SystemDateTimeSettings
import kotlinx.coroutines.runBlocking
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
 * 端到端验收 9 类按需预置笔记类型、类型库一键启用、类型编辑器 Markdown 正文模板编辑、
 * 新建弹窗分区展示与直达创建（含日记自动填当天日期与标题），并导出浅/深双主题真实截图。
 */
@OptIn(ExperimentalTestApi::class)
class PresetNoteTypesUiTest {

    /**
     * 在真实加密工作区跑通预置库启用、模板自定义、新建弹窗一键启用日记与重开加密持久化校验，并导出双主题视觉截图。
     */
    @Test
    fun verifiesPresetLibraryEnableTemplateEditingPickerCreationAndDualThemeSnapshots() {
        val previousLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
            WorkspaceSettingsTestEnvironment().use { workspace ->
                val platform = object : DateTimePlatform by JvmDateTimePlatform({ TEST_SYSTEM }) {
                    /** @return 固定测试时钟。 */
                    override fun currentTimestamp(): String = FIXED_NOW

                    /** @return 与固定测试时钟一致的上海本地历法分段。 */
                    override fun currentCivilParts(
                        preferences: DateTimePreferences,
                        system: SystemDateTimeSettings,
                    ): CivilDateTimeParts = CivilDateTimeParts(2026, 9, 30, 22, 30, 0)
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
                        onAllNodesWithTag("supertag-navigation").fetchSemanticsNodes().isNotEmpty()
                    }

                    // 1. 打开「笔记类型」管理页 -> 验证「推荐预置类型」分区展示并导出浅色截图
                    onNodeWithTag("supertag-navigation").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("supertag-preset-card-${PresetNoteTypeSchemas.TASK_TYPE_ID.value}")
                            .fetchSemanticsNodes().isNotEmpty()
                    }
                    captureSnapshot("01-light-library-presets.png")

                    // 2. 在类型库一键启用「任务」预置 -> 确认进入已启用列表并从预置区移出 -> 展开统一扁平菜单截图
                    onNodeWithTag("supertag-preset-enable-${PresetNoteTypeSchemas.TASK_TYPE_ID.value}").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("supertag-library-item-${PresetNoteTypeSchemas.TASK_TYPE_ID.value}")
                            .fetchSemanticsNodes().isNotEmpty() &&
                            onAllNodesWithTag("supertag-preset-card-${PresetNoteTypeSchemas.TASK_TYPE_ID.value}")
                                .fetchSemanticsNodes().isEmpty()
                    }
                    onNodeWithTag("supertag-menu-${PresetNoteTypeSchemas.TASK_TYPE_ID.value}").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("supertag-menu-new-note-${PresetNoteTypeSchemas.TASK_TYPE_ID.value}")
                            .fetchSemanticsNodes().isNotEmpty()
                    }
                    captureSnapshot("01b-light-library-menu.png")
                    onNodeWithText("编辑").performClick()

                    // 3. 在「任务」类型编辑器查看并微调 Markdown 正文模板 -> 截图并保存
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("supertag-template-input").fetchSemanticsNodes().isNotEmpty()
                    }
                    onNodeWithTag("supertag-template-input").performScrollTo()
                    onNodeWithTag("supertag-template-input").performTextReplacement(
                        "## 目标与验收\n\n- [ ] 拆解关键执行步骤\n\n## 复盘总结",
                    )
                    waitForIdle()
                    captureSnapshot("02-light-template-editor.png")
                    onNodeWithTag("supertag-save").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("supertag-library-search").fetchSemanticsNodes().isNotEmpty()
                    }

                    // 4. 点击「+ 新建笔记」 -> 验证分区展示「已启用类型」与「推荐预置」 -> 导出浅色弹窗截图
                    onNodeWithTag("sidebar-new-note").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("supertag-picker").fetchSemanticsNodes().isNotEmpty() &&
                            onAllNodesWithTag("supertag-picker-item-${PresetNoteTypeSchemas.TASK_TYPE_ID.value}")
                                .fetchSemanticsNodes().isNotEmpty()
                    }
                    captureSnapshot("03-light-picker-presets.png")

                    // 5. 在新建弹窗搜索英文别名 "daily" -> 直接点选未启用的「日记」预置 -> 自动启用并创建带当天标题与模板的日记
                    onNodeWithTag("supertag-picker-search").performTextReplacement("daily")
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("supertag-picker-preset-${PresetNoteTypeSchemas.DAILY_TYPE_ID.value}")
                            .fetchSemanticsNodes().isNotEmpty()
                    }
                    onNodeWithTag("supertag-picker-preset-${PresetNoteTypeSchemas.DAILY_TYPE_ID.value}").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("supertag-picker").fetchSemanticsNodes().isEmpty() &&
                            onAllNodesWithText("今日计划").fetchSemanticsNodes().isNotEmpty()
                    }
                    // 等待自动保存落盘并截取日记完整浅色效果
                    waitUntil(timeoutMillis = 15_000) {
                        onAllNodesWithText("已保存").fetchSemanticsNodes().isNotEmpty()
                    }
                    captureSnapshot("04-light-daily-note-created.png")

                    // 6. 回到类型库页通过已启用卡片菜单的「新建该类型笔记」直接新建一篇自定义模板的「任务」笔记
                    onNodeWithTag("supertag-navigation").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("supertag-menu-${PresetNoteTypeSchemas.TASK_TYPE_ID.value}")
                            .fetchSemanticsNodes().isNotEmpty()
                    }
                    onNodeWithTag("supertag-menu-${PresetNoteTypeSchemas.TASK_TYPE_ID.value}").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("supertag-menu-new-note-${PresetNoteTypeSchemas.TASK_TYPE_ID.value}")
                            .fetchSemanticsNodes().isNotEmpty()
                    }
                    onNodeWithTag("supertag-menu-new-note-${PresetNoteTypeSchemas.TASK_TYPE_ID.value}").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithText("复盘总结").fetchSemanticsNodes().isNotEmpty() &&
                            onAllNodesWithText("待办").fetchSemanticsNodes().isNotEmpty()
                    }
                    waitUntil(timeoutMillis = 15_000) {
                        onAllNodesWithText("已保存").fetchSemanticsNodes().isNotEmpty()
                    }

                    // 6b. 打开链接库页导出浅色扁平页眉与工具条截图
                    onNodeWithTag("link-navigation").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("link-library").fetchSemanticsNodes().isNotEmpty()
                    }
                    captureSnapshot("07-light-link-library.png")
                }

                // 锁定并重开真实加密工作区，核对预置类型、自定义模板与日记自动日期均已加密持久化。
                runBlocking {
                    workspace.gateway.lock()
                    val unlocked = workspace.gateway.openRecentWorkspace()
                    val taskTag = unlocked.tagDefinitions.single { it.definition.id == PresetNoteTypeSchemas.TASK_TYPE_ID }.definition
                    assertTrue(
                        taskTag.templateBlocks.any { (it.content as? HeadingBlockContent)?.richText?.plainText == "复盘总结" },
                    )
                    assertTrue(unlocked.tagDefinitions.any { it.definition.id == PresetNoteTypeSchemas.DAILY_TYPE_ID })
                    val dailyNote = unlocked.notes.single { PresetNoteTypeSchemas.DAILY_TYPE_ID in it.note.directTagIds }.note
                    assertEquals("2026-09-30", dailyNote.title)
                    assertEquals(
                        JsonPrimitive("2026-09-30"),
                        dailyNote.propertyValues[WorkspaceDefaults.DEFAULT_DATE_PROPERTY_ID]?.value,
                    )
                    val taskNote = unlocked.notes.single { PresetNoteTypeSchemas.TASK_TYPE_ID in it.note.directTagIds }.note
                    assertEquals(
                        JsonPrimitive("todo"),
                        taskNote.propertyValues[PresetNoteTypeSchemas.TASK_STATUS_PROPERTY_ID]?.value,
                    )
                    assertTrue(
                        taskNote.blocks.any { (it.content as? HeadingBlockContent)?.richText?.plainText == "复盘总结" },
                    )
                    workspace.gateway.lock()
                }

                // 7. 深色模式打开同一工作区并导出类型库预置区与新建弹窗截图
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
                        onAllNodesWithTag("supertag-navigation").fetchSemanticsNodes().isNotEmpty()
                    }
                    onNodeWithTag("supertag-navigation").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("supertag-preset-card-${PresetNoteTypeSchemas.PROJECT_TYPE_ID.value}")
                            .fetchSemanticsNodes().isNotEmpty()
                    }
                    captureSnapshot("05-dark-library-presets.png")

                    onNodeWithTag("sidebar-new-note").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("supertag-picker").fetchSemanticsNodes().isNotEmpty()
                    }
                    captureSnapshot("06-dark-picker-presets.png")
                    onNodeWithTag("supertag-picker-search").performKeyInput {
                        pressKey(androidx.compose.ui.input.key.Key.Escape)
                    }
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("supertag-picker").fetchSemanticsNodes().isEmpty()
                    }
                    onNodeWithTag("link-navigation").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("link-library").fetchSemanticsNodes().isNotEmpty()
                    }
                    captureSnapshot("08-dark-link-library.png")
                }
            }
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    /**
     * 导出当前窗口及弹窗浮层的 Skia PNG 截图到独立报告目录，供人工逐张审阅。
     *
     * @param name 输出 PNG 文件名。
     */
    private fun ComposeUiTest.captureSnapshot(name: String) {
        val directory = Path.of("build", "reports", "ui-preset-note-types")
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
        /** 脱敏固定 UTC 时间（对应 Asia/Shanghai 2026-09-30 22:30）。 */
        const val FIXED_NOW = "2026-09-30T14:30:00Z"

        /** 隔离中文日期时间环境。 */
        val TEST_SYSTEM = SystemDateTimeSettings("zh-CN", "Asia/Shanghai", "yyyy/M/d", "HH:mm")
    }
}
