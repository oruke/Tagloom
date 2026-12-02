package com.oruke.tagloom.ui

import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.oruke.tagloom.App
import com.oruke.tagloom.core.ai.*
import com.oruke.tagloom.core.model.Block
import com.oruke.tagloom.core.model.BlockId
import com.oruke.tagloom.core.model.BlockTypes
import com.oruke.tagloom.core.model.InlineRun
import com.oruke.tagloom.core.model.Note
import com.oruke.tagloom.core.model.RichText
import com.oruke.tagloom.core.model.RichTextBlockContent
import com.oruke.tagloom.core.crypto.Argon2idParameters
import com.oruke.tagloom.filesystem.jvm.crypto.LibsodiumCryptoProvider
import com.oruke.tagloom.platform.WorkspaceConnectionSaveDraft
import com.oruke.tagloom.workspace.DesktopWorkspaceAccessStore
import com.oruke.tagloom.workspace.DesktopWorkspaceGateway
import com.oruke.tagloom.workspace.DesktopWorkspaceLocalAccessService
import com.oruke.tagloom.workspace.DesktopWorkspaceManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 验证 GFM 流式 Markdown 解析器、发送即乐观上屏、主线程真流式实时过程时间线、
 * 书库/联网三图标分离以及网页外链胶囊的完整生产 App 端到端闭环。
 */
@OptIn(ExperimentalTestApi::class)
class AgentMarkdownAndRealtimeUiFlowTest {
    /** 验证完整 GFM 块级与行内语法解析及流式未闭合代码块容错。 */
    @Test
    fun parsesCompleteGfmBlocksInlineTokensAndStreamingUnclosedCodeFence() {
        val sample = """
            ## 连接步骤 [1]

            请先执行 `rclone config`，然后参考 [Rclone 官方文档](https://rclone.org/drive/)。

            > 注意：**不要**泄露 `client_secret` 哦。

            - [x] 安装 rclone
            - [ ] 绑定 **Google Drive**

            | 参数 | 作用 |
            | --- | ---: |
            | `remote` | 网盘名称 |

            ---

            ```bash
            rclone config
            rclone ls gdrive:
        """.trimIndent()

        val blocks = AgentMarkdownParser.parseBlocks(sample)
        assertTrue(blocks.any { it is AgentMarkdownBlock.Heading && it.level == 2 })
        assertTrue(blocks.any { it is AgentMarkdownBlock.BlockQuote })
        assertTrue(blocks.any { it is AgentMarkdownBlock.ListBlock && it.items.size == 2 && it.items[0].checked == true })
        assertTrue(blocks.any { it is AgentMarkdownBlock.Table && it.headers == listOf("参数", "作用") && it.rows.size == 1 })
        assertTrue(blocks.any { it is AgentMarkdownBlock.HorizontalRule })
        val codeBlock = blocks.filterIsInstance<AgentMarkdownBlock.CodeBlock>().single()
        assertEquals("bash", codeBlock.language)
        assertEquals(false, codeBlock.closed, "流式未闭合围栏应平稳解析为进行中代码块")
        assertTrue(codeBlock.code.contains("rclone config"))

        val inlineParts = AgentMarkdownParser.parseInline("执行 `rclone config` 并查看 [文档](https://rclone.org/drive/) 与 **粗体**")
        assertTrue(inlineParts.any { it is MarkdownInlinePart.InlineCode && it.code == "rclone config" })
        assertTrue(inlineParts.any { it is MarkdownInlinePart.Link && it.url == "https://rclone.org/drive/" })
        assertTrue(inlineParts.any { it is MarkdownInlinePart.Bold && it.text == "粗体" })
    }

    /**
     * 从生产 App 根节点完整驱动：点亮 🌐 联网开关 → 发送提问 → 验证 0ms 乐观用户消息上屏与连接态反馈 →
     * 放行思考与真实联网工具步骤 → 放行流式 GFM Markdown 回复 → 校验代码块卡片、外链胶囊与自动折叠轨迹。
     */
    @Test
    fun showsImmediateOptimisticUserMessageLiveTimelineAndRenderedMarkdownThroughProductionApp() {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        val allowStep1 = CompletableDeferred<Unit>()
        val allowStep2 = CompletableDeferred<Unit>()
        val streamPort = GatedMarkdownAndWebStreamPort(allowStep1, allowStep2)
        val webPort = object : AiWebSearchPort {
            override suspend fun search(request: AiWebSearchRequest): AiWebSearchResponse = AiWebSearchResponse(
                provider = request.provider,
                query = request.query,
                items = listOf(
                    AiWebSearchResultItem(
                        url = "https://rclone.org/drive/",
                        title = "Google drive - Rclone",
                        domain = "rclone.org",
                        snippet = "Run rclone config to connect Google Drive.",
                    ),
                ),
            )

            override suspend fun fetchPage(url: String, maxCharacters: Int): AiWebPageFetchResult =
                AiWebPageFetchResult(url, "Google drive", "rclone.org", "Guide", false)
        }

        try {
            WorkspaceSettingsTestEnvironment().use { env ->
                val crypto = LibsodiumCryptoProvider()
                val fastKdf: (ByteArray) -> Argon2idParameters = { salt ->
                    Argon2idParameters(salt = salt, memoryKiB = 8, iterations = 1, parallelism = 1)
                }
                val streamManager = DesktopWorkspaceManager(cryptoProvider = crypto, argon2idFactory = fastKdf)
                val streamAccessStore = DesktopWorkspaceAccessStore(
                    registryFile = env.root.resolve("registry-stream.json"),
                    cryptoProvider = crypto,
                    argon2idFactory = fastKdf,
                )
                val streamRoot = Files.createDirectory(env.root.resolve("ws-stream"))
                val customGateway = DesktopWorkspaceGateway(
                    manager = streamManager,
                    localAccessService = DesktopWorkspaceLocalAccessService(streamAccessStore),
                    documents = object : com.oruke.tagloom.workspace.WorkspaceDocumentAccess {
                        override suspend fun creationDirectory(): Path = streamRoot
                        override suspend fun recoveryDirectory(): Path = streamRoot
                        override suspend fun exportBackup(writeArchive: suspend (Path) -> Unit): Boolean = false
                        override suspend fun <T> importBackup(restore: suspend (Path, Path) -> T): T? = null
                    },
                    recoveryAccessDirectory = env.root.resolve("recovery-stream"),
                    agentStreamPort = streamPort,
                    agentWebSearchPort = webPort,
                )
                runBlocking {
                    checkNotNull(customGateway.prepareCreation(null))
                    customGateway.confirmCreation()
                    customGateway.saveNote(
                        null,
                        Note(
                            title = "Rclone 进阶使用教程",
                            directTagIds = emptyList(),
                            blocks = listOf(
                                Block(
                                    id = BlockId("b-rclone"),
                                    type = BlockTypes.PARAGRAPH,
                                    orderKey = "0001",
                                    content = RichTextBlockContent(RichText(listOf(InlineRun("rclone config 进入交互式配置界面")))),
                                ),
                            ),
                        ),
                    )
                    val snap = customGateway.agentConfig.saveConnection(
                        WorkspaceConnectionSaveDraft(
                            name = "Local Stream",
                            baseUrl = "http://127.0.0.1:18080/v1",
                            protocol = AiProtocolKind.OPENAI_RESPONSES,
                            authMode = AiAuthMode.NONE,
                        ),
                    )
                    val connId = snap.config.connections.single().connectionId
                    customGateway.agentConfig.saveModel(
                        AiModelConfig(
                            connectionId = connId,
                            modelId = "gpt-5.1-codex",
                            displayName = "gpt-5.1-codex",
                            toolsState = AiModelToolsState.VERIFIED,
                            supportedThinkingEfforts = listOf(AiThinkingEffort.MEDIUM),
                        ),
                    )
                    customGateway.lock()
                }

                val capabilities = env.capabilities.copy(workspace = customGateway)
                try {
                    runDesktopComposeUiTest(width = 1280, height = 840) {
                        setContent { App(capabilities = capabilities) }
                        waitUntil(timeoutMillis = 15_000) {
                            onAllNodesWithText("Rclone 进阶使用教程").fetchSemanticsNodes().isNotEmpty()
                        }
                        // 进入全屏新会话
                        onNode(hasText("新会话", substring = true) and hasClickAction()).performClick()
                        waitUntil(timeoutMillis = 15_000) {
                            onAllNodesWithTag("agent-composer-web-search-button").fetchSemanticsNodes().isNotEmpty()
                        }
                        // 1. 校验书库与联网两枚独立按钮均可操作，点亮 🌐 联网搜索
                        onNodeWithTag("agent-composer-scope-button").assertIsDisplayed()
                        onNodeWithTag("agent-composer-web-search-button").performClick()

                        // 2. 输入并发送，在模型尚未吐出首字前，验证用户提问立刻乐观上屏且出现实时连接状态
                        val promptText = "rclone 如何连接 Google Drive？"
                        onNodeWithTag("agent-composer-input").performTextReplacement(promptText)
                        onNodeWithTag("agent-composer-send-button").performClick()

                        waitUntil(timeoutMillis = 10_000) {
                            onAllNodesWithText(promptText).fetchSemanticsNodes().isNotEmpty() &&
                                onAllNodesWithText("正在连接模型…").fetchSemanticsNodes().isNotEmpty()
                        }

                        // 3. 放行思考与联网搜索阶段，验证执行中时间线自动展开并展示思考过程与搜索步骤
                        allowStep1.complete(Unit)
                        waitUntil(timeoutMillis = 10_000) {
                            onAllNodesWithText("先联网核对最新 rclone Google Drive 配置步骤", substring = true)
                                .fetchSemanticsNodes().isNotEmpty()
                        }
                        saveScreenshot("agent-live-streaming-desktop.png")

                        // 4. 放行最终 GFM Markdown 流式正文并收尾
                        allowStep2.complete(Unit)
                        waitUntil(timeoutMillis = 15_000) {
                            onAllNodesWithText("rclone.org").fetchSemanticsNodes().isNotEmpty() &&
                                onAllNodesWithText("复制").fetchSemanticsNodes().isNotEmpty()
                        }
                        // 确认原始围栏标记已被渲染为带语言标题与复制按钮的代码块卡片，不再裸露 ```bash
                        assertTrue(onAllNodesWithText("```bash", substring = true).fetchSemanticsNodes().isEmpty())
                        onNodeWithText("rclone ls gdrive:", substring = true).assertIsDisplayed()
                        onNodeWithText("初始化").assertIsDisplayed()
                        onNodeWithText("rclone.org").assertIsDisplayed()
                        saveScreenshot("agent-markdown-web-desktop.png")
                    }
                } finally {
                    runBlocking { customGateway.lock() }
                }
            }
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    /**
     * 保存实机渲染截图到构建报告目录供人工检查。
     *
     * @param filename 输出截图文件名。
     */
    private fun ComposeUiTest.saveScreenshot(filename: String) {
        val directory = Path.of("build", "reports", "agent-markdown-ui")
        Files.createDirectories(directory)
        Image.makeFromBitmap(onAllNodes(isRoot())[0].captureToImage().asSkiaBitmap()).use { image ->
            image.encodeToData(EncodedImageFormat.PNG)!!.use { encoded ->
                Files.write(directory.resolve(filename), encoded.bytes)
            }
        }
    }
}

/**
 * 门控式流式测试端口，用于确定性验证「发送瞬间 → 思考与联网执行中 → GFM Markdown 渲染完毕」三阶段真实界面行为。
 */
private class GatedMarkdownAndWebStreamPort(
    /** 放行首轮思考与联网工具调用的门控信号。 */
    private val allowStep1: CompletableDeferred<Unit>,
    /** 放行第二轮流式 Markdown 正文输出的门控信号。 */
    private val allowStep2: CompletableDeferred<Unit>,
) : AiStreamPort {
    private var step = 0

    override fun stream(request: AiStreamRequest): Flow<AiStreamEvent> = flow {
        step += 1
        if (step == 1) {
            allowStep1.await()
            emit(AiStreamEvent.ThinkingDelta("先联网核对最新 rclone Google Drive 配置步骤"))
            emit(AiStreamEvent.ToolCallStarted(0, "call_web_ui_1", AgentWebToolCatalog.TOOL_WEB_SEARCH))
            emit(
                AiStreamEvent.ToolCallReady(
                    AiToolCall("call_web_ui_1", AgentWebToolCatalog.TOOL_WEB_SEARCH, """{"query":"rclone google drive"}"""),
                ),
            )
            emit(AiStreamEvent.Completed(AiTokenUsage(uncachedInputTokens = 120, outputTokens = 25), AiFinishReason.TOOL_CALLS))
        } else {
            allowStep2.await()
            emit(AiStreamEvent.TextDelta("## 连接 Google Drive 步骤\n\n"))
            emit(AiStreamEvent.TextDelta("运行 `rclone config` 后选择 **Google Drive**，然后执行：\n\n"))
            emit(AiStreamEvent.TextDelta("```bash\nrclone config\nrclone ls gdrive:\n```\n\n"))
            emit(AiStreamEvent.TextDelta("| 步骤 | 命令 |\n| --- | --- |\n| 初始化 | `rclone config` |\n"))
            emit(AiStreamEvent.Completed(AiTokenUsage(uncachedInputTokens = 200, outputTokens = 60), AiFinishReason.STOP))
        }
    }

    override suspend fun testConnection(connection: AiProviderConnection, resolvedApiKey: String?) =
        AiConnectionTestResult(true, 5, 1)

    override suspend fun listModels(connection: AiProviderConnection, resolvedApiKey: String?) = emptyList<AiRemoteModelInfo>()

    override suspend fun probeToolCalling(connection: AiProviderConnection, resolvedApiKey: String?, modelId: String) =
        AiToolProbeResult(true, "ok")
}
