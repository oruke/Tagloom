package com.oruke.tagloom.ui

import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.oruke.tagloom.App
import com.oruke.tagloom.core.model.*
import com.oruke.tagloom.core.workspace.WorkspaceDefaults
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

/** 端到端验证扩展属性类型与统一编辑器在真实桌面加密工作区中的交互、持久化与视觉渲染。 */
@OptIn(ExperimentalTestApi::class)
class PropertyEditorsUiTest {
    /** 验证 date/datetime/time、cascader（任意层级与仅末级）、rating、progress 与 relation 全链路闭环并导出视觉快照。 */
    @Test
    fun editsAndPersistsAllExtendedPropertyControlsEndToEnd() {
        val previousLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
            WorkspaceSettingsTestEnvironment().use { workspace ->
                val targetNoteId = prepareWorkspaceWithAllProperties(workspace)
                val platform = object : DateTimePlatform by JvmDateTimePlatform({ TEST_SYSTEM }) {
                    /** @return 固定测试时钟。 */
                    override fun currentTimestamp(): String = FIXED_NOW
                }
                val dateEnv = DateTimeEnvironment(platform, FileDateTimePreferenceStore(workspace.root.resolve("display.json")))

                runDesktopComposeUiTest(width = 1280, height = 880) {
                    setContent {
                        App(
                            capabilities = workspace.capabilities,
                            dateTimeEnvironment = dateEnv,
                        )
                    }
                    waitUntil(timeoutMillis = 15_000) {
                        onAllNodesWithText("属性系统全类型验收").fetchSemanticsNodes().isNotEmpty()
                    }
                    // 确保选中主验证笔记
                    onAllNodesWithText("属性系统全类型验收").onFirst().performClick()
                    waitUntil(timeoutMillis = 15_000) {
                        onAllNodes(hasContentDescription("09:30")).fetchSemanticsNodes().isNotEmpty()
                    }
                    captureSnapshot("01-note-header-all-properties.png")

                    // 1. 纯日期真正 H5 分段行内编辑：点中年份段输入 "2024" -> 自动跳月输入 "2" -> 自动跳日输入 "29"（闰年合法）-> 回年份按 ↑ 变 2025 自动重算日为 28，截图高亮分段！
                    onNodeWithTag("temporal-seg-date-year").performClick()
                    onNodeWithTag("temporal-field-date").performKeyInput {
                        pressKey(Key.Two)
                        pressKey(Key.Zero)
                        pressKey(Key.Two)
                        pressKey(Key.Four)
                        pressKey(Key.Two)
                        pressKey(Key.Two)
                        pressKey(Key.Nine)
                    }
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodes(hasContentDescription("2024/02/29")).fetchSemanticsNodes().isNotEmpty()
                    }
                    // 回到年份段按 ↑ 升至 2025（平年），自动把 29 日钳位重算为 28 日
                    onNodeWithTag("temporal-seg-date-year").performClick()
                    onNodeWithTag("temporal-field-date").performKeyInput { pressKey(Key.DirectionUp) }
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodes(hasContentDescription("2025/02/28")).fetchSemanticsNodes().isNotEmpty()
                    }
                    // 切到月份段保留高亮截图，验证真正 H5 整段高亮无自由竖线光标
                    onNodeWithTag("temporal-seg-date-month").performClick()
                    assertEquals(0, onAllNodesWithTag("temporal-picker-popover").fetchSemanticsNodes().size)
                    captureSnapshot("02-temporal-h5-segment-focused.png")

                    // 再点右侧日历图标打开纯可视化月历 -> 点选 2025/2/18 即刻提交关闭
                    onNodeWithTag("temporal-picker-trigger-date").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("temporal-day-2025-2-18").fetchSemanticsNodes().isNotEmpty()
                    }
                    captureSnapshot("03-temporal-date-calendar-popover.png")
                    onNodeWithTag("temporal-day-2025-2-18").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodes(hasContentDescription("2025/02/18")).fetchSemanticsNodes().isNotEmpty() &&
                            onAllNodesWithTag("temporal-picker-popover").fetchSemanticsNodes().isEmpty()
                    }

                    // 2. 纯时间选择器交互：点击右侧时钟图标呼出纯可视化时分列 -> 点选 14 时 45 分 -> 确定
                    onNodeWithTag("temporal-picker-trigger-time").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("temporal-picker-popover").fetchSemanticsNodes().isNotEmpty()
                    }
                    captureSnapshot("04-temporal-time-popover.png")
                    onNodeWithTag("temporal-hour-14").performScrollTo().performClick()
                    onNodeWithTag("temporal-minute-45").performScrollTo().performClick()
                    onNodeWithTag("temporal-picker-confirm").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodes(hasContentDescription("14:45")).fetchSemanticsNodes().isNotEmpty()
                    }

                    // 3. 日期时间选择器交互：点击右侧日历图标呼出月历 + 时分并排纯可视化弹层，点选 18 日后保存
                    onNodeWithTag("temporal-picker-trigger-datetime").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("temporal-day-2026-9-18").fetchSemanticsNodes().isNotEmpty()
                    }
                    captureSnapshot("05-temporal-datetime-popover.png")
                    onNodeWithTag("temporal-day-2026-9-18").performClick()
                    onNodeWithTag("temporal-picker-confirm").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodes(hasContentDescription("2026/09/18 07:15")).fetchSemanticsNodes().isNotEmpty()
                    }

                    // 3. 级联选择器（多列横向展开）：展开 技术部 -> 后端组 -> 选中 同步引擎
                    onNodeWithTag("cascader-field-${CASCADER_ID.value}").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("cascader-option-eng").fetchSemanticsNodes().isNotEmpty()
                    }
                    onNodeWithTag("cascader-option-eng").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("cascader-option-backend").fetchSemanticsNodes().isNotEmpty()
                    }
                    onNodeWithTag("cascader-option-backend").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("cascader-option-sync").fetchSemanticsNodes().isNotEmpty()
                    }
                    captureSnapshot("04-cascader-multicolumn-popover.png")
                    onNodeWithTag("cascader-option-sync").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithText("技术部 / 后端组 / 同步引擎").fetchSemanticsNodes().isNotEmpty()
                    }

                    // 4. 仅末级叶子级联校验：父级无单选按钮，点击仅展开下级，选择末级叶子生效
                    onNodeWithTag("cascader-field-${CASCADER_LEAF_ID.value}").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("cascader-option-eng").fetchSemanticsNodes().isNotEmpty()
                    }
                    assertEquals(0, onAllNodesWithTag("cascader-select-eng").fetchSemanticsNodes().size)
                    onNodeWithTag("cascader-option-eng").performClick()
                    onNodeWithTag("cascader-option-frontend").performClick()
                    onNodeWithTag("cascader-option-editor").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithText("技术部 / 前端组 / 编辑器").fetchSemanticsNodes().isNotEmpty()
                    }

                    // 5. 5 星评分交互：点击第 4 颗星
                    onNodeWithTag("rating-star-4").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithText("4/5").fetchSemanticsNodes().isNotEmpty()
                    }

                    // 6. 进度条交互：打开滑块弹层 -> 截图 -> 点击 75% 快捷档位
                    onNodeWithTag("property-progress-trigger").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("property-progress-popover").fetchSemanticsNodes().isNotEmpty()
                    }
                    captureSnapshot("05-progress-popover.png")
                    onNodeWithTag("property-progress-preset-75").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithText("75%").fetchSemanticsNodes().isNotEmpty()
                    }
                    // 关闭进度弹层后再操作关系选择器
                    onNodeWithTag("property-progress-trigger").performClick()
                    waitForIdle()

                    // 7. 关系属性交互：点击 "关联笔记" -> 截图 -> 选中目标笔记
                    onNodeWithText("关联笔记").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("relation-picker").fetchSemanticsNodes().isNotEmpty()
                    }
                    captureSnapshot("06-relation-picker-popover.png")
                    onNodeWithTag("relation-option-${targetNoteId.value}").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithText("架构设计基线").fetchSemanticsNodes().isNotEmpty()
                    }
                    // 等待自动防抖落盘完成
                    waitUntil(timeoutMillis = 15_000) {
                        onAllNodesWithText("已保存").fetchSemanticsNodes().isNotEmpty()
                    }
                    captureSnapshot("07-note-header-after-edits.png")
                }

                // 锁定并重新从加密磁盘打开，严格核对所有持久化协议值
                runBlocking {
                    workspace.gateway.lock()
                    val reopened = workspace.gateway.openRecentWorkspace()
                    val mainNote = reopened.notes.single { it.note.title == "属性系统全类型验收" }.note
                    assertEquals(JsonPrimitive("2025-02-18"), mainNote.propertyValues.getValue(DATE_ID).value)
                    assertEquals(JsonPrimitive("14:45"), mainNote.propertyValues.getValue(TIME_ID).value)
                    assertEquals(JsonPrimitive("2026-09-17T23:15:00Z"), mainNote.propertyValues.getValue(DATETIME_ID).value)
                    assertEquals(JsonPrimitive("sync"), mainNote.propertyValues.getValue(CASCADER_ID).value)
                    assertEquals(JsonPrimitive("editor"), mainNote.propertyValues.getValue(CASCADER_LEAF_ID).value)
                    assertEquals(JsonPrimitive(4), mainNote.propertyValues.getValue(RATING_ID).value)
                    assertEquals(JsonPrimitive(75), mainNote.propertyValues.getValue(PROGRESS_ID).value)
                    assertEquals(JsonArray(listOf(JsonPrimitive(targetNoteId.value))), mainNote.propertyValues.getValue(RELATION_ID).value)
                }
            }
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    /**
     * 在真实加密工作区中准备包含全部扩展属性与关联目标笔记的测试夹具。
     *
     * @param env 隔离真实工作区环境。
     * @return 用于 relation 关联测试的目标笔记 ID。
     */
    private fun prepareWorkspaceWithAllProperties(env: WorkspaceSettingsTestEnvironment): ObjectId = runBlocking {
        env.gateway.openRecentWorkspace()
        val deptOptions = listOf(
            PropertyOption("eng", "技术部"),
            PropertyOption("backend", "后端组", parentOptionId = "eng"),
            PropertyOption("sync", "同步引擎", parentOptionId = "backend"),
            PropertyOption("frontend", "前端组", parentOptionId = "eng"),
            PropertyOption("editor", "编辑器", parentOptionId = "frontend"),
            PropertyOption("product", "产品部"),
        )
        listOf(
            PropertyDefinition(DATE_ID, "截止日期", PropertyTypes.DATE),
            PropertyDefinition(DATETIME_ID, "提醒时刻", PropertyTypes.DATETIME),
            PropertyDefinition(TIME_ID, "每日站会", PropertyTypes.TIME),
            PropertyDefinition(CASCADER_ID, "归属模块", PropertyTypes.CASCADER, options = deptOptions, hierarchical = true, cascaderLeafOnly = false),
            PropertyDefinition(CASCADER_LEAF_ID, "精确组件", PropertyTypes.CASCADER, options = deptOptions, hierarchical = true, cascaderLeafOnly = true),
            PropertyDefinition(RATING_ID, "优先级评分", PropertyTypes.RATING),
            PropertyDefinition(PROGRESS_ID, "完成进度", PropertyTypes.PROGRESS),
            PropertyDefinition(RELATION_ID, "关联文档", PropertyTypes.RELATION, relationMultiple = true),
            PropertyDefinition(BOOL_ID, "已归档", PropertyTypes.BOOLEAN),
            PropertyDefinition(NUMBER_ID, "预估工时", PropertyTypes.NUMBER),
            PropertyDefinition(URL_ID, "设计稿", PropertyTypes.URL),
            PropertyDefinition(EMAIL_ID, "负责人邮箱", PropertyTypes.EMAIL),
        ).forEach { def -> env.gateway.savePropertyDefinition(def) }

        val targetNote = env.gateway.saveNote(
            objectId = null,
            note = Note(
                title = "架构设计基线",
                directTagIds = listOf(WorkspaceDefaults.DEFAULT_NOTE_TAG_ID),
            ),
            expectedRevision = null,
        )

        env.gateway.saveNote(
            objectId = null,
            note = Note(
                title = "属性系统全类型验收",
                directTagIds = listOf(WorkspaceDefaults.DEFAULT_NOTE_TAG_ID),
                manualPropertyBindings = listOf(
                    ManualPropertyBinding(DATE_ID),
                    ManualPropertyBinding(DATETIME_ID),
                    ManualPropertyBinding(TIME_ID),
                    ManualPropertyBinding(CASCADER_ID),
                    ManualPropertyBinding(CASCADER_LEAF_ID),
                    ManualPropertyBinding(RATING_ID),
                    ManualPropertyBinding(PROGRESS_ID),
                    ManualPropertyBinding(RELATION_ID),
                    ManualPropertyBinding(BOOL_ID),
                    ManualPropertyBinding(NUMBER_ID),
                    ManualPropertyBinding(URL_ID),
                    ManualPropertyBinding(EMAIL_ID),
                ),
                propertyValues = mapOf(
                    DATE_ID to NotePropertyValue(JsonPrimitive("2026-09-16"), PropertyValueSource.USER, updatedAt = FIXED_NOW),
                    DATETIME_ID to NotePropertyValue(JsonPrimitive("2026-09-16T23:15:00Z"), PropertyValueSource.USER, updatedAt = FIXED_NOW),
                    TIME_ID to NotePropertyValue(JsonPrimitive("09:30"), PropertyValueSource.USER, updatedAt = FIXED_NOW),
                    BOOL_ID to NotePropertyValue(JsonPrimitive(true), PropertyValueSource.USER, updatedAt = FIXED_NOW),
                    NUMBER_ID to NotePropertyValue(JsonPrimitive(8), PropertyValueSource.USER, updatedAt = FIXED_NOW),
                    URL_ID to NotePropertyValue(JsonPrimitive("https://tagloom.example.com/spec"), PropertyValueSource.USER, updatedAt = FIXED_NOW),
                    EMAIL_ID to NotePropertyValue(JsonPrimitive("owner@example.com"), PropertyValueSource.USER, updatedAt = FIXED_NOW),
                ),
            ),
            expectedRevision = null,
        )
        env.gateway.lock()
        targetNote.id
    }

    /**
     * 将当前桌面窗口及弹层根截图保存至 build 报告目录供人工视觉核对。
     *
     * @param name 截图文件名。
     */
    private fun ComposeUiTest.captureSnapshot(name: String) {
        val directory = Path.of("build", "reports", "property-editors-ui")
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

    private companion object {
        /** 测试纯日期属性 ID。 */
        val DATE_ID = PropertyId("ui-test-date")

        /** 测试日期时间属性 ID。 */
        val DATETIME_ID = PropertyId("ui-test-datetime")

        /** 测试纯时间属性 ID。 */
        val TIME_ID = PropertyId("ui-test-time")

        /** 测试任意层级级联属性 ID。 */
        val CASCADER_ID = PropertyId("ui-test-cascader")

        /** 测试仅末级叶子级联属性 ID。 */
        val CASCADER_LEAF_ID = PropertyId("ui-test-cascader-leaf")

        /** 测试评分属性 ID。 */
        val RATING_ID = PropertyId("ui-test-rating")

        /** 测试进度属性 ID。 */
        val PROGRESS_ID = PropertyId("ui-test-progress")

        /** 测试关系属性 ID。 */
        val RELATION_ID = PropertyId("ui-test-relation")

        /** 测试布尔属性 ID。 */
        val BOOL_ID = PropertyId("ui-test-bool")

        /** 测试数值属性 ID。 */
        val NUMBER_ID = PropertyId("ui-test-number")

        /** 测试链接属性 ID。 */
        val URL_ID = PropertyId("ui-test-url")

        /** 测试邮箱属性 ID。 */
        val EMAIL_ID = PropertyId("ui-test-email")

        /** 脱敏固定时钟。 */
        const val FIXED_NOW = "2026-09-16T20:07:00Z"

        /** 隔离系统日期时间规则。 */
        val TEST_SYSTEM = SystemDateTimeSettings("zh-CN", "Asia/Shanghai", "yyyy/M/d", "HH:mm")
    }
}
