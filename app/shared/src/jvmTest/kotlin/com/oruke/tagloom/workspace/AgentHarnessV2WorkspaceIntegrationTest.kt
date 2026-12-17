package com.oruke.tagloom.workspace

import com.oruke.tagloom.core.ai.AgentContextRef
import com.oruke.tagloom.core.ai.AgentContextRefKind
import com.oruke.tagloom.core.ai.AgentWriteMode
import com.oruke.tagloom.core.ai.AiAuthMode
import com.oruke.tagloom.core.ai.AiModelConfig
import com.oruke.tagloom.core.ai.AiModelToolsState
import com.oruke.tagloom.core.ai.AiProtocolKind
import com.oruke.tagloom.core.ai.AiRetrievalScope
import com.oruke.tagloom.core.ai.AiThinkingEffort
import com.oruke.tagloom.core.model.AiAccessPolicy
import com.oruke.tagloom.core.model.Block
import com.oruke.tagloom.core.model.BlockId
import com.oruke.tagloom.core.model.BlockTypes
import com.oruke.tagloom.core.model.HeadingBlockContent
import com.oruke.tagloom.core.model.InlineRun
import com.oruke.tagloom.core.model.Note
import com.oruke.tagloom.core.model.RichText
import com.oruke.tagloom.core.model.RichTextBlockContent
import com.oruke.tagloom.core.workspace.WorkspaceDefaults
import com.oruke.tagloom.platform.WorkspaceConnectionSaveDraft
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 在真实加密工作区与本机回环 HTTP SSE 端点上端到端验证 ADR-019 Agent Harness v2 完整闭环：
 * 1. 超长 65 段笔记的轻量提示、`get_note_outline`、`search_in_note` 与紧凑分页 `get_note(offset, limit)` 零裁剪完整阅读及 `LOCKED` 隔离；
 * 2. `AUTO_APPLY` 普通笔记原子直写 + 单步一键撤销还原权威快照；
 * 3. `titleModelId` 异步模型标题生成、零 `lastMessageAt` 变动及用户手动重命名防覆盖。
 */
class AgentHarnessV2WorkspaceIntegrationTest {
    /** 验证 65 段长文渐进精读、选区引用发送即清空、`AUTO_APPLY` 直写与一键撤销以及专用轻量标题模型。 */
    @Test
    fun verifiesCompactLongNoteReadingAutoApplyUndoAndAsyncModelTitle() =
        HarnessV2MockSseServer().use { mockAi ->
            ServerRecoveryTestEnvironment().use { env ->
                runBlocking {
                    val peer = env.device("harness-v2-e2e")
                    requireNotNull(peer.gateway.prepareCreation(null))
                    peer.gateway.confirmCreation()

                    // 配置主模型与标题生成专用轻量模型
                    val cfg = peer.gateway.agentConfig
                    cfg.saveConnection(
                        WorkspaceConnectionSaveDraft(
                            connectionId = "conn-v2",
                            name = "Local Mock V2",
                            baseUrl = mockAi.baseUrl,
                            protocol = AiProtocolKind.OPENAI_CHAT_COMPLETIONS,
                            authMode = AiAuthMode.NONE,
                        ),
                    )
                    val mainModel = AiModelConfig(
                        connectionId = "conn-v2",
                        modelId = "main-coder",
                        displayName = "Main Coder",
                        contextWindowTokens = 128_000,
                        toolsState = AiModelToolsState.VERIFIED,
                        enabled = true,
                    )
                    val lightTitleModel = AiModelConfig(
                        connectionId = "conn-v2",
                        modelId = "mini-title",
                        displayName = "Mini Title",
                        contextWindowTokens = 32_000,
                        toolsState = AiModelToolsState.VERIFIED,
                        enabled = true,
                    )
                    cfg.saveModel(mainModel)
                    cfg.saveModel(lightTitleModel)
                    val loadedCfg = cfg.load().config
                    cfg.savePreferences(
                        loadedCfg.preferences.copy(
                            defaultModelId = mainModel.id,
                            titleModelId = lightTitleModel.id,
                            defaultScope = AiRetrievalScope.ALL_NOTES,
                        ),
                    )

                    // 1. 写入一篇 65 段长笔记（包含第 64 段目标锚点）和一篇 LOCKED 机密笔记
                    val longBlocks = buildList {
                        add(
                            Block(
                                id = BlockId("blk-h1"),
                                type = BlockTypes.HEADING,
                                orderKey = "a000",
                                content = HeadingBlockContent(1, RichText(listOf(InlineRun("Rclone 进阶配置")))),
                            ),
                        )
                        for (i in 2..63) {
                            add(
                                Block(
                                    id = BlockId("blk-p-$i"),
                                    type = BlockTypes.PARAGRAPH,
                                    orderKey = "a" + i.toString().padStart(3, '0'),
                                    content = RichTextBlockContent(RichText(listOf(InlineRun("第 $i 段常规命令参数说明，用于验证超越旧 32 段上限。")))),
                                ),
                            )
                        }
                        add(
                            Block(
                                id = BlockId("blk-tail-64"),
                                type = BlockTypes.PARAGRAPH,
                                orderKey = "a064",
                                content = RichTextBlockContent(RichText(listOf(InlineRun("尾段关键词：rclone move --delete-empty-src-dirs 旧版本说明")))),
                            ),
                        )
                        add(
                            Block(
                                id = BlockId("blk-tail-65"),
                                type = BlockTypes.PARAGRAPH,
                                orderKey = "a065",
                                content = RichTextBlockContent(RichText(listOf(InlineRun("第 65 段收尾总结。")))),
                            ),
                        )
                    }
                    val longNote = peer.gateway.saveNote(
                        null,
                        Note(
                            title = "Rclone 进阶教程",
                            directTagIds = listOf(WorkspaceDefaults.DEFAULT_NOTE_TAG_ID),
                            blocks = longBlocks,
                        ),
                    )
                    val lockedNote = peer.gateway.saveNote(
                        null,
                        Note(
                            title = "绝密主密码备忘",
                            directTagIds = listOf(WorkspaceDefaults.DEFAULT_NOTE_TAG_ID),
                            aiAccessPolicy = AiAccessPolicy.LOCKED,
                            blocks = listOf(
                                Block(
                                    id = BlockId("blk-lock-1"),
                                    type = BlockTypes.PARAGRAPH,
                                    orderKey = "a",
                                    content = RichTextBlockContent(RichText(listOf(InlineRun("SECRET_TOP_LEVEL_TOKEN")))),
                                ),
                            ),
                        ),
                    )

                    val harness = requireNotNull(peer.gateway.agentHarness)
                    val thread = harness.createThread(
                        incognito = false,
                        selectedModelId = mainModel.id,
                        retrievalScope = AiRetrievalScope.ALL_NOTES,
                        writeMode = AgentWriteMode.AUTO_APPLY,
                    )

                    // 2. 编排多步自主调用：大纲 -> 禁读拦截验证 -> 单篇精搜 -> 分页读取尾页 -> 自动直写尾段 -> 收尾回答
                    mockAi.planMainTurn(
                        longNoteId = longNote.id.value,
                        longNoteRev = requireNotNull(longNote.revision).externalText(),
                        lockedNoteId = lockedNote.id.value,
                    )
                    val selectionRef = AgentContextRef(
                        id = "blocks:${longNote.id.value}:sel",
                        kind = AgentContextRefKind.BLOCKS,
                        noteId = longNote.id,
                        blockIds = listOf(BlockId("blk-tail-64")),
                        label = "Rclone 进阶教程 · 划选片段",
                        quotedText = "rclone move --delete-empty-src-dirs",
                    )

                    val turn1 = harness.runTurn(
                        threadId = thread.id,
                        userPrompt = "帮我查一下尾段并直接更新成新版说明",
                        contextRefs = listOf(selectionRef),
                        selectedModelId = mainModel.id,
                        thinkingEffort = AiThinkingEffort.OFF,
                        retrievalScope = AiRetrievalScope.ALL_NOTES,
                        activeNoteId = longNote.id,
                        writeMode = AgentWriteMode.AUTO_APPLY,
                    )

                    // 验证：无 32 段硬裁剪横幅、发送后作曲框引用已自动清空、用户消息保留精确划选文本
                    assertNull(turn1.output.assistantMessage.guardrailNotice)
                    assertTrue(turn1.entry.thread.activeContextRefs.isEmpty())
                    assertEquals("rclone move --delete-empty-src-dirs", turn1.output.userMessage.contextRefs.single().quotedText)
                    // 验证：工具真实返回了第 64 段紧凑 Markdown 锚点，且 LOCKED 笔记被门禁拦截未泄露任何密文
                    assertTrue(mockAi.observedToolPayloads.any { it.contains("[#64 blockId=blk-tail-64]") })
                    assertTrue(mockAi.observedToolPayloads.any { it.contains("ai_access_policy_locked") })
                    assertFalse(mockAi.observedToolPayloads.any { it.contains("SECRET_TOP_LEVEL_TOKEN") })

                    // 验证：AUTO_APPLY 已直接落盘修改第 64 段并登记可撤销记录
                    assertEquals(1, turn1.output.autoAppliedChanges.size)
                    val appliedChange = turn1.output.autoAppliedChanges.single()
                    assertFalse(appliedChange.undone)
                    val noteAfterAutoApply = requireNotNull(peer.gateway.reload()).notes.single { it.id == longNote.id }
                    val updatedTailText = noteAfterAutoApply.note.blocks
                        .single { it.id == BlockId("blk-tail-64") }
                        .content.let { (it as RichTextBlockContent).richText.plainText }
                    assertTrue(updatedTailText.contains("新版说明：自动删除空源目录"))

                    // 3. 验证单步一键撤销：精确恢复修改前正文，标记 undone=true，且不改动 lastMessageAt
                    val lastMessageAtBeforeUndo = turn1.entry.thread.lastMessageAt
                    val afterUndoEntry = harness.undoAutoAppliedChange(thread.id, appliedChange.id)
                    assertEquals(lastMessageAtBeforeUndo, afterUndoEntry.thread.lastMessageAt)
                    assertTrue(afterUndoEntry.thread.autoAppliedChanges.single().undone)
                    val noteAfterUndo = requireNotNull(peer.gateway.reload()).notes.single { it.id == longNote.id }
                    val restoredTailText = noteAfterUndo.note.blocks
                        .single { it.id == BlockId("blk-tail-64") }
                        .content.let { (it as RichTextBlockContent).richText.plainText }
                    assertEquals("尾段关键词：rclone move --delete-empty-src-dirs 旧版本说明", restoredTailText)

                    // 4. 验证异步标题生成路由至专用轻量模型 `mini-title`，且零修改 `lastMessageAt`
                    assertTrue(turn1.output.shouldGenerateTitle)
                    val titledEntry = harness.generateThreadTitle(
                        threadId = thread.id,
                        expectedCurrentTitle = turn1.entry.thread.title,
                    )
                    assertEquals("Rclone 尾段参数更新", titledEntry.thread.title)
                    assertEquals("mini-title", mockAi.lastTitleRequestModelId)
                    assertEquals(lastMessageAtBeforeUndo, titledEntry.thread.lastMessageAt)

                    // 5. 验证用户手动重命名后，滞后的异步标题调用绝不会覆盖自定义标题
                    val manuallyRenamed = harness.updateThreadState(threadId = thread.id, title = "我手动改的标题")
                    val afterStaleTitleCall = harness.generateThreadTitle(
                        threadId = thread.id,
                        expectedCurrentTitle = turn1.entry.thread.title,
                    )
                    assertEquals("我手动改的标题", manuallyRenamed.thread.title)
                    assertEquals("我手动改的标题", afterStaleTitleCall.thread.title)
                }
            }
        }

    /**
     * 验证 `CITED_ONLY` 模式下：
     * 1. `get_note(limit=200)` 不再被列表工具的 `1..50` 提前拦成 `invalid_arguments`；
     * 2. 伴随栏当前打开的非锁定笔记（含 `REFERENCE_ONLY`）无需重复 `@` 即可读取大纲、分页读正文、列目录并生成改写提案；
     * 3. 历史轮次曾显式 `@` 挂载过的非锁定笔记在后续追问中延续可读；
     * 4. `LOCKED` 笔记即便作为当前打开笔记传入 `activeNoteId` 也必须 100% 严格拦截，绝不泄露内容。
     */
    @Test
    fun allowsCompanionActiveNoteAndHighGetNoteLimitInCitedOnlyWhileBlockingLocked() =
        HarnessV2MockSseServer().use { mockAi ->
            ServerRecoveryTestEnvironment().use { env ->
                runBlocking {
                    val peer = env.device("harness-cited-active")
                    checkNotNull(peer.gateway.prepareCreation(null))
                    peer.gateway.confirmCreation()

                    val cfg = peer.gateway.agentConfig
                    cfg.saveConnection(
                        WorkspaceConnectionSaveDraft(
                            connectionId = "conn-cited",
                            name = "Local Cited Mock",
                            baseUrl = mockAi.baseUrl,
                            protocol = AiProtocolKind.OPENAI_CHAT_COMPLETIONS,
                            authMode = AiAuthMode.NONE,
                        ),
                    )
                    val model = AiModelConfig(
                        connectionId = "conn-cited",
                        modelId = "mock-cited",
                        displayName = "Mock Cited",
                        contextWindowTokens = 64_000,
                        toolsState = AiModelToolsState.VERIFIED,
                        enabled = true,
                    )
                    cfg.saveModel(model)

                    val refOnlyNote = peer.gateway.saveNote(
                        null,
                        Note(
                            title = "Rclone 进阶教程（仅引用策略）",
                            directTagIds = listOf(WorkspaceDefaults.DEFAULT_NOTE_TAG_ID),
                            aiAccessPolicy = AiAccessPolicy.REFERENCE_ONLY,
                            blocks = listOf(
                                Block(
                                    id = BlockId("blk-ref-1"),
                                    type = BlockTypes.PARAGRAPH,
                                    orderKey = "a",
                                    content = RichTextBlockContent(RichText(listOf(InlineRun("RCLONE_REF_ONLY_BODY_CONTENT")))),
                                ),
                            ),
                        ),
                    )
                    val historyCitedNote = peer.gateway.saveNote(
                        null,
                        Note(
                            title = "历史引用对照笔记",
                            directTagIds = listOf(WorkspaceDefaults.DEFAULT_NOTE_TAG_ID),
                            aiAccessPolicy = AiAccessPolicy.ALLOW,
                            blocks = listOf(
                                Block(
                                    id = BlockId("blk-hist-1"),
                                    type = BlockTypes.PARAGRAPH,
                                    orderKey = "a",
                                    content = RichTextBlockContent(RichText(listOf(InlineRun("HISTORY_CITED_NOTE_BODY")))),
                                ),
                            ),
                        ),
                    )
                    val lockedNote = peer.gateway.saveNote(
                        null,
                        Note(
                            title = "严格锁定私钥库",
                            directTagIds = listOf(WorkspaceDefaults.DEFAULT_NOTE_TAG_ID),
                            aiAccessPolicy = AiAccessPolicy.LOCKED,
                            blocks = listOf(
                                Block(
                                    id = BlockId("blk-lock-1"),
                                    type = BlockTypes.PARAGRAPH,
                                    orderKey = "a",
                                    content = RichTextBlockContent(RichText(listOf(InlineRun("TOP_SECRET_LOCKED_VALUE")))),
                                ),
                            ),
                        ),
                    )

                    val harness = requireNotNull(peer.gateway.agentHarness)
                    val thread = harness.createThread(
                        incognito = false,
                        selectedModelId = model.id,
                        retrievalScope = AiRetrievalScope.CITED_ONLY,
                        writeMode = AgentWriteMode.REVIEW,
                    )

                    // 轮次 1：CITED_ONLY + 空 contextRefs，伴随栏打开 REFERENCE_ONLY 笔记，且调用 get_note(limit=200)
                    val refRev = requireNotNull(refOnlyNote.revision).externalText()
                    mockAi.planCustomSteps(
                        listOf(
                            listOf(
                                Triple("t1-outline", "get_note_outline", """{"noteId":"${refOnlyNote.id.value}"}"""),
                                Triple("t1-get200", "get_note", """{"noteId":"${refOnlyNote.id.value}","offset":0,"limit":200}"""),
                                Triple("t1-list", "list_notes", """{"limit":20}"""),
                            ),
                            listOf(
                                Triple(
                                    "t1-patch",
                                    "patch_note_blocks",
                                    """{"noteId":"${refOnlyNote.id.value}","expectedRevision":"$refRev","operations":[{"op":"replace_block","blockId":"blk-ref-1","blocks":[{"type":"paragraph","content":{"_contentType":"rich-text","richText":{"runs":[{"text":"优化后的 Rclone 教程正文"}]}}}]}]}""",
                                ),
                            ),
                        ),
                    )
                    val turn1 = harness.runTurn(
                        threadId = thread.id,
                        userPrompt = "优化整篇笔记",
                        contextRefs = emptyList(),
                        selectedModelId = model.id,
                        thinkingEffort = AiThinkingEffort.OFF,
                        retrievalScope = AiRetrievalScope.CITED_ONLY,
                        activeNoteId = refOnlyNote.id,
                        writeMode = AgentWriteMode.REVIEW,
                    )
                    assertTrue(
                        mockAi.observedToolPayloads.any { it.contains("RCLONE_REF_ONLY_BODY_CONTENT") },
                        "get_note(limit=200) 应完整读取伴随栏当前打开的 REFERENCE_ONLY 笔记正文",
                    )
                    assertFalse(
                        mockAi.observedToolPayloads.any { it.contains("invalid_arguments") || it.contains("target_out_of_scope") },
                        "不应再因 limit>50 报 invalid_arguments 或因 CITED_ONLY 报 target_out_of_scope",
                    )
                    assertEquals(1, turn1.entry.thread.proposals.size, "应成功为当前打开笔记生成待审阅修改提案")

                    // 轮次 2：显式 @ 挂载 historyCitedNote 发一轮简单对话，随后轮次 3 清空 contextRefs 切到 LOCKED 笔记
                    mockAi.observedToolPayloads.clear()
                    mockAi.planCustomSteps(emptyList())
                    harness.runTurn(
                        threadId = thread.id,
                        userPrompt = "记录一下这篇对照笔记",
                        contextRefs = listOf(
                            AgentContextRef(
                                id = "note:${historyCitedNote.id.value}",
                                kind = AgentContextRefKind.NOTE,
                                noteId = historyCitedNote.id,
                                label = historyCitedNote.note.title,
                            ),
                        ),
                        selectedModelId = model.id,
                        thinkingEffort = AiThinkingEffort.OFF,
                        retrievalScope = AiRetrievalScope.CITED_ONLY,
                        activeNoteId = historyCitedNote.id,
                        writeMode = AgentWriteMode.REVIEW,
                    )

                    // 轮次 3：activeNoteId 指向 LOCKED 笔记，contextRefs 为空；验证 LOCKED 严格拦截，同时历史引用仍延续可读
                    mockAi.observedToolPayloads.clear()
                    mockAi.planCustomSteps(
                        listOf(
                            listOf(
                                Triple("t3-locked-outline", "get_note_outline", """{"noteId":"${lockedNote.id.value}"}"""),
                                Triple("t3-locked-get", "get_note", """{"noteId":"${lockedNote.id.value}","limit":120}"""),
                                Triple("t3-hist-get", "get_note", """{"noteId":"${historyCitedNote.id.value}","limit":120}"""),
                            ),
                        ),
                    )
                    harness.runTurn(
                        threadId = thread.id,
                        userPrompt = "对比锁定笔记和刚才那篇对照笔记",
                        contextRefs = emptyList(),
                        selectedModelId = model.id,
                        thinkingEffort = AiThinkingEffort.OFF,
                        retrievalScope = AiRetrievalScope.CITED_ONLY,
                        activeNoteId = lockedNote.id,
                        writeMode = AgentWriteMode.REVIEW,
                    )
                    assertTrue(
                        mockAi.observedToolPayloads.any { it.contains("ai_access_policy_locked") },
                        "LOCKED 笔记即便作为 activeNoteId 也必须返回 ai_access_policy_locked",
                    )
                    assertFalse(
                        mockAi.observedToolPayloads.any { it.contains("TOP_SECRET_LOCKED_VALUE") },
                        "LOCKED 笔记严禁泄露任何正文内容",
                    )
                    assertTrue(
                        mockAi.observedToolPayloads.any { it.contains("HISTORY_CITED_NOTE_BODY") },
                        "本会话历史显式引用过的非锁定笔记应在后续追问中延续可读",
                    )
                }
            }
        }
}

/**
 * 面向 Agent Harness v2 端到端测试的轻量回环 OpenAI Chat Completions SSE 桩服务。
 */
private class HarnessV2MockSseServer : AutoCloseable {
    private val server: HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val stepCounter = AtomicInteger(0)
    private var plannedLongNoteId: String = ""
    private var plannedLongNoteRev: String = ""
    private var plannedLockedNoteId: String = ""
    private var customSteps: List<List<Triple<String, String, String>>>? = null

    /** 记录所有发回模型的工具结果载荷，供测试断言紧凑锚点与策略拦截。 */
    val observedToolPayloads: MutableList<String> = mutableListOf()

    /** 最近一次标题生成请求实际使用的远端 `modelId`。 */
    @Volatile
    var lastTitleRequestModelId: String? = null

    /** 回环测试端点基础 URL。 */
    val baseUrl: String
        get() = "http://127.0.0.1:${server.address.port}/v1"

    init {
        server.executor = Executors.newCachedThreadPool()
        server.createContext("/v1/chat/completions", ::handleCompletions)
        server.start()
    }

    /** 配置主对话轮次的模拟工具调用目标 ID 与 revision。 */
    fun planMainTurn(longNoteId: String, longNoteRev: String, lockedNoteId: String) {
        customSteps = null
        plannedLongNoteId = longNoteId
        plannedLongNoteRev = longNoteRev
        plannedLockedNoteId = lockedNoteId
        stepCounter.set(0)
    }

    /** 配置自定义多步工具调用脚本（每一步包含一个或多个并行调用）。 */
    fun planCustomSteps(steps: List<List<Triple<String, String, String>>>) {
        customSteps = steps
        stepCounter.set(0)
    }

    private fun handleCompletions(exchange: HttpExchange) {
        val rawBody = exchange.requestBody.bufferedReader(Charsets.UTF_8).readText()
        val parsed = com.oruke.tagloom.core.protocol.CanonicalJson.format.parseToJsonElement(rawBody).jsonObject
        val modelId = parsed["model"]?.jsonPrimitive?.content.orEmpty()
        val messages = parsed["messages"]?.jsonArray.orEmpty()
        val tools = parsed["tools"] as? JsonArray

        messages.forEach { elem ->
            val obj = elem.jsonObject
            if (obj["role"]?.jsonPrimitive?.content == "tool") {
                observedToolPayloads += obj["content"]?.jsonPrimitive?.content.orEmpty()
            }
        }

        // 无工具且 system 含「会话标题生成器」时走轻量标题响应
        val isTitleRequest = (tools == null || tools.isEmpty()) &&
            messages.firstOrNull()?.jsonObject?.get("content")?.jsonPrimitive?.content?.contains("会话标题生成器") == true

        val sseBody = if (isTitleRequest) {
            lastTitleRequestModelId = modelId
            buildTextSse("《Rclone 尾段参数更新》。")
        } else {
            val stepIdx = stepCounter.incrementAndGet()
            val custom = customSteps
            if (custom != null) {
                val calls = custom.getOrNull(stepIdx - 1)
                if (calls != null) buildToolCallsSse(calls) else buildTextSse("已完成本轮检查与处理。")
            } else {
                when (stepIdx) {
                    1 -> buildToolCallsSse(
                        listOf(
                            Triple("c-outline", "get_note_outline", """{"noteId":"$plannedLongNoteId"}"""),
                            Triple("c-locked", "get_note_outline", """{"noteId":"$plannedLockedNoteId"}"""),
                        ),
                    )
                    2 -> buildToolCallsSse(
                        listOf(
                            Triple("c-grep", "search_in_note", """{"noteId":"$plannedLongNoteId","query":"delete-empty-src-dirs","contextBlocks":1}"""),
                            Triple("c-page", "get_note", """{"noteId":"$plannedLongNoteId","offset":40,"limit":30}"""),
                        ),
                    )
                    3 -> buildToolCallsSse(
                        listOf(
                            Triple(
                                "c-write",
                                "patch_note_blocks",
                                """{"noteId":"$plannedLongNoteId","expectedRevision":"$plannedLongNoteRev","operations":[{"op":"replace_block","blockId":"blk-tail-64","blocks":[{"type":"paragraph","content":{"_contentType":"rich-text","richText":{"runs":[{"text":"新版说明：自动删除空源目录（--delete-empty-src-dirs）"}]}}}]}]}""",
                            ),
                        ),
                    )
                    else -> buildTextSse("已完整读取尾段并自动更新说明 [1]。")
                }
            }
        }

        val bytes = sseBody.toByteArray(Charsets.UTF_8)
        exchange.responseHeaders.add("Content-Type", "text/event-stream; charset=utf-8")
        exchange.sendResponseHeaders(200, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
    }

    private fun buildToolCallsSse(calls: List<Triple<String, String, String>>): String = buildString {
        calls.forEachIndexed { index, (id, name, args) ->
            val escapedArgs = com.oruke.tagloom.core.protocol.CanonicalJson.encodeToString(JsonPrimitive.serializer(), JsonPrimitive(args))
            append("data: {\"choices\":[{\"index\":0,\"delta\":{\"tool_calls\":[{\"index\":$index,\"id\":\"$id\",\"type\":\"function\",\"function\":{\"name\":\"$name\",\"arguments\":$escapedArgs}}]}}]}\n\n")
        }
        append("data: {\"choices\":[{\"index\":0,\"delta\":{},\"finish_reason\":\"tool_calls\"}],\"usage\":{\"prompt_tokens\":180,\"completion_tokens\":35,\"total_tokens\":215}}\n\n")
        append("data: [DONE]\n\n")
    }

    private fun buildTextSse(text: String): String {
        val escaped = com.oruke.tagloom.core.protocol.CanonicalJson.encodeToString(JsonPrimitive.serializer(), JsonPrimitive(text))
        return "data: {\"choices\":[{\"index\":0,\"delta\":{\"content\":$escaped}}]}\n\n" +
            "data: {\"choices\":[{\"index\":0,\"delta\":{},\"finish_reason\":\"stop\"}],\"usage\":{\"prompt_tokens\":120,\"completion_tokens\":24,\"total_tokens\":144}}\n\n" +
            "data: [DONE]\n\n"
    }

    override fun close() {
        server.stop(0)
    }
}
