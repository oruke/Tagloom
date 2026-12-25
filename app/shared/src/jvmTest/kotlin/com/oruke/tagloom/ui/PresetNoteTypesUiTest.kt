package com.oruke.tagloom.ui

import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.oruke.tagloom.App
import com.oruke.tagloom.core.model.HeadingBlockContent
import com.oruke.tagloom.core.workspace.BuiltinNoteTypePolicy
import com.oruke.tagloom.core.workspace.LinkNoteSchemas
import com.oruke.tagloom.core.workspace.MemoryNoteSchemas
import com.oruke.tagloom.core.workspace.PresetNoteTypeSchemas
import com.oruke.tagloom.core.workspace.WorkspaceDefaults
import com.oruke.tagloom.platform.DocumentExportRequest
import com.oruke.tagloom.platform.DocumentFileGateway
import com.oruke.tagloom.platform.ExportedTextFile
import com.oruke.tagloom.platform.ImportedTextFile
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
 * 端到端验收 7 个默认启用系统内置类型（含内置只扩不减锁定）、5 个按需推荐预置、
 * 翻新后的扁平紧凑类型编辑页、笔记侧栏置顶与跨会话同步、以及 Markdown / Schema JSON / 浏览器书签三类导入导出，
 * 并产出浅/深双主题真实渲染截图供逐张人工复核。
 */
@OptIn(ExperimentalTestApi::class)
class PresetNoteTypesUiTest {

    /**
     * 在真实加密工作区完整跑通 7 个内置类型、类型编辑器翻新、笔记置顶、三类导入导出与双主题截图验收。
     */
    @Test
    fun verifiesBuiltinTypesPinningExchangeAndOverhauledEditorDualTheme() {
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
                val fakeFiles = InMemoryExchangeFileGateway()

                runDesktopComposeUiTest(width = 1280, height = 860) {
                    setContent {
                        App(
                            capabilities = workspace.capabilities,
                            documentFileGateway = fakeFiles,
                            dateTimeEnvironment = dateEnv,
                            appearanceStore = lightStore,
                        )
                    }
                    waitUntil(timeoutMillis = 15_000) {
                        onAllNodesWithTag("supertag-navigation").fetchSemanticsNodes().isNotEmpty()
                    }

                    // 1. 打开「笔记类型」页：验证 7 个系统内置类型（含链接、记忆、任务、日记、灵感、人物）均已默认启用，
                    //    且「推荐预置类型」区仅展示剩余 5 个按需预置。
                    onNodeWithTag("supertag-navigation").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("supertag-library-item-${LinkNoteSchemas.TYPE_ID.value}").fetchSemanticsNodes().isNotEmpty() &&
                            onAllNodesWithTag("supertag-library-item-${MemoryNoteSchemas.TYPE_ID.value}").fetchSemanticsNodes().isNotEmpty() &&
                            onAllNodesWithTag("supertag-library-item-${PresetNoteTypeSchemas.TASK_TYPE_ID.value}").fetchSemanticsNodes().isNotEmpty() &&
                            onAllNodesWithTag("supertag-library-item-${PresetNoteTypeSchemas.DAILY_TYPE_ID.value}").fetchSemanticsNodes().isNotEmpty() &&
                            onAllNodesWithTag("supertag-preset-card-${PresetNoteTypeSchemas.PROJECT_TYPE_ID.value}").fetchSemanticsNodes().isNotEmpty() &&
                            onAllNodesWithTag("supertag-preset-card-${PresetNoteTypeSchemas.TASK_TYPE_ID.value}").fetchSemanticsNodes().isEmpty()
                    }
                    captureSnapshot("01-light-library-presets.png")

                    // 2. 展开内置「任务」类型菜单（验证新建/编辑/导出单个/禁删提示）并进入翻新后的类型编辑页。
                    onNodeWithTag("supertag-menu-${PresetNoteTypeSchemas.TASK_TYPE_ID.value}").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("supertag-menu-export-${PresetNoteTypeSchemas.TASK_TYPE_ID.value}")
                            .fetchSemanticsNodes().isNotEmpty()
                    }
                    captureSnapshot("01b-light-library-menu.png")
                    onNodeWithText("编辑").performClick()

                    // 3. 在翻新后的「任务」类型编辑器验证：内置提示横幅、紧凑身份卡、横向三联 AI 策略与核心属性「内置锁定」徽标。
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("supertag-builtin-notice").fetchSemanticsNodes().isNotEmpty() &&
                            onAllNodesWithTag("supertag-icon-tile").fetchSemanticsNodes().isNotEmpty() &&
                            onAllNodesWithTag("supertag-ai-policy-allow").fetchSemanticsNodes().isNotEmpty()
                    }
                    captureSnapshot("02a-light-builtin-editor-top.png")

                    onNodeWithTag("supertag-property-locked-${PresetNoteTypeSchemas.TASK_STATUS_PROPERTY_ID.value}")
                        .performScrollTo()
                        .assertIsDisplayed()
                    onNodeWithTag("supertag-property-header-${PresetNoteTypeSchemas.TASK_STATUS_PROPERTY_ID.value}")
                        .performClick()
                    onNodeWithTag("supertag-property-remove-${PresetNoteTypeSchemas.TASK_STATUS_PROPERTY_ID.value}")
                        .assertDoesNotExist()
                    onNodeWithTag("supertag-template-input").performScrollTo()
                    onNodeWithTag("supertag-template-input").performTextReplacement(
                        "## 目标与验收\n\n- [ ] 拆解关键执行步骤\n\n## 复盘总结",
                    )
                    waitForIdle()
                    captureSnapshot("02b-light-builtin-editor-props.png")
                    onNodeWithTag("supertag-save").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("supertag-library-search").fetchSemanticsNodes().isNotEmpty()
                    }

                    // 4. 在类型库执行 Schema JSON 导出全部 + 导入预览弹窗导入一份自定义类型。
                    onNodeWithTag("supertag-exchange-menu").performClick()
                    onNodeWithTag("supertag-export-all-schema").performClick()
                    waitUntil(timeoutMillis = 10_000) { fakeFiles.savedTextFiles.containsKey("tagloom-note-types.json") }
                    fakeFiles.nextPickedFiles = listOf(
                        ImportedTextFile(
                            fileName = "custom-schema.json",
                            content = """
                                {
                                  "format": "tagloom-schema-bundle",
                                  "schemaVersion": 1,
                                  "exportedAt": "2026-12-24T10:00:00Z",
                                  "tags": [
                                    {
                                      "id": "tag-imported-okr",
                                      "name": "OKR 目标",
                                      "parentTagIds": ["default-note-tag"],
                                      "iconKey": "flag",
                                      "colorToken": "purple",
                                      "propertyBindings": []
                                    }
                                  ],
                                  "properties": []
                                }
                            """.trimIndent(),
                        ),
                    )
                    onNodeWithTag("supertag-exchange-menu").performClick()
                    onNodeWithTag("supertag-import-schema").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("schema-import-dialog").fetchSemanticsNodes().isNotEmpty()
                    }
                    onNodeWithTag("schema-import-confirm").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("supertag-library-item-tag-imported-okr").fetchSemanticsNodes().isNotEmpty()
                    }

                    // 5. 新建一篇「日记」笔记并在顶栏一键置顶 -> 验证侧栏出现独立「置顶」分区并导出浅色截图。
                    onNodeWithTag("sidebar-new-note").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("supertag-picker-item-${PresetNoteTypeSchemas.DAILY_TYPE_ID.value}")
                            .fetchSemanticsNodes().isNotEmpty()
                    }
                    onNodeWithTag("supertag-picker-item-${PresetNoteTypeSchemas.DAILY_TYPE_ID.value}").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithText("今日计划").fetchSemanticsNodes().isNotEmpty() &&
                            onAllNodesWithTag("editor-pin-toggle").fetchSemanticsNodes().isNotEmpty()
                    }
                    onNodeWithTag("editor-pin-toggle").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("sidebar-pinned-section").fetchSemanticsNodes().isNotEmpty()
                    }
                    waitUntil(timeoutMillis = 15_000) {
                        onAllNodesWithText("已保存").fetchSemanticsNodes().isNotEmpty()
                    }
                    captureSnapshot("03-light-pinned-daily.png")

                    // 6. 打开「全部笔记」验证 Markdown 导入（含 Frontmatter）与批量导出 ZIP。
                    onNodeWithTag("all-notes-navigation").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("all-notes-exchange-menu").fetchSemanticsNodes().isNotEmpty()
                    }
                    fakeFiles.nextPickedFiles = listOf(
                        ImportedTextFile(
                            fileName = "architecture.md",
                            content = "---\ntitle: 架构基线\ntype: 任务\npinned: true\n---\n\n## 核心目标\n\n保持加密快照为唯一权威来源。\n",
                        ),
                    )
                    onNodeWithTag("all-notes-exchange-menu").performClick()
                    onNodeWithTag("all-notes-import-md").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithText("架构基线").fetchSemanticsNodes().isNotEmpty()
                    }
                    onNodeWithTag("all-notes-exchange-menu").performClick()
                    onNodeWithTag("all-notes-export-md-zip").performClick()
                    waitUntil(timeoutMillis = 10_000) { fakeFiles.savedZipFiles.containsKey("tagloom-notes.zip") }
                    captureSnapshot("04-light-all-notes-exchange.png")

                    // 7. 打开「链接」页导入标准浏览器书签 HTML，验证嵌套分组与链接落盘，并导出浅色截图。
                    onNodeWithTag("link-navigation").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("link-exchange-menu").fetchSemanticsNodes().isNotEmpty()
                    }
                    fakeFiles.nextPickedFiles = listOf(
                        ImportedTextFile(
                            fileName = "bookmarks.html",
                            content = """
                                <!DOCTYPE NETSCAPE-Bookmark-file-1>
                                <DL><p>
                                    <DT><H3>研发工具</H3>
                                    <DL><p>
                                        <DT><H3>Kotlin</H3>
                                        <DL><p>
                                            <DT><A HREF="https://kotlinlang.org/docs/">Kotlin 官方手册</A>
                                            <DD>多平台与协程文档
                                        </DL><p>
                                    </DL><p>
                                </DL><p>
                            """.trimIndent(),
                        ),
                    )
                    onNodeWithTag("link-exchange-menu").performClick()
                    onNodeWithTag("link-import-bookmarks").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithText("Kotlin 官方手册").fetchSemanticsNodes().isNotEmpty()
                    }
                    onNodeWithTag("link-exchange-menu").performClick()
                    onNodeWithTag("link-export-bookmarks-html").performClick()
                    waitUntil(timeoutMillis = 10_000) { fakeFiles.savedTextFiles.containsKey("tagloom-bookmarks.html") }
                    captureSnapshot("07-light-link-library-bookmarks.png")
                }

                // 锁定并重开真实加密工作区，逐项核对 7 个内置类型、导入的自定义类型、置顶状态、Markdown 导入与书签导入全部持久化。
                runBlocking {
                    workspace.gateway.lock()
                    val unlocked = workspace.gateway.openRecentWorkspace()
                    val tagIds = unlocked.tagDefinitions.mapTo(hashSetOf()) { it.definition.id }
                    assertTrue(BuiltinNoteTypePolicy.BUILTIN_TAG_IDS.all { it in tagIds })
                    assertTrue(unlocked.tagDefinitions.any { it.definition.name == "OKR 目标" })
                    val taskTag = unlocked.tagDefinitions.single { it.definition.id == PresetNoteTypeSchemas.TASK_TYPE_ID }.definition
                    assertTrue(
                        taskTag.templateBlocks.any { (it.content as? HeadingBlockContent)?.richText?.plainText == "复盘总结" },
                    )
                    val dailyNote = unlocked.notes.single { PresetNoteTypeSchemas.DAILY_TYPE_ID in it.note.directTagIds }.note
                    assertEquals("2026-09-30", dailyNote.title)
                    assertTrue(dailyNote.pinned)
                    assertEquals(
                        JsonPrimitive("2026-09-30"),
                        dailyNote.propertyValues[WorkspaceDefaults.DEFAULT_DATE_PROPERTY_ID]?.value,
                    )
                    val mdNote = unlocked.notes.single { it.note.title == "架构基线" }.note
                    assertTrue(mdNote.pinned)
                    assertTrue(PresetNoteTypeSchemas.TASK_TYPE_ID in mdNote.directTagIds)
                    assertTrue(unlocked.notes.any { it.note.title == "Kotlin 官方手册" })
                    assertTrue(fakeFiles.savedZipFiles["tagloom-notes.zip"]?.isNotEmpty() == true)
                    assertTrue(fakeFiles.savedTextFiles["tagloom-bookmarks.html"]?.contains("https://kotlinlang.org/docs/") == true)
                    workspace.gateway.lock()
                }

                // 8. 深色模式打开同一工作区，导出类型库（含侧栏置顶分区）、翻新后类型编辑页与链接库深色截图。
                val darkStore = InMemoryAppearanceStore(AppearancePreferences(themeMode = ThemeMode.DARK))
                runDesktopComposeUiTest(width = 1280, height = 860) {
                    setContent {
                        App(
                            capabilities = workspace.capabilities,
                            documentFileGateway = fakeFiles,
                            dateTimeEnvironment = dateEnv,
                            appearanceStore = darkStore,
                        )
                    }
                    waitUntil(timeoutMillis = 15_000) {
                        onAllNodesWithTag("sidebar-pinned-section").fetchSemanticsNodes().isNotEmpty() &&
                            onAllNodesWithTag("supertag-navigation").fetchSemanticsNodes().isNotEmpty()
                    }
                    onNodeWithTag("supertag-navigation").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("supertag-library-item-${LinkNoteSchemas.TYPE_ID.value}")
                            .fetchSemanticsNodes().isNotEmpty()
                    }
                    captureSnapshot("05-dark-library-presets.png")

                    onNodeWithTag("supertag-library-item-${PresetNoteTypeSchemas.TASK_TYPE_ID.value}").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("supertag-builtin-notice").fetchSemanticsNodes().isNotEmpty()
                    }
                    captureSnapshot("06-dark-builtin-editor-top.png")

                    onNodeWithContentDescription("返回笔记类型").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithTag("supertag-library-search").fetchSemanticsNodes().isNotEmpty()
                    }
                    onNodeWithTag("link-navigation").performClick()
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithText("Kotlin 官方手册").fetchSemanticsNodes().isNotEmpty()
                    }
                    captureSnapshot("08-dark-link-library-bookmarks.png")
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

    /** 供端到端 UI 测试注入的无弹窗内存导入导出文件网关。 */
    private class InMemoryExchangeFileGateway : DocumentFileGateway {
        /** 下一次选择器返回的文本文件列表。 */
        var nextPickedFiles: List<ImportedTextFile> = emptyList()

        /** 已保存的单文本文件映射。 */
        val savedTextFiles: MutableMap<String, String> = linkedMapOf()

        /** 已保存的批量 ZIP 文本清单映射。 */
        val savedZipFiles: MutableMap<String, List<ExportedTextFile>> = linkedMapOf()

        override suspend fun exportDocument(request: DocumentExportRequest): Boolean = true

        override suspend fun pickTextFiles(
            title: String,
            extensions: List<String>,
            allowMultiple: Boolean,
        ): List<ImportedTextFile> = nextPickedFiles

        override suspend fun saveTextFile(
            suggestedFileName: String,
            content: String,
            extension: String,
        ): Boolean {
            savedTextFiles[suggestedFileName] = content
            return true
        }

        override suspend fun saveTextFilesZip(
            suggestedFileName: String,
            files: List<ExportedTextFile>,
        ): Boolean {
            savedZipFiles[suggestedFileName] = files
            return true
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
