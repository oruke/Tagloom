package com.oruke.tagloom.workspace

import com.oruke.tagloom.core.ai.AgentThread
import com.oruke.tagloom.core.ai.AgentTitleGenerator
import com.oruke.tagloom.core.ai.AiAuthMode
import com.oruke.tagloom.core.ai.AiChatRole
import com.oruke.tagloom.core.ai.AiStreamPort
import com.oruke.tagloom.core.ai.WorkspaceConfig
import com.oruke.tagloom.core.model.ObjectId
import com.oruke.tagloom.platform.WorkspaceAgentThreadEntry
import java.util.concurrent.ConcurrentHashMap

/**
 * 负责在首轮对话完成后异步调用轻量模型为会话生成标题，严格遵循「不覆盖手动重命名、不改动 `lastMessageAt`」不变量。
 *
 * @param session 当前已解锁的本地工作区会话。
 * @param apiKeyStore 本机安全凭据隔离存储。
 * @param streamPort 底层可取消流式模型通信端口。
 * @param incognitoThreads 当前会话的无痕内存映射。
 * @param onCommitted 持久化标题落盘后的无明文刷新回调。
 */
internal class DesktopAgentTitleService(
    private val session: DesktopWorkspaceSession,
    private val apiKeyStore: AgentApiKeyStore,
    private val streamPort: AiStreamPort,
    private val incognitoThreads: ConcurrentHashMap<ObjectId, AgentThread>,
    private val onCommitted: () -> Unit,
) {
    /**
     * 为指定会话生成并写回智能标题；若用户期间已手动重命名或无有效消息则静默跳过并返回当前最新会话条目。
     *
     * @param threadId 目标会话对象 ID。
     * @param expectedCurrentTitle 触发异步生成时的会话标题快照，用于并发防覆盖校验。
     * @return 更新后（或未改动）的会话条目。
     */
    suspend fun generateAndApplyTitle(
        threadId: ObjectId,
        expectedCurrentTitle: String? = null,
    ): WorkspaceAgentThreadEntry {
        val isIncognito = incognitoThreads.containsKey(threadId)
        val initialSnapshot = if (isIncognito) null else session.loadAgentThread(threadId)
        val initialThread = if (isIncognito) {
            incognitoThreads[threadId] ?: error("目标无痕会话不存在")
        } else {
            requireNotNull(initialSnapshot) { "目标会话不存在" }.payload
        }
        if (!canOverwriteTitle(initialThread.title, expectedCurrentTitle)) {
            return WorkspaceAgentThreadEntry(initialThread, isIncognito, initialSnapshot?.header?.revision)
        }
        val firstUser = initialThread.messages.firstOrNull { it.role == AiChatRole.USER }
            ?: return WorkspaceAgentThreadEntry(initialThread, isIncognito, initialSnapshot?.header?.revision)
        val firstAssistant = initialThread.messages.firstOrNull { it.role == AiChatRole.ASSISTANT }

        // 结合首轮划选引用内容与提问文本构造更准确的标题素材
        val promptForTitle = buildString {
            val quoteSnippet = firstUser.contextRefs.firstNotNullOfOrNull { it.quotedText?.trim()?.takeIf(String::isNotEmpty) }
            if (quoteSnippet != null) {
                appendLine("引用片段：${quoteSnippet.take(180)}")
            }
            append(firstUser.content)
        }.trim()

        val config = session.loadWorkspaceConfig()?.payload ?: WorkspaceConfig()
        val preferredModelId = config.preferences.titleModelId
            ?.takeIf { id -> config.models.any { it.id == id && it.enabled } }
            ?: initialThread.selectedModelId
            ?: config.preferences.defaultModelId
            ?: config.models.firstOrNull { it.enabled }?.id
        val model = preferredModelId?.let { id -> config.models.firstOrNull { it.id == id && it.enabled } }
            ?: config.models.firstOrNull { it.enabled }
        val connection = model?.let { m -> config.connections.firstOrNull { it.connectionId == m.connectionId } }
        val resolvedKey = connection?.let { conn ->
            if (conn.authMode == AiAuthMode.NONE) null else apiKeyStore.resolveForRequest(session.workspaceId, conn)
        }

        val generatedTitle = if (model != null && connection != null &&
            (connection.authMode == AiAuthMode.NONE || !resolvedKey.isNullOrBlank())
        ) {
            AgentTitleGenerator.generateTitle(
                userPrompt = promptForTitle,
                assistantReply = firstAssistant?.content.orEmpty(),
                model = model,
                connection = connection,
                resolvedApiKey = resolvedKey,
                streamPort = streamPort,
            ).title
        } else {
            AgentTitleGenerator.deriveFallbackTitle(firstUser.content)
        }.trim()

        if (generatedTitle.isEmpty()) {
            return WorkspaceAgentThreadEntry(initialThread, isIncognito, initialSnapshot?.header?.revision)
        }

        // 网络调用返回后再次核对当前最新标题，绝不覆盖用户期间手动重命名的新标题，且保持 lastMessageAt 不变
        if (isIncognito) {
            val latest = incognitoThreads[threadId] ?: return WorkspaceAgentThreadEntry(initialThread, true, null)
            if (!canOverwriteTitle(latest.title, expectedCurrentTitle) || latest.title == generatedTitle) {
                return WorkspaceAgentThreadEntry(latest, true, null)
            }
            val updated = latest.copy(title = generatedTitle)
            incognitoThreads[threadId] = updated
            return WorkspaceAgentThreadEntry(updated, true, null)
        }

        val latestSnapshot = session.loadAgentThread(threadId)
            ?: return WorkspaceAgentThreadEntry(initialThread, false, initialSnapshot?.header?.revision)
        val latestThread = latestSnapshot.payload
        if (!canOverwriteTitle(latestThread.title, expectedCurrentTitle) || latestThread.title == generatedTitle) {
            return WorkspaceAgentThreadEntry(latestThread, false, latestSnapshot.header.revision)
        }
        val saved = session.saveAgentThread(latestThread.copy(title = generatedTitle))
        onCommitted()
        return WorkspaceAgentThreadEntry(saved.payload, incognito = false, revision = saved.header.revision)
    }

    /**
     * 判断当前标题是否仍可被自动标题覆盖（仅当仍为默认占位或等于触发前的自动派生标题时允许）。
     *
     * @param currentTitle 会话当前最新标题。
     * @param expectedCurrentTitle 触发异步生成时的旧标题快照。
     * @return 允许自动更新时返回 `true`。
     */
    private fun canOverwriteTitle(currentTitle: String, expectedCurrentTitle: String?): Boolean {
        if (AgentTitleGenerator.isDefaultPlaceholderTitle(currentTitle)) return true
        return expectedCurrentTitle != null && currentTitle == expectedCurrentTitle
    }
}
