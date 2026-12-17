package com.oruke.tagloom.daemon

import com.oruke.tagloom.core.ai.AgentCitationStatus
import com.oruke.tagloom.core.ai.AgentContextRef
import com.oruke.tagloom.core.ai.AgentHarnessProgress
import com.oruke.tagloom.core.ai.AgentMutationProposal
import com.oruke.tagloom.core.ai.AgentSourceEntry
import com.oruke.tagloom.core.ai.AgentWriteMode
import com.oruke.tagloom.core.ai.AiAgentPreferences
import com.oruke.tagloom.core.ai.AiConnectionTestResult
import com.oruke.tagloom.core.ai.AiModelConfig
import com.oruke.tagloom.core.ai.AiRemoteModelInfo
import com.oruke.tagloom.core.ai.AiRetrievalScope
import com.oruke.tagloom.core.ai.AiThinkingEffort
import com.oruke.tagloom.core.ai.AiToolProbeResult
import com.oruke.tagloom.core.model.ObjectId
import com.oruke.tagloom.core.model.ObjectRevision
import com.oruke.tagloom.platform.CreateLinkNoteRequest
import com.oruke.tagloom.platform.CreateLinkNoteResult
import com.oruke.tagloom.platform.LinkCreationUndo
import com.oruke.tagloom.platform.LinkCreationUndoResult
import com.oruke.tagloom.platform.WorkspaceAgentConfigGateway
import com.oruke.tagloom.platform.WorkspaceAgentConfigSnapshot
import com.oruke.tagloom.platform.WorkspaceAgentHarnessGateway
import com.oruke.tagloom.platform.WorkspaceAgentProposalCommitOutcome
import com.oruke.tagloom.platform.WorkspaceAgentThreadEntry
import com.oruke.tagloom.platform.WorkspaceAgentTurnResult
import com.oruke.tagloom.platform.WorkspaceAgentTurnRollbackOutcome
import com.oruke.tagloom.platform.WorkspaceConnectionSaveDraft
import com.oruke.tagloom.platform.WorkspaceDaemonConfigUpdate
import com.oruke.tagloom.platform.WorkspaceDaemonManagementGateway
import com.oruke.tagloom.platform.WorkspaceDaemonStatus
import com.oruke.tagloom.platform.WorkspaceExternalAgentGrant
import com.oruke.tagloom.platform.WorkspaceExternalAgentGrantCreateRequest
import com.oruke.tagloom.platform.WorkspaceExternalAgentGrantCreated
import com.oruke.tagloom.platform.WorkspaceLinkGateway
import com.oruke.tagloom.platform.WorkspaceNote
import com.oruke.tagloom.platform.WorkspaceNoteOrganizeOutcome
import com.oruke.tagloom.platform.WorkspaceOpenResult
import com.oruke.tagloom.platform.WorkspacePreparedCreation
import com.oruke.tagloom.platform.WorkspaceSaveAssistantNoteOutcome
import com.oruke.tagloom.platform.WorkspaceServerRecoveryGateway
import com.oruke.tagloom.platform.WorkspaceServerRecoveryStatus
import com.oruke.tagloom.platform.WorkspaceSyncConflict
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.ListSerializer

/**
 * 桌面瘦客户端的 Agent 与模型配置 RPC 代理实现。
 */
internal class DaemonAgentConfigGateway(
    /** Daemon 回环 RPC 客户端。 */
    private val client: DaemonRpcHttpClient,
) : WorkspaceAgentConfigGateway {
    override suspend fun load(): WorkspaceAgentConfigSnapshot =
        client.call("agentConfig.load", WorkspaceAgentConfigSnapshot.serializer())

    override suspend fun saveConnection(draft: WorkspaceConnectionSaveDraft): WorkspaceAgentConfigSnapshot =
        client.call(
            op = "agentConfig.saveConnection",
            request = draft,
            reqSerializer = WorkspaceConnectionSaveDraft.serializer(),
            resSerializer = WorkspaceAgentConfigSnapshot.serializer(),
        )

    override suspend fun deleteConnection(connectionId: String): WorkspaceAgentConfigSnapshot =
        client.call(
            op = "agentConfig.deleteConnection",
            request = DaemonStringIdRequest(connectionId),
            reqSerializer = DaemonStringIdRequest.serializer(),
            resSerializer = WorkspaceAgentConfigSnapshot.serializer(),
        )

    override suspend fun saveModel(model: AiModelConfig): WorkspaceAgentConfigSnapshot =
        client.call(
            op = "agentConfig.saveModel",
            request = model,
            reqSerializer = AiModelConfig.serializer(),
            resSerializer = WorkspaceAgentConfigSnapshot.serializer(),
        )

    override suspend fun importRemoteModels(
        connectionId: String,
        remoteModels: List<AiRemoteModelInfo>,
    ): WorkspaceAgentConfigSnapshot = client.call(
        op = "agentConfig.importRemoteModels",
        request = DaemonImportRemoteModelsRequest(connectionId, remoteModels),
        reqSerializer = DaemonImportRemoteModelsRequest.serializer(),
        resSerializer = WorkspaceAgentConfigSnapshot.serializer(),
    )

    override suspend fun deleteModel(modelCompositeId: String): WorkspaceAgentConfigSnapshot =
        client.call(
            op = "agentConfig.deleteModel",
            request = DaemonStringIdRequest(modelCompositeId),
            reqSerializer = DaemonStringIdRequest.serializer(),
            resSerializer = WorkspaceAgentConfigSnapshot.serializer(),
        )

    override suspend fun savePreferences(preferences: AiAgentPreferences): WorkspaceAgentConfigSnapshot =
        client.call(
            op = "agentConfig.savePreferences",
            request = preferences,
            reqSerializer = AiAgentPreferences.serializer(),
            resSerializer = WorkspaceAgentConfigSnapshot.serializer(),
        )

    override suspend fun saveWebSearchApiKey(
        newApiKeyInput: String,
        clearSaved: Boolean,
    ): WorkspaceAgentConfigSnapshot = client.call(
        op = "agentConfig.saveWebSearchApiKey",
        request = DaemonSaveWebSearchApiKeyRequest(newApiKeyInput, clearSaved),
        reqSerializer = DaemonSaveWebSearchApiKeyRequest.serializer(),
        resSerializer = WorkspaceAgentConfigSnapshot.serializer(),
    )

    override suspend fun testConnection(draft: WorkspaceConnectionSaveDraft): AiConnectionTestResult =
        client.call(
            op = "agentConfig.testConnection",
            request = draft,
            reqSerializer = WorkspaceConnectionSaveDraft.serializer(),
            resSerializer = AiConnectionTestResult.serializer(),
        )

    override suspend fun fetchRemoteModels(connectionId: String): List<AiRemoteModelInfo> =
        client.call(
            op = "agentConfig.fetchRemoteModels",
            request = DaemonStringIdRequest(connectionId),
            reqSerializer = DaemonStringIdRequest.serializer(),
            resSerializer = ListSerializer(AiRemoteModelInfo.serializer()),
        )

    override suspend fun probeModelToolCalling(
        modelCompositeId: String,
    ): Pair<AiToolProbeResult, WorkspaceAgentConfigSnapshot> {
        val response = client.call(
            op = "agentConfig.probeModelToolCalling",
            request = DaemonStringIdRequest(modelCompositeId),
            reqSerializer = DaemonStringIdRequest.serializer(),
            resSerializer = DaemonToolProbeResponse.serializer(),
        )
        return response.probe to response.snapshot
    }
}

/**
 * 桌面瘦客户端的内置 Agent 会话与流式 SSE 代理实现。
 */
internal class DaemonAgentHarnessGateway(
    /** Daemon 回环 RPC 客户端。 */
    private val client: DaemonRpcHttpClient,
) : WorkspaceAgentHarnessGateway {
    /** 用于异步派发非挂起 `stopActiveTurn` 指令的轻量协程作用域。 */
    private val controlScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override suspend fun listThreads(): List<WorkspaceAgentThreadEntry> =
        client.call("agentHarness.listThreads", ListSerializer(WorkspaceAgentThreadEntry.serializer()))

    override suspend fun createThread(
        incognito: Boolean,
        selectedModelId: String?,
        thinkingEffort: AiThinkingEffort,
        retrievalScope: AiRetrievalScope,
        initialContextRefs: List<AgentContextRef>,
        initialTitle: String,
        writeMode: AgentWriteMode,
        boundNoteId: ObjectId?,
    ): WorkspaceAgentThreadEntry = client.call(
        op = "agentHarness.createThread",
        request = DaemonCreateThreadRequest(
            incognito = incognito,
            selectedModelId = selectedModelId,
            thinkingEffort = thinkingEffort,
            retrievalScope = retrievalScope,
            initialContextRefs = initialContextRefs,
            initialTitle = initialTitle,
            writeMode = writeMode,
            boundNoteId = boundNoteId,
        ),
        reqSerializer = DaemonCreateThreadRequest.serializer(),
        resSerializer = WorkspaceAgentThreadEntry.serializer(),
    )

    override suspend fun updateThreadState(
        threadId: ObjectId,
        title: String?,
        archived: Boolean?,
        selectedModelId: String?,
        updateSelectedModel: Boolean,
        thinkingEffort: AiThinkingEffort?,
        retrievalScope: AiRetrievalScope?,
        activeContextRefs: List<AgentContextRef>?,
        writeMode: AgentWriteMode?,
    ): WorkspaceAgentThreadEntry = client.call(
        op = "agentHarness.updateThreadState",
        request = DaemonUpdateThreadStateRequest(
            threadId = threadId,
            title = title,
            archived = archived,
            selectedModelId = selectedModelId,
            updateSelectedModel = updateSelectedModel,
            thinkingEffort = thinkingEffort,
            retrievalScope = retrievalScope,
            activeContextRefs = activeContextRefs,
            writeMode = writeMode,
        ),
        reqSerializer = DaemonUpdateThreadStateRequest.serializer(),
        resSerializer = WorkspaceAgentThreadEntry.serializer(),
    )

    override suspend fun deleteThread(threadId: ObjectId) {
        client.callUnit("agentHarness.deleteThread", DaemonObjectIdRequest(threadId), DaemonObjectIdRequest.serializer())
    }

    override suspend fun runTurn(
        threadId: ObjectId,
        userPrompt: String,
        contextRefs: List<AgentContextRef>,
        selectedModelId: String?,
        thinkingEffort: AiThinkingEffort,
        retrievalScope: AiRetrievalScope,
        webSearchEnabled: Boolean,
        activeNoteId: ObjectId?,
        writeMode: AgentWriteMode?,
        onProgress: (AgentHarnessProgress) -> Unit,
    ): WorkspaceAgentTurnResult = client.runAgentTurnStream(
        request = DaemonRunAgentTurnRequest(
            threadId = threadId,
            userPrompt = userPrompt,
            contextRefs = contextRefs,
            selectedModelId = selectedModelId,
            thinkingEffort = thinkingEffort,
            retrievalScope = retrievalScope,
            webSearchEnabled = webSearchEnabled,
            activeNoteId = activeNoteId,
            writeMode = writeMode,
        ),
        onProgress = onProgress,
    )

    override fun stopActiveTurn(threadId: ObjectId?) {
        controlScope.launch {
            runCatching { client.stopAgentTurn(DaemonStopAgentTurnRequest(threadId)) }
        }
    }

    override suspend fun evaluateCitations(entries: List<AgentSourceEntry>): Map<Int, AgentCitationStatus> {
        val response = client.call(
            op = "agentHarness.evaluateCitations",
            request = DaemonEvaluateCitationsRequest(entries),
            reqSerializer = DaemonEvaluateCitationsRequest.serializer(),
            resSerializer = DaemonEvaluateCitationsResponse.serializer(),
        )
        return response.statuses.mapNotNull { (key, value) -> key.toIntOrNull()?.let { it to value } }.toMap()
    }

    override suspend fun updateProposalItemAccepted(
        threadId: ObjectId,
        proposalId: String,
        itemId: String,
        accepted: Boolean,
    ): WorkspaceAgentThreadEntry = client.call(
        op = "agentHarness.updateProposalItemAccepted",
        request = DaemonProposalItemAcceptedRequest(threadId, proposalId, itemId, accepted),
        reqSerializer = DaemonProposalItemAcceptedRequest.serializer(),
        resSerializer = WorkspaceAgentThreadEntry.serializer(),
    )

    override suspend fun discardProposal(
        threadId: ObjectId,
        proposalId: String,
    ): WorkspaceAgentThreadEntry = client.call(
        op = "agentHarness.discardProposal",
        request = DaemonProposalActionRequest(threadId, proposalId),
        reqSerializer = DaemonProposalActionRequest.serializer(),
        resSerializer = WorkspaceAgentThreadEntry.serializer(),
    )

    override suspend fun recalculateProposal(
        threadId: ObjectId,
        proposalId: String,
    ): WorkspaceAgentThreadEntry = client.call(
        op = "agentHarness.recalculateProposal",
        request = DaemonProposalActionRequest(threadId, proposalId),
        reqSerializer = DaemonProposalActionRequest.serializer(),
        resSerializer = WorkspaceAgentThreadEntry.serializer(),
    )

    override suspend fun applyProposal(
        threadId: ObjectId,
        proposalId: String,
        applyAll: Boolean,
    ): WorkspaceAgentProposalCommitOutcome = client.call(
        op = "agentHarness.applyProposal",
        request = DaemonProposalActionRequest(threadId, proposalId, applyAll),
        reqSerializer = DaemonProposalActionRequest.serializer(),
        resSerializer = WorkspaceAgentProposalCommitOutcome.serializer(),
    )

    override suspend fun applyProposalItem(
        threadId: ObjectId,
        proposalId: String,
        itemId: String,
    ): WorkspaceAgentProposalCommitOutcome = client.call(
        op = "agentHarness.applyProposalItem",
        request = DaemonProposalApplyItemRequest(threadId, proposalId, itemId),
        reqSerializer = DaemonProposalApplyItemRequest.serializer(),
        resSerializer = WorkspaceAgentProposalCommitOutcome.serializer(),
    )

    override suspend fun saveAssistantMarkdownAsNewNote(
        markdown: String,
        fallbackTitle: String,
    ): WorkspaceSaveAssistantNoteOutcome = client.call(
        op = "agentHarness.saveAssistantNote",
        request = DaemonSaveAssistantNoteRequest(markdown, fallbackTitle),
        reqSerializer = DaemonSaveAssistantNoteRequest.serializer(),
        resSerializer = WorkspaceSaveAssistantNoteOutcome.serializer(),
    )

    override suspend fun organizeNoteAsProposal(
        noteId: ObjectId,
        allowStyleOptimization: Boolean,
        backgroundSilent: Boolean,
    ): WorkspaceNoteOrganizeOutcome? = client.call(
        op = "agentHarness.organizeNoteAsProposal",
        request = DaemonOrganizeNoteRequest(noteId, allowStyleOptimization, backgroundSilent),
        reqSerializer = DaemonOrganizeNoteRequest.serializer(),
        resSerializer = DaemonNullableWrapper.serializer(WorkspaceNoteOrganizeOutcome.serializer()),
    ).value

    override suspend fun applyStandaloneProposal(
        proposal: AgentMutationProposal,
        onlyItemId: String?,
        applyAll: Boolean,
    ): WorkspaceNote = client.call(
        op = "agentHarness.applyStandaloneProposal",
        request = DaemonApplyStandaloneProposalRequest(proposal, onlyItemId, applyAll),
        reqSerializer = DaemonApplyStandaloneProposalRequest.serializer(),
        resSerializer = WorkspaceNote.serializer(),
    )

    override suspend fun compactThread(
        threadId: ObjectId,
        activeContextRefs: List<AgentContextRef>?,
    ): WorkspaceAgentThreadEntry = client.call(
        op = "agentHarness.compactThread",
        request = DaemonCompactThreadRequest(threadId, activeContextRefs),
        reqSerializer = DaemonCompactThreadRequest.serializer(),
        resSerializer = WorkspaceAgentThreadEntry.serializer(),
    )

    override suspend fun generateThreadTitle(
        threadId: ObjectId,
        expectedCurrentTitle: String?,
    ): WorkspaceAgentThreadEntry = client.call(
        op = "agentHarness.generateThreadTitle",
        request = DaemonGenerateThreadTitleRequest(threadId, expectedCurrentTitle),
        reqSerializer = DaemonGenerateThreadTitleRequest.serializer(),
        resSerializer = WorkspaceAgentThreadEntry.serializer(),
    )

    override suspend fun undoAutoAppliedChange(
        threadId: ObjectId,
        changeId: String,
    ): WorkspaceAgentThreadEntry = client.call(
        op = "agentHarness.undoAutoAppliedChange",
        request = DaemonUndoAutoAppliedChangeRequest(threadId, changeId),
        reqSerializer = DaemonUndoAutoAppliedChangeRequest.serializer(),
        resSerializer = WorkspaceAgentThreadEntry.serializer(),
    )

    override suspend fun rollbackLastTurn(
        threadId: ObjectId,
    ): WorkspaceAgentTurnRollbackOutcome = client.call(
        op = "agentHarness.rollbackLastTurn",
        request = DaemonObjectIdRequest(threadId),
        reqSerializer = DaemonObjectIdRequest.serializer(),
        resSerializer = WorkspaceAgentTurnRollbackOutcome.serializer(),
    )
}

/**
 * 桌面瘦客户端的服务器双向同步与冲突恢复 RPC 代理实现。
 */
internal class DaemonServerRecoveryGateway(
    /** Daemon 回环 RPC 客户端。 */
    private val client: DaemonRpcHttpClient,
) : WorkspaceServerRecoveryGateway {
    override suspend fun conflicts(): List<WorkspaceSyncConflict> =
        client.call("serverRecovery.conflicts", ListSerializer(WorkspaceSyncConflict.serializer()))

    override suspend fun resolveConflict(
        conflictId: String,
        useRemote: Boolean,
        expectedRevision: ObjectRevision,
        fieldId: String?,
    ) {
        client.callUnit(
            op = "serverRecovery.resolveConflict",
            request = DaemonResolveConflictRequest(conflictId, useRemote, expectedRevision, fieldId),
            reqSerializer = DaemonResolveConflictRequest.serializer(),
        )
    }

    override suspend fun prepareCreation(serverUrl: String, pin: String?): WorkspacePreparedCreation =
        client.call(
            op = "serverRecovery.prepareCreation",
            request = DaemonServerPrepareCreationRequest(serverUrl, pin),
            reqSerializer = DaemonServerPrepareCreationRequest.serializer(),
            resSerializer = WorkspacePreparedCreation.serializer(),
        )

    override suspend fun status(): WorkspaceServerRecoveryStatus? = client.call(
        op = "serverRecovery.status",
        resSerializer = DaemonNullableWrapper.serializer(WorkspaceServerRecoveryStatus.serializer()),
    ).value

    override suspend fun publish(
        serverUrl: String,
        bootstrapToken: String,
        recoveryKeyText: String,
    ): WorkspaceServerRecoveryStatus = client.call(
        op = "serverRecovery.publish",
        request = DaemonServerPublishRequest(serverUrl, bootstrapToken, recoveryKeyText),
        reqSerializer = DaemonServerPublishRequest.serializer(),
        resSerializer = WorkspaceServerRecoveryStatus.serializer(),
    )

    override suspend fun updateIfChanged(): WorkspaceServerRecoveryStatus? = client.call(
        op = "serverRecovery.updateIfChanged",
        resSerializer = DaemonNullableWrapper.serializer(WorkspaceServerRecoveryStatus.serializer()),
    ).value

    override suspend fun useLocalMode(): WorkspaceServerRecoveryStatus? = client.call(
        op = "serverRecovery.useLocalMode",
        resSerializer = DaemonNullableWrapper.serializer(WorkspaceServerRecoveryStatus.serializer()),
    ).value

    override suspend fun restore(
        serverUrl: String,
        recoveryKeyText: String,
        pin: String?,
    ): WorkspaceOpenResult? = client.call(
        op = "serverRecovery.restore",
        request = DaemonServerRestoreRequest(serverUrl, recoveryKeyText, pin),
        reqSerializer = DaemonServerRestoreRequest.serializer(),
        resSerializer = DaemonNullableWrapper.serializer(WorkspaceOpenResult.serializer()),
    ).value
}

/**
 * 桌面瘦客户端的链接快捷创建、刷新与撤销 RPC 代理实现。
 */
internal class DaemonLinkGateway(
    /** Daemon 回环 RPC 客户端。 */
    private val client: DaemonRpcHttpClient,
) : WorkspaceLinkGateway {
    override suspend fun create(request: CreateLinkNoteRequest): CreateLinkNoteResult =
        client.call(
            op = "links.create",
            request = request,
            reqSerializer = CreateLinkNoteRequest.serializer(),
            resSerializer = CreateLinkNoteResult.serializer(),
        )

    override suspend fun refresh(noteId: ObjectId): WorkspaceNote =
        client.call(
            op = "links.refresh",
            request = DaemonObjectIdRequest(noteId),
            reqSerializer = DaemonObjectIdRequest.serializer(),
            resSerializer = WorkspaceNote.serializer(),
        )

    override suspend fun undo(context: LinkCreationUndo): LinkCreationUndoResult =
        client.call(
            op = "links.undo",
            request = context,
            reqSerializer = LinkCreationUndo.serializer(),
            resSerializer = LinkCreationUndoResult.serializer(),
        )
}

/**
 * 桌面瘦客户端的常驻 Daemon 状态查询、外部 Agent 凭据管理与安全配置 RPC 代理实现。
 */
internal class DaemonManagementGateway(
    /** Daemon 回环 RPC 客户端。 */
    private val client: DaemonRpcHttpClient,
) : WorkspaceDaemonManagementGateway {
    override suspend fun status(): WorkspaceDaemonStatus = client.fetchStatus()

    override suspend fun listGrants(): List<WorkspaceExternalAgentGrant> =
        client.call("daemon.listGrants", ListSerializer(WorkspaceExternalAgentGrant.serializer()))

    override suspend fun createGrant(
        request: WorkspaceExternalAgentGrantCreateRequest,
    ): WorkspaceExternalAgentGrantCreated = client.call(
        op = "daemon.createGrant",
        request = request,
        reqSerializer = WorkspaceExternalAgentGrantCreateRequest.serializer(),
        resSerializer = WorkspaceExternalAgentGrantCreated.serializer(),
    )

    override suspend fun revokeGrant(principalId: String) {
        client.callUnit("daemon.revokeGrant", DaemonStringIdRequest(principalId), DaemonStringIdRequest.serializer())
    }

    override suspend fun updateConfig(config: WorkspaceDaemonConfigUpdate): WorkspaceDaemonStatus =
        client.call(
            op = "daemon.updateConfig",
            request = config,
            reqSerializer = WorkspaceDaemonConfigUpdate.serializer(),
            resSerializer = WorkspaceDaemonStatus.serializer(),
        )

    override suspend fun shutdownDaemon() {
        client.requestShutdown()
    }
}
