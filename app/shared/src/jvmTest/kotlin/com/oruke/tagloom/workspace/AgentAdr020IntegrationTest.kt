package com.oruke.tagloom.workspace

import com.oruke.tagloom.core.ai.AgentExecutionStepKind
import com.oruke.tagloom.core.ai.AgentProposalStatus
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
import com.oruke.tagloom.core.model.PropertyDefinition
import com.oruke.tagloom.core.model.PropertyId
import com.oruke.tagloom.core.model.PropertyOption
import com.oruke.tagloom.core.model.PropertyTypes
import com.oruke.tagloom.core.model.RichText
import com.oruke.tagloom.core.model.RichTextBlockContent
import com.oruke.tagloom.core.model.TagDefinition
import com.oruke.tagloom.core.model.TagId
import com.oruke.tagloom.core.model.TagPropertyBinding
import com.oruke.tagloom.core.model.extractPlainText
import com.oruke.tagloom.core.workspace.WorkspaceDefaults
import com.oruke.tagloom.platform.WorkspaceConnectionSaveDraft
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 在真实加密工作区与本机回环 HTTP SSE 模型端点上端到端验证 ADR-020 核心能力闭环：
 * 1. 单块立即应用 `applyProposalItem`（推进剩余项基准修订号而不报冲突）及提案 `applyAll = true` 一键全量应用；
 * 2. 提案锚点标签本地化（彻底杜绝 raw UUID 暴露）；
 * 3. 双入口 AI 笔记整理（助手回复存为新笔记 + 离线降级；编辑页整理生成独立细粒度提案 + `LOCKED`/`ASK_ONLY`/`ALLOW` 严格门禁）；
 * 4. 真实交错时间轴 `executionSteps`（`THINKING` + 并行 `TOOL_GROUP` + 可跳转关联笔记）加密落盘与重加载保真。
 */
class AgentAdr020IntegrationTest {
    /** 验证单块立即应用、一键全量应用、锚点中文化以及交错执行步骤持久化。 */
    @Test
    fun verifiesSingleItemApplyLocalizedLabelsAndPersistedExecutionSteps() =
        Adr020MockAiServer().use { mockAi ->
            ServerRecoveryTestEnvironment().use { env ->
                runBlocking {
                    val peer = env.device("adr020-proposal-e2e")
                    requireNotNull(peer.gateway.prepareCreation(null))
                    peer.gateway.confirmCreation()
                    configureMockModel(peer, mockAi.baseUrl)

                    val blkHeading = BlockId("067556b2-be58-4260-8d20-ffed8896df55")
                    val blkIntro = BlockId("af59e069-af42-4741-9e1a-d698096d69c7")
                    val savedNote = peer.gateway.saveNote(
                        objectId = null,
                        note = Note(
                            title = "Rclone 进阶使用教程",
                            directTagIds = listOf(WorkspaceDefaults.DEFAULT_NOTE_TAG_ID),
                            blocks = listOf(
                                Block(
                                    id = blkHeading,
                                    type = BlockTypes.HEADING,
                                    orderKey = "0001",
                                    content = HeadingBlockContent(2, RichText(listOf(InlineRun("Rclone 设置")))),
                                ),
                                Block(
                                    id = blkIntro,
                                    type = BlockTypes.PARAGRAPH,
                                    orderKey = "0002",
                                    content = RichTextBlockContent(RichText(listOf(InlineRun("rclone config 进入交互式配置选项")))),
                                ),
                            ),
                        ),
                    )
                    val revText = requireNotNull(savedNote.revision).let { "${it.actorId.value}:${it.sequence}" }
                    mockAi.mode = Adr020MockMode.TWO_ITEM_PROPOSAL
                    mockAi.targetNoteId = savedNote.id.value
                    mockAi.targetRevision = revText
                    mockAi.targetBlock1 = blkHeading.value
                    mockAi.targetBlock2 = blkIntro.value

                    val harness = requireNotNull(peer.gateway.agentHarness)
                    val thread = harness.createThread(
                        retrievalScope = AiRetrievalScope.ALL_NOTES,
                        writeMode = AgentWriteMode.REVIEW,
                    )
                    val turn = harness.runTurn(
                        threadId = thread.id,
                        userPrompt = "补充 rclone config 子命令并润色简介",
                        contextRefs = emptyList(),
                        selectedModelId = null,
                        thinkingEffort = AiThinkingEffort.MEDIUM,
                        retrievalScope = AiRetrievalScope.ALL_NOTES,
                    )

                    // 1. 验证交错时间轴步骤持久化并包含思考节点与工具组
                    val reloaded = harness.listThreads().single { it.id == thread.id }
                    val assistantMsg = reloaded.thread.messages.last()
                    assertTrue(assistantMsg.executionSteps.any { it.kind == AgentExecutionStepKind.THINKING })
                    assertTrue(assistantMsg.executionSteps.any { it.kind == AgentExecutionStepKind.TOOL_GROUP })

                    // 2. 验证提案包含 2 处变更且标签已完全本地化，不含任何原始 UUID
                    val proposal = reloaded.thread.proposals.single()
                    assertEquals(AgentProposalStatus.PENDING, proposal.status)
                    assertEquals(2, proposal.items.size)
                    proposal.items.forEach { item ->
                        assertFalse(item.label.contains(blkHeading.value), "不应在 label 中暴露原始 BlockId: ${item.label}")
                        assertFalse(item.label.contains(blkIntro.value), "不应在 label 中暴露原始 BlockId: ${item.label}")
                    }
                    assertTrue(proposal.items.any { it.label.contains("Rclone 设置") })

                    // 3. 单独立即应用第 1 块 -> 笔记更新，提案保留剩余第 2 块且 expectedRevision 自动推进
                    val firstOutcome = harness.applyProposalItem(thread.id, proposal.id, proposal.items[0].id)
                    val midProposal = firstOutcome.entry.thread.proposals.single { it.id == proposal.id }
                    assertEquals(AgentProposalStatus.PENDING, midProposal.status)
                    assertEquals(1, midProposal.items.size)
                    val newRevAfterFirst = requireNotNull(firstOutcome.committedNote.revision).let {
                        "${it.actorId.value}:${it.sequence}"
                    }
                    assertEquals(newRevAfterFirst, midProposal.expectedRevision)

                    // 4. 即使先跳过最后一项，再调用 applyProposal(applyAll = true) 也能一键全量提交完结
                    harness.updateProposalItemAccepted(thread.id, proposal.id, midProposal.items.single().id, accepted = false)
                    val finalOutcome = harness.applyProposal(thread.id, proposal.id, applyAll = true)
                    val doneProposal = finalOutcome.entry.thread.proposals.single { it.id == proposal.id }
                    assertEquals(AgentProposalStatus.APPLIED, doneProposal.status)

                    val finalPlain = finalOutcome.committedNote.note.blocks
                        .filterNot(Block::deleted)
                        .joinToString("\n") { it.extractPlainText().orEmpty() }
                    assertTrue(finalPlain.contains("rclone config create"))
                    assertTrue(finalPlain.contains("交互式网盘远端配置向导"))
                }
            }
        }

    /** 验证双入口 AI 笔记整理（助手回复自动匹配 Schema 存新笔记 + 离线降级 + 编辑页整理严格遵守 LOCKED/ALLOW 门禁）。 */
    @Test
    fun verifiesAiNoteOrganizeDualEntryAndPrivacyPolicyEnforcement() =
        Adr020MockAiServer().use { mockAi ->
            ServerRecoveryTestEnvironment().use { env ->
                runBlocking {
                    val peer = env.device("adr020-organize-e2e")
                    requireNotNull(peer.gateway.prepareCreation(null))
                    peer.gateway.confirmCreation()
                    configureMockModel(peer, mockAi.baseUrl)

                    // 预置一个自定义笔记类型「技术笔记」和一个多选属性「分类」
                    val propCategory = PropertyDefinition(
                        id = PropertyId("prop-tech-cat"),
                        name = "分类",
                        type = PropertyTypes.MULTI_SELECT,
                        options = listOf(
                            PropertyOption("opt-cli", "命令行"),
                            PropertyOption("opt-cloud", "云存储"),
                        ),
                    )
                    peer.gateway.savePropertyDefinition(propCategory)
                    val techTag = TagDefinition(
                        id = TagId("tag-tech-guide"),
                        name = "技术笔记",
                        propertyBindings = listOf(TagPropertyBinding(propertyId = propCategory.id)),
                    )
                    peer.gateway.saveTagDefinition(techTag)

                    mockAi.mode = Adr020MockMode.ORGANIZE_JSON
                    mockAi.organizeTagId = techTag.id.value
                    mockAi.organizePropId = propCategory.id.value

                    val harness = requireNotNull(peer.gateway.agentHarness)

                    // 1. 入口一：助手回复存为新笔记 -> 自动匹配已有「技术笔记」与「命令行」选项并优化标题/正文
                    val savedAssistant = harness.saveAssistantMarkdownAsNewNote(
                        markdown = "rclone config 可以连接 Google Drive，并用 rclone sync 同步文件。",
                        fallbackTitle = "rclone config 可以连接",
                    )
                    assertTrue(savedAssistant.organizedByAi)
                    assertEquals("Rclone 网盘同步配置手册", savedAssistant.note.note.title)
                    assertTrue(techTag.id in savedAssistant.note.note.directTagIds)
                    val savedCatVal = savedAssistant.note.note.propertyValues[propCategory.id]?.value as? JsonArray
                    assertNotNull(savedCatVal)
                    assertEquals(listOf("opt-cli", "opt-cloud"), savedCatVal.map { it.jsonPrimitive.content })

                    // 2. 入口二隐私门禁：LOCKED 笔记必须直接拦截返回 null 且零网络调用
                    val lockedNote = peer.gateway.saveNote(
                        objectId = null,
                        note = Note(
                            title = "私密备忘",
                            directTagIds = listOf(WorkspaceDefaults.DEFAULT_NOTE_TAG_ID),
                            aiAccessPolicy = AiAccessPolicy.LOCKED,
                            blocks = listOf(
                                Block(
                                    id = BlockId("blk-secret"),
                                    type = BlockTypes.PARAGRAPH,
                                    orderKey = "0001",
                                    content = RichTextBlockContent(RichText(listOf(InlineRun("绝密口令不可上传")))),
                                ),
                            ),
                        ),
                    )
                    val callsBeforeLocked = mockAi.requestCount.get()
                    assertNull(harness.organizeNoteAsProposal(lockedNote.id, allowStyleOptimization = true, backgroundSilent = false))
                    assertEquals(callsBeforeLocked, mockAi.requestCount.get())

                    // 3. 后台保存静默建议仅允许 ALLOW 笔记，REFERENCE_ONLY 笔记直接跳过
                    val refOnlyNote = peer.gateway.saveNote(
                        objectId = null,
                        note = Note(
                            title = "仅引用笔记",
                            directTagIds = listOf(WorkspaceDefaults.DEFAULT_NOTE_TAG_ID),
                            aiAccessPolicy = AiAccessPolicy.REFERENCE_ONLY,
                            blocks = listOf(
                                Block(
                                    id = BlockId("blk-ref"),
                                    type = BlockTypes.PARAGRAPH,
                                    orderKey = "0001",
                                    content = RichTextBlockContent(RichText(listOf(InlineRun("普通草稿文本")))),
                                ),
                            ),
                        ),
                    )
                    val callsBeforeSilentRef = mockAi.requestCount.get()
                    assertNull(harness.organizeNoteAsProposal(refOnlyNote.id, allowStyleOptimization = false, backgroundSilent = true))
                    assertEquals(callsBeforeSilentRef, mockAi.requestCount.get())

                    // 4. ALLOW 笔记执行手动「✦ AI 整理」-> 生成独立细粒度提案（零写盘）-> 经 applyStandaloneProposal 原子落盘
                    val allowNote = peer.gateway.saveNote(
                        objectId = null,
                        note = Note(
                            title = "未命名笔记",
                            directTagIds = listOf(WorkspaceDefaults.DEFAULT_NOTE_TAG_ID),
                            aiAccessPolicy = AiAccessPolicy.ALLOW,
                            blocks = listOf(
                                Block(
                                    id = BlockId("blk-allow-1"),
                                    type = BlockTypes.PARAGRAPH,
                                    orderKey = "0001",
                                    content = RichTextBlockContent(RichText(listOf(InlineRun("杂乱的 rclone 命令笔记")))),
                                ),
                            ),
                        ),
                    )
                    val orgOutcome = harness.organizeNoteAsProposal(
                        noteId = allowNote.id,
                        allowStyleOptimization = true,
                        backgroundSilent = false,
                    )
                    assertNotNull(orgOutcome)
                    assertTrue(orgOutcome.hasMetadataChanges)
                    assertTrue(orgOutcome.hasStyleChanges)
                    assertTrue(harness.listThreads().isEmpty(), "编辑页 AI 整理不得污染聊天会话列表")

                    val appliedNote = harness.applyStandaloneProposal(orgOutcome.proposal, applyAll = true)
                    assertEquals("Rclone 网盘同步配置手册", appliedNote.note.title)
                    assertTrue(techTag.id in appliedNote.note.directTagIds)

                    // 5. 离线/端点不可用时，助手回复存为新笔记必须优雅降级本地创建，绝不抛错
                    mockAi.mode = Adr020MockMode.FAIL_HTTP_500
                    val fallbackSaved = harness.saveAssistantMarkdownAsNewNote(
                        markdown = "离线状态保存的纯 Markdown 笔记内容。",
                        fallbackTitle = "离线兜底标题",
                    )
                    assertFalse(fallbackSaved.organizedByAi)
                    assertEquals("离线兜底标题", fallbackSaved.note.note.title)
                }
            }
        }

    /** 配置本机回环测试模型连接。 */
    private suspend fun configureMockModel(peer: ServerRecoveryTestDevice, baseUrl: String) {
        val cfg = peer.gateway.agentConfig
        cfg.saveConnection(
            WorkspaceConnectionSaveDraft(
                connectionId = "conn-adr020",
                name = "Local Mock ADR020",
                baseUrl = baseUrl,
                protocol = AiProtocolKind.OPENAI_CHAT_COMPLETIONS,
                authMode = AiAuthMode.NONE,
            ),
        )
        val model = AiModelConfig(
            connectionId = "conn-adr020",
            modelId = "adr020-model",
            displayName = "ADR020 Model",
            contextWindowTokens = 64_000,
            toolsState = AiModelToolsState.VERIFIED,
            enabled = true,
        )
        cfg.saveModel(model)
        val loaded = cfg.load().config
        cfg.savePreferences(loaded.preferences.copy(defaultModelId = model.id))
    }
}

/** 控制回环模拟服务响应模式。 */
private enum class Adr020MockMode {
    TWO_ITEM_PROPOSAL,
    ORGANIZE_JSON,
    FAIL_HTTP_500,
}

/** 轻量本机 OpenAI Chat Completions SSE 模拟服务。 */
private class Adr020MockAiServer : AutoCloseable {
    private val server: HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val pool = Executors.newCachedThreadPool()
    val baseUrl: String = "http://127.0.0.1:${server.address.port}/v1"
    val requestCount = AtomicInteger(0)
    @Volatile var mode: Adr020MockMode = Adr020MockMode.TWO_ITEM_PROPOSAL
    @Volatile var targetNoteId: String = ""
    @Volatile var targetRevision: String = ""
    @Volatile var targetBlock1: String = ""
    @Volatile var targetBlock2: String = ""
    @Volatile var organizeTagId: String = ""
    @Volatile var organizePropId: String = ""

    init {
        server.executor = pool
        server.createContext("/v1/chat/completions") { exchange ->
            try {
                handleChat(exchange)
            } catch (t: Throwable) {
                val err = """{"error":{"message":"${t.message}"}}""".toByteArray()
                runCatching {
                    exchange.sendResponseHeaders(500, err.size.toLong())
                    exchange.responseBody.use { it.write(err) }
                }
            }
        }
        server.start()
    }

    /** 处理模型流式请求并根据场景返回工具调用或整理 JSON。 */
    private fun handleChat(exchange: HttpExchange) {
        exchange.requestBody.readBytes()
        val seq = requestCount.incrementAndGet()
        if (mode == Adr020MockMode.FAIL_HTTP_500) {
            val err = """{"error":{"message":"simulated offline"}}""".toByteArray()
            exchange.sendResponseHeaders(500, err.size.toLong())
            exchange.responseBody.use { it.write(err) }
            return
        }

        val sse = when (mode) {
            Adr020MockMode.ORGANIZE_JSON -> {
                val jsonPayload = """{"suggestedTitle":"Rclone 网盘同步配置手册","suggestedTagId":"$organizeTagId","suggestedProperties":{"$organizePropId":["命令行","云存储"]},"optimizedBlocks":[{"type":"heading","content":{"_contentType":"heading","level":2,"richText":{"runs":[{"text":"Rclone 快速配置"}]}}},{"type":"paragraph","content":{"_contentType":"rich-text","richText":{"runs":[{"text":"使用 "},{"text":"rclone config","marks":[{"type":"code"}]},{"text":" 连接网盘，随后通过 "},{"text":"rclone sync","marks":[{"type":"code"}]},{"text":" 执行增量同步。"}]}}}],"summary":"匹配类型「技术笔记」，补充 2 个分类并优化小节标题"}"""
                val escaped = jsonPayload.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n")
                buildString {
                    append("data: {\"choices\":[{\"delta\":{\"content\":\"$escaped\"},\"finish_reason\":null}]}\n\n")
                    append("data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}],\"usage\":{\"prompt_tokens\":100,\"completion_tokens\":80}}\n\n")
                    append("data: [DONE]\n\n")
                }
            }
            Adr020MockMode.TWO_ITEM_PROPOSAL -> {
                if (seq == 1) {
                    val opsArgs = """{"noteId":"$targetNoteId","expectedRevision":"$targetRevision","operations":[{"op":"insert_after_block","blockId":"$targetBlock1","blocks":[{"type":"heading","content":{"_contentType":"heading","level":3,"richText":{"runs":[{"text":"常用子命令"}]}}},{"type":"bulleted-list","content":{"_contentType":"rich-text","richText":{"runs":[{"text":"rclone config create","marks":[{"type":"code"}]},{"text":" 创建远程配置"}]}}}]},{"op":"replace_block","blockId":"$targetBlock2","blocks":[{"type":"paragraph","content":{"_contentType":"rich-text","richText":{"runs":[{"text":"rclone config - 启动交互式网盘远端配置向导"}]}}}]}]}"""
                    val escapedArgs = opsArgs.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n")
                    buildString {
                        append("data: {\"choices\":[{\"delta\":{\"reasoning_content\":\"先检查 Rclone 设置段落并准备两处细粒度修改提案。\"},\"finish_reason\":null}]}\n\n")
                        append("data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"call_adr020_1\",\"type\":\"function\",\"function\":{\"name\":\"patch_note_blocks\",\"arguments\":\"$escapedArgs\"}}]},\"finish_reason\":null}]}\n\n")
                        append("data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"tool_calls\"}],\"usage\":{\"prompt_tokens\":160,\"completion_tokens\":65}}\n\n")
                        append("data: [DONE]\n\n")
                    }
                } else {
                    buildString {
                        append("data: {\"choices\":[{\"delta\":{\"content\":\"已为你生成两处精细修改提案，可一键应用或逐块采纳。\"},\"finish_reason\":null}]}\n\n")
                        append("data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}],\"usage\":{\"prompt_tokens\":220,\"completion_tokens\":40}}\n\n")
                        append("data: [DONE]\n\n")
                    }
                }
            }
            Adr020MockMode.FAIL_HTTP_500 -> ""
        }
        val bytes = sse.toByteArray()
        exchange.responseHeaders.add("Content-Type", "text/event-stream; charset=utf-8")
        exchange.sendResponseHeaders(200, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
    }

    override fun close() {
        server.stop(0)
        pool.shutdownNow()
    }
}
