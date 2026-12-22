package com.oruke.tagloom.ui

import androidx.compose.ui.graphics.asSkiaBitmap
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
 * 端到端验收扁平层次布局、可折叠属性卡片、Anytype 10 色行内改色持久化与悬停快捷移除，并导出浅色/深色双主题真实截图。
 */
@OptIn(ExperimentalTestApi::class)
class UiDesignSystemAndColorFlowTest {
    /**
     * 验证行内改色（单选 + 普通标签）、悬停移除标签芯片、属性面板折叠展开，并在重开加密工作区后以浅/深双主题核对持久化与画面。
     */
    @Test
    fun verifiesFlatLayoutInlineRecoloringHoverRemoveAndDualThemeSnapshots() {
        val previousLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
            WorkspaceSettingsTestEnvironment().use { workspace ->
                val noteId = seedRichWorkspace(workspace)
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
                        onAllNodesWithText("设计系统重构路线图").fetchSemanticsNodes().isNotEmpty()
                    }
                    onAllNodesWithText("设计系统重构路线图").onFirst().performClick()
                    waitUntil(timeoutMillis = 15_000) {
                        onAllNodesWithTag("note-properties-card").fetchSemanticsNodes().isNotEmpty()
                    }

                    // 1. 浅色模式完整工作区首屏截图（展示三栏层次、柔彩 Supertag/Tag、双列居中竖线属性卡片与正文功能块）
                    captureSnapshot("01-light-full-workspace.png")

                    // 2. 在单选「状态」下拉菜单中点击行内改色色点 -> 展开 Anytype 10 色色板 -> 截图 -> 切换为 teal 并持久化
                    onNodeWithTag("property-option-chip-status-done").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("option-color-trigger-status-done").fetchSemanticsNodes().isNotEmpty()
                    }
                    onNodeWithTag("option-color-trigger-status-done").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("color-swatch-teal").fetchSemanticsNodes().isNotEmpty()
                    }
                    captureSnapshot("02-light-inline-color-popover.png")
                    onNodeWithTag("color-swatch-teal").performClick()
                    // 关闭状态下拉（点标题失焦或 Esc）
                    onNodeWithTag("note-title-input").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("option-color-trigger-status-done").fetchSemanticsNodes().isEmpty()
                    }

                    // 3. 在普通 `#标签` 下拉菜单中对 `#架构` 行内改色为 orange
                    onNodeWithTag("ordinary-tag-chip-tag-arch").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("tag-color-trigger-tag-arch").fetchSemanticsNodes().isNotEmpty()
                    }
                    onNodeWithTag("tag-color-trigger-tag-arch").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("color-swatch-orange").fetchSemanticsNodes().isNotEmpty()
                    }
                    onNodeWithTag("color-swatch-orange").performClick()
                    onNodeWithTag("note-title-input").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("tag-color-trigger-tag-arch").fetchSemanticsNodes().isEmpty()
                    }

                    // 4. 鼠标悬停到 `#高优` 标签胶囊 -> 验证悬停浮现快捷 × 按钮 -> 一键移除该标签
                    onNodeWithTag("ordinary-tag-chip-tag-urgent").performMouseInput {
                        enter(center)
                    }
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("tag-chip-remove-tag-urgent").fetchSemanticsNodes().isNotEmpty()
                    }
                    onNodeWithTag("tag-chip-remove-tag-urgent").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("ordinary-tag-chip-tag-urgent").fetchSemanticsNodes().isEmpty()
                    }

                    // 5. 点击属性卡片头栏一键收起属性面板并截图
                    onNodeWithTag("note-properties-toggle").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("property-option-chip-status-done").fetchSemanticsNodes().isEmpty()
                    }
                    captureSnapshot("03-light-properties-collapsed.png")
                    // 再展开属性面板确认可逆
                    onNodeWithTag("note-properties-toggle").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("property-option-chip-status-done").fetchSemanticsNodes().isNotEmpty()
                    }

                    // 等待自动保存落盘
                    waitUntil(timeoutMillis = 15_000) {
                        onAllNodesWithText("已保存").fetchSemanticsNodes().isNotEmpty()
                    }
                }

                // 锁定并直接从加密工作区核对行内改色与移除标签已真实持久化
                runBlocking {
                    workspace.gateway.lock()
                    val unlocked = workspace.gateway.openRecentWorkspace()
                    val savedStatus = unlocked.propertyDefinitions.single { it.definition.id == STATUS_ID }.definition
                    assertEquals("teal", savedStatus.options.single { it.id == "status-done" }.colorToken)
                    val savedTags = unlocked.propertyDefinitions.single {
                        it.definition.id == WorkspaceDefaults.DEFAULT_TAGS_PROPERTY_ID
                    }.definition
                    assertEquals("orange", savedTags.options.single { it.id == "tag-arch" }.colorToken)
                    val savedNote = unlocked.notes.single { it.id == noteId }.note
                    val remainingTagIds = (savedNote.propertyValues[WorkspaceDefaults.DEFAULT_TAGS_PROPERTY_ID]?.value as? JsonArray)
                        ?.mapNotNull { (it as? JsonPrimitive)?.content }
                        .orEmpty()
                    assertTrue("tag-urgent" !in remainingTagIds)
                    assertTrue("tag-arch" in remainingTagIds)
                    workspace.gateway.lock()
                }

                // 6. 深色模式打开同一加密工作区并导出双主题视觉对比图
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
                        onAllNodesWithText("设计系统重构路线图").fetchSemanticsNodes().isNotEmpty()
                    }
                    onAllNodesWithText("设计系统重构路线图").onFirst().performClick()
                    waitUntil(timeoutMillis = 15_000) {
                        onAllNodesWithTag("note-properties-card").fetchSemanticsNodes().isNotEmpty()
                    }
                    captureSnapshot("04-dark-full-workspace.png")
                }
            }
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    /**
     * 向真实加密工作区写入彩色超级标签、彩色普通标签、多类属性与结构化正文功能块。
     *
     * @param env 隔离工作区测试环境。
     * @return 构造完成的主验证笔记 ID。
     */
    private fun seedRichWorkspace(env: WorkspaceSettingsTestEnvironment): ObjectId = runBlocking {
        env.gateway.openRecentWorkspace()

        val tagsDef = WorkspaceDefaultSchemas.ordinaryTagsPropertyDefinition().copy(
            options = listOf(
                PropertyOption("tag-design", "产品设计", colorToken = "blue"),
                PropertyOption("tag-urgent", "高优", colorToken = "red"),
                PropertyOption("tag-arch", "架构", colorToken = "purple"),
            ),
        )
        val dateDef = PropertyDefinition(id = DATE_ID, name = "日期", type = PropertyTypes.DATE)
        val statusDef = PropertyDefinition(
            id = STATUS_ID,
            name = "状态",
            type = PropertyTypes.SELECT,
            options = listOf(
                PropertyOption("status-todo", "待规划", colorToken = "gray"),
                PropertyOption("status-doing", "进行中", colorToken = "indigo"),
                PropertyOption("status-done", "完成", colorToken = "green"),
                PropertyOption("status-blocked", "阻塞", colorToken = "red"),
            ),
        )
        val domainDef = PropertyDefinition(
            id = DOMAIN_ID,
            name = "领域",
            type = PropertyTypes.MULTI_SELECT,
            options = listOf(
                PropertyOption("dom-desktop", "桌面端", colorToken = "teal"),
                PropertyOption("dom-sync", "加密同步", colorToken = "orange"),
                PropertyOption("dom-ai", "Agent", colorToken = "pink"),
            ),
        )
        val categoryDef = PropertyDefinition(
            id = CATEGORY_ID,
            name = "归属分类",
            type = PropertyTypes.CASCADER,
            hierarchical = true,
            options = listOf(
                PropertyOption("cat-eng", "研发", colorToken = "indigo"),
                PropertyOption("cat-client", "客户端", colorToken = "blue", parentOptionId = "cat-eng"),
                PropertyOption("cat-ui", "设计系统", colorToken = "purple", parentOptionId = "cat-client"),
            ),
        )
        listOf(tagsDef, dateDef, statusDef, domainDef, categoryDef).forEach { definition ->
            env.gateway.savePropertyDefinition(definition)
        }

        val projectTag = TagDefinition(
            id = PROJECT_TAG_ID,
            name = "方案文档",
            iconKey = "book",
            colorToken = "indigo",
            propertyBindings = listOf(
                TagPropertyBinding(DATE_ID, order = 0),
                TagPropertyBinding(STATUS_ID, order = 1),
                TagPropertyBinding(DOMAIN_ID, order = 2),
                TagPropertyBinding(CATEGORY_ID, order = 3),
            ),
        )
        env.gateway.saveTagDefinition(projectTag)

        val calloutId = BlockId("blk-callout-1")
        val note = Note(
            title = "设计系统重构路线图",
            directTagIds = listOf(WorkspaceDefaults.DEFAULT_NOTE_TAG_ID, PROJECT_TAG_ID),
            propertyValues = mapOf(
                WorkspaceDefaults.DEFAULT_TEXT_PROPERTY_ID to NotePropertyValue(
                    value = JsonPrimitive("层次扁平风、Anytype 10 色语义调色盘与可折叠属性面板落地记录。"),
                    source = PropertyValueSource.USER,
                    updatedAt = FIXED_NOW,
                ),
                WorkspaceDefaults.DEFAULT_TAGS_PROPERTY_ID to NotePropertyValue(
                    value = JsonArray(listOf(JsonPrimitive("tag-design"), JsonPrimitive("tag-urgent"), JsonPrimitive("tag-arch"))),
                    source = PropertyValueSource.USER,
                    updatedAt = FIXED_NOW,
                ),
                DATE_ID to NotePropertyValue(value = JsonPrimitive("2026-09-30"), source = PropertyValueSource.USER, updatedAt = FIXED_NOW),
                STATUS_ID to NotePropertyValue(value = JsonPrimitive("status-done"), source = PropertyValueSource.USER, updatedAt = FIXED_NOW),
                DOMAIN_ID to NotePropertyValue(
                    value = JsonArray(listOf(JsonPrimitive("dom-desktop"), JsonPrimitive("dom-sync"))),
                    source = PropertyValueSource.USER,
                    updatedAt = FIXED_NOW,
                ),
                CATEGORY_ID to NotePropertyValue(value = JsonPrimitive("cat-ui"), source = PropertyValueSource.USER, updatedAt = FIXED_NOW),
            ),
            blocks = listOf(
                Block(
                    id = BlockId("blk-h2-1"),
                    type = BlockTypes.HEADING,
                    orderKey = "a0",
                    content = HeadingBlockContent(level = 2, richText = RichText(listOf(InlineRun("一、核心交互与色彩规范")))),
                ),
                Block(
                    id = BlockId("blk-p-1"),
                    type = BlockTypes.PARAGRAPH,
                    orderKey = "a1",
                    content = RichTextBlockContent(
                        RichText(listOf(InlineRun("所有侧边导航、置顶操作栏、属性卡片与正文功能块共用同一套 1dp 细描边与扁平悬停状态机。"))),
                    ),
                ),
                Block(
                    id = BlockId("blk-quote-1"),
                    type = BlockTypes.QUOTE,
                    orderKey = "a2",
                    content = RichTextBlockContent(
                        RichText(listOf(InlineRun("好的界面不靠厚重阴影制造层次，而靠清晰的表面阶梯、紧凑节奏与克制高对比色建立秩序。"))),
                    ),
                ),
                Block(
                    id = calloutId,
                    type = BlockTypes.CALLOUT,
                    orderKey = "a3",
                    content = CalloutBlockContent(
                        tone = CalloutTones.TIP,
                        title = RichText(listOf(InlineRun("行内改色即选即持久化"))),
                    ),
                ),
                Block(
                    id = BlockId("blk-callout-child-1"),
                    type = BlockTypes.PARAGRAPH,
                    parentId = calloutId,
                    orderKey = "a0",
                    content = RichTextBlockContent(
                        RichText(listOf(InlineRun("点击任意标签或单选/多选下拉行尾色点即可弹出 10 色柔彩色板，修改立即写入加密工作区。"))),
                    ),
                ),
                Block(
                    id = BlockId("blk-code-1"),
                    type = BlockTypes.CODE,
                    orderKey = "a4",
                    content = CodeBlockContent(
                        language = "kotlin",
                        text = "val chipColors = resolveTagloomChipColors(option.colorToken)\nval nextColor = SemanticColorTokens.nextAutoColorToken(existing)",
                    ),
                ),
            ),
        )
        val saved = env.gateway.saveNote(objectId = null, note = note, expectedRevision = null)
        env.gateway.lock()
        saved.id
    }

    /**
     * 导出当前窗口及浮层的 Skia PNG 截图到独立验收报告目录，供人工逐张审阅。
     *
     * @param name 输出 PNG 文件名。
     */
    private fun ComposeUiTest.captureSnapshot(name: String) {
        val directory = Path.of("build", "reports", "ui-design-system")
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
     * 供测试注入浅色或深色主题的内存版外观偏好存储。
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
        /** 测试彩色笔记类型 ID。 */
        val PROJECT_TAG_ID = TagId("tag-ui-roadmap-doc")

        /** 测试日期属性 ID。 */
        val DATE_ID = PropertyId("prop-ui-date")

        /** 测试单选状态属性 ID。 */
        val STATUS_ID = PropertyId("prop-ui-status")

        /** 测试多选领域属性 ID。 */
        val DOMAIN_ID = PropertyId("prop-ui-domain")

        /** 测试级联分类属性 ID。 */
        val CATEGORY_ID = PropertyId("prop-ui-category")

        /** 脱敏固定时间戳。 */
        const val FIXED_NOW = "2026-09-30T10:00:00Z"

        /** 隔离中文日期时间环境。 */
        val TEST_SYSTEM = SystemDateTimeSettings("zh-CN", "Asia/Shanghai", "yyyy/M/d", "HH:mm")
    }
}
