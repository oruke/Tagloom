package com.oruke.tagloom.daemon

import com.oruke.tagloom.core.ai.AiAgentPreferences
import com.oruke.tagloom.core.ai.AiConnectionTestResult
import com.oruke.tagloom.core.ai.AiModelConfig
import com.oruke.tagloom.core.ai.AiRemoteModelInfo
import com.oruke.tagloom.core.index.BacklinkIndexHit
import com.oruke.tagloom.core.index.NoteIndexDocument
import com.oruke.tagloom.core.index.SearchIndexCheckpoint
import com.oruke.tagloom.core.index.SearchIndexHit
import com.oruke.tagloom.core.index.SearchIndexQuery
import com.oruke.tagloom.core.vector.VectorSearchHit
import com.oruke.tagloom.platform.CreateLinkNoteRequest
import com.oruke.tagloom.platform.CreateLinkNoteResult
import com.oruke.tagloom.platform.LinkCreationUndo
import com.oruke.tagloom.platform.LinkCreationUndoResult
import com.oruke.tagloom.platform.WorkspaceAgentConfigSnapshot
import com.oruke.tagloom.platform.WorkspaceAgentProposalCommitOutcome
import com.oruke.tagloom.platform.WorkspaceAgentThreadEntry
import com.oruke.tagloom.platform.WorkspaceAgentTurnRollbackOutcome
import com.oruke.tagloom.platform.WorkspaceConnectionSaveDraft
import com.oruke.tagloom.platform.WorkspaceDaemonConfigUpdate
import com.oruke.tagloom.platform.WorkspaceDaemonStatus
import com.oruke.tagloom.platform.WorkspaceExternalAgentGrant
import com.oruke.tagloom.platform.WorkspaceExternalAgentGrantCreateRequest
import com.oruke.tagloom.platform.WorkspaceExternalAgentGrantCreated
import com.oruke.tagloom.platform.WorkspaceNote
import com.oruke.tagloom.platform.WorkspaceNoteOrganizeOutcome
import com.oruke.tagloom.platform.WorkspaceOpenResult
import com.oruke.tagloom.platform.WorkspacePreparedCreation
import com.oruke.tagloom.platform.WorkspaceSaveAssistantNoteOutcome
import com.oruke.tagloom.platform.WorkspaceServerRecoveryStatus
import com.oruke.tagloom.platform.WorkspaceSyncConflict
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer

/**
 * 将本机回环 RPC 请求分发至索引/搜索、Agent 配置、Agent 会话、服务器同步、链接及 Daemon 管理子网关。
 *
 * 独立拆出以防止主路由文件膨胀，所有返回值统一序列化为 JSON 字符串。
 */
internal object TagloomDaemonSubRpcDispatcher {
    /**
     * 尝试分发子网关 RPC 操作；若 [op] 不属于子网关命名空间则返回 `null`。
     *
     * @param host 当前 Daemon 宿主。
     * @param op RPC 操作名。
     * @param body 请求体 JSON 原文。
     * @return 序列化后的 JSON 响应体；未命中操作名时为空。
     */
    suspend fun dispatch(
        host: TagloomDaemonHost,
        op: String,
        body: String,
    ): String? = when {
        op.startsWith("index.") || op.startsWith("search.") -> dispatchIndexAndSearch(host, op, body)
        op.startsWith("agentConfig.") -> dispatchAgentConfig(host, op, body)
        op.startsWith("agentHarness.") -> dispatchAgentHarness(host, op, body)
        op.startsWith("serverRecovery.") -> dispatchServerRecovery(host, op, body)
        op.startsWith("links.") -> dispatchLinks(host, op, body)
        op.startsWith("daemon.") -> dispatchDaemonManagement(host, op, body)
        else -> null
    }

    /**
     * 分发派生索引与搜索 RPC 请求。
     *
     * @param host 当前 Daemon 宿主。
     * @param op 操作名。
     * @param body 请求 JSON。
     * @return 响应 JSON。
     */
    private suspend fun dispatchIndexAndSearch(
        host: TagloomDaemonHost,
        op: String,
        body: String,
    ): String {
        val engine = host.indexAndSearch
        return when (op) {
            "index.replace" -> {
                engine.replace(daemonRpcJson.decodeFromString(NoteIndexDocument.serializer(), body))
                "{}"
            }
            "index.remove" -> {
                val req = daemonRpcJson.decodeFromString(DaemonObjectIdRequest.serializer(), body)
                engine.remove(req.objectId)
                "{}"
            }
            "index.rebuild" -> {
                val req = daemonRpcJson.decodeFromString(DaemonIndexRebuildRequest.serializer(), body)
                engine.rebuild(req.documents, req.checkpoint)
                "{}"
            }
            "index.readCheckpoint" -> daemonRpcJson.encodeToString(
                DaemonNullableWrapper.serializer(SearchIndexCheckpoint.serializer()),
                DaemonNullableWrapper(engine.readCheckpoint()),
            )
            "index.clear" -> {
                engine.clear()
                "{}"
            }
            "index.close" -> {
                engine.close()
                "{}"
            }
            "search.search" -> {
                val query = daemonRpcJson.decodeFromString(SearchIndexQuery.serializer(), body)
                daemonRpcJson.encodeToString(ListSerializer(SearchIndexHit.serializer()), engine.search(query))
            }
            "search.countExcludedByPolicy" -> {
                val query = daemonRpcJson.decodeFromString(SearchIndexQuery.serializer(), body)
                daemonRpcJson.encodeToString(
                    DaemonNullableWrapper.serializer(Int.serializer()),
                    DaemonNullableWrapper(engine.countExcludedByPolicy(query)),
                )
            }
            "search.backlinks" -> {
                val req = daemonRpcJson.decodeFromString(DaemonBacklinksRequest.serializer(), body)
                daemonRpcJson.encodeToString(
                    ListSerializer(BacklinkIndexHit.serializer()),
                    engine.backlinks(req.targetNoteId, req.targetBlockId, req.allowedAiPolicies),
                )
            }
            "search.recordMemoryAccess" -> {
                val req = daemonRpcJson.decodeFromString(DaemonRecordMemoryAccessRequest.serializer(), body)
                engine.recordMemoryAccess(req.noteIds, req.accessedAt)
                "{}"
            }
            "search.readMemoryAccessStats" -> {
                val req = daemonRpcJson.decodeFromString(DaemonReadMemoryAccessStatsRequest.serializer(), body)
                val stats = engine.readMemoryAccessStats(req.noteIds).mapKeys { (id, _) -> id.value }
                daemonRpcJson.encodeToString(
                    DaemonReadMemoryAccessStatsResponse.serializer(),
                    DaemonReadMemoryAccessStatsResponse(stats),
                )
            }
            "search.upsertNoteVectors" -> {
                val req = daemonRpcJson.decodeFromString(DaemonUpsertNoteVectorsRequest.serializer(), body)
                engine.upsertNoteVectors(req.noteId, req.modelFingerprint, req.vectors)
                "{}"
            }
            "search.removeNoteVectors" -> {
                val req = daemonRpcJson.decodeFromString(DaemonObjectIdRequest.serializer(), body)
                engine.removeNoteVectors(req.objectId)
                "{}"
            }
            "search.readNoteVectorHashes" -> {
                val req = daemonRpcJson.decodeFromString(DaemonReadVectorHashesRequest.serializer(), body)
                val hashes = engine.readNoteVectorHashes(req.noteId, req.modelFingerprint).mapKeys { (id, _) -> id.value }
                daemonRpcJson.encodeToString(MapSerializer(String.serializer(), String.serializer()), hashes)
            }
            "search.pruneVectorsForModel" -> {
                val req = daemonRpcJson.decodeFromString(DaemonNullableWrapper.serializer(String.serializer()), body)
                engine.pruneVectorsForModel(req.value)
                "{}"
            }
            "search.searchVectors" -> {
                val req = daemonRpcJson.decodeFromString(DaemonSearchVectorsRequest.serializer(), body)
                daemonRpcJson.encodeToString(
                    ListSerializer(VectorSearchHit.serializer()),
                    engine.searchVectors(
                        queryVector = req.queryVector.toFloatArray(),
                        modelFingerprint = req.modelFingerprint,
                        limit = req.limit,
                        allowedNoteIds = req.allowedNoteIds,
                        allowedAiPolicies = req.allowedAiPolicies,
                    ),
                )
            }
            else -> throw IllegalArgumentException("未知的索引/搜索 RPC 操作：$op")
        }
    }

    /**
     * 分发 Agent 与模型配置 RPC 请求。
     *
     * @param host 当前 Daemon 宿主。
     * @param op 操作名。
     * @param body 请求 JSON。
     * @return 响应 JSON。
     */
    private suspend fun dispatchAgentConfig(
        host: TagloomDaemonHost,
        op: String,
        body: String,
    ): String {
        val cfg = host.gateway.agentConfig
        return when (op) {
            "agentConfig.load" -> daemonRpcJson.encodeToString(WorkspaceAgentConfigSnapshot.serializer(), cfg.load())
            "agentConfig.saveConnection" -> {
                val draft = daemonRpcJson.decodeFromString(WorkspaceConnectionSaveDraft.serializer(), body)
                daemonRpcJson.encodeToString(WorkspaceAgentConfigSnapshot.serializer(), cfg.saveConnection(draft))
            }
            "agentConfig.deleteConnection" -> {
                val req = daemonRpcJson.decodeFromString(DaemonStringIdRequest.serializer(), body)
                daemonRpcJson.encodeToString(WorkspaceAgentConfigSnapshot.serializer(), cfg.deleteConnection(req.id))
            }
            "agentConfig.saveModel" -> {
                val model = daemonRpcJson.decodeFromString(AiModelConfig.serializer(), body)
                daemonRpcJson.encodeToString(WorkspaceAgentConfigSnapshot.serializer(), cfg.saveModel(model))
            }
            "agentConfig.importRemoteModels" -> {
                val req = daemonRpcJson.decodeFromString(DaemonImportRemoteModelsRequest.serializer(), body)
                daemonRpcJson.encodeToString(
                    WorkspaceAgentConfigSnapshot.serializer(),
                    cfg.importRemoteModels(req.connectionId, req.remoteModels),
                )
            }
            "agentConfig.deleteModel" -> {
                val req = daemonRpcJson.decodeFromString(DaemonStringIdRequest.serializer(), body)
                daemonRpcJson.encodeToString(WorkspaceAgentConfigSnapshot.serializer(), cfg.deleteModel(req.id))
            }
            "agentConfig.savePreferences" -> {
                val prefs = daemonRpcJson.decodeFromString(AiAgentPreferences.serializer(), body)
                daemonRpcJson.encodeToString(WorkspaceAgentConfigSnapshot.serializer(), cfg.savePreferences(prefs))
            }
            "agentConfig.saveWebSearchApiKey" -> {
                val req = daemonRpcJson.decodeFromString(DaemonSaveWebSearchApiKeyRequest.serializer(), body)
                daemonRpcJson.encodeToString(
                    WorkspaceAgentConfigSnapshot.serializer(),
                    cfg.saveWebSearchApiKey(req.newApiKeyInput, req.clearSaved),
                )
            }
            "agentConfig.testConnection" -> {
                val draft = daemonRpcJson.decodeFromString(WorkspaceConnectionSaveDraft.serializer(), body)
                daemonRpcJson.encodeToString(AiConnectionTestResult.serializer(), cfg.testConnection(draft))
            }
            "agentConfig.fetchRemoteModels" -> {
                val req = daemonRpcJson.decodeFromString(DaemonStringIdRequest.serializer(), body)
                daemonRpcJson.encodeToString(ListSerializer(AiRemoteModelInfo.serializer()), cfg.fetchRemoteModels(req.id))
            }
            "agentConfig.probeModelToolCalling" -> {
                val req = daemonRpcJson.decodeFromString(DaemonStringIdRequest.serializer(), body)
                val (probe, snapshot) = cfg.probeModelToolCalling(req.id)
                daemonRpcJson.encodeToString(DaemonToolProbeResponse.serializer(), DaemonToolProbeResponse(probe, snapshot))
            }
            else -> throw IllegalArgumentException("未知的 Agent 配置 RPC 操作：$op")
        }
    }

    /**
     * 分发内置 Agent 会话与提案管理 RPC 请求（流式 `runTurn` 由独立 SSE 路由处理）。
     *
     * @param host 当前 Daemon 宿主。
     * @param op 操作名。
     * @param body 请求 JSON。
     * @return 响应 JSON。
     */
    private suspend fun dispatchAgentHarness(
        host: TagloomDaemonHost,
        op: String,
        body: String,
    ): String {
        val harness = host.gateway.agentHarness
        return when (op) {
            "agentHarness.listThreads" -> daemonRpcJson.encodeToString(
                ListSerializer(WorkspaceAgentThreadEntry.serializer()),
                harness.listThreads(),
            )
            "agentHarness.createThread" -> {
                val req = daemonRpcJson.decodeFromString(DaemonCreateThreadRequest.serializer(), body)
                daemonRpcJson.encodeToString(
                    WorkspaceAgentThreadEntry.serializer(),
                    harness.createThread(
                        incognito = req.incognito,
                        selectedModelId = req.selectedModelId,
                        thinkingEffort = req.thinkingEffort,
                        retrievalScope = req.retrievalScope,
                        initialContextRefs = req.initialContextRefs,
                        initialTitle = req.initialTitle,
                        writeMode = req.writeMode,
                        boundNoteId = req.boundNoteId,
                    ),
                )
            }
            "agentHarness.updateThreadState" -> {
                val req = daemonRpcJson.decodeFromString(DaemonUpdateThreadStateRequest.serializer(), body)
                daemonRpcJson.encodeToString(
                    WorkspaceAgentThreadEntry.serializer(),
                    harness.updateThreadState(
                        threadId = req.threadId,
                        title = req.title,
                        archived = req.archived,
                        selectedModelId = req.selectedModelId,
                        updateSelectedModel = req.updateSelectedModel,
                        thinkingEffort = req.thinkingEffort,
                        retrievalScope = req.retrievalScope,
                        activeContextRefs = req.activeContextRefs,
                        writeMode = req.writeMode,
                    ),
                )
            }
            "agentHarness.deleteThread" -> {
                val req = daemonRpcJson.decodeFromString(DaemonObjectIdRequest.serializer(), body)
                harness.deleteThread(req.objectId)
                "{}"
            }
            "agentHarness.evaluateCitations" -> {
                val req = daemonRpcJson.decodeFromString(DaemonEvaluateCitationsRequest.serializer(), body)
                val map = harness.evaluateCitations(req.entries).mapKeys { (idx, _) -> idx.toString() }
                daemonRpcJson.encodeToString(
                    DaemonEvaluateCitationsResponse.serializer(),
                    DaemonEvaluateCitationsResponse(map),
                )
            }
            "agentHarness.updateProposalItemAccepted" -> {
                val req = daemonRpcJson.decodeFromString(DaemonProposalItemAcceptedRequest.serializer(), body)
                daemonRpcJson.encodeToString(
                    WorkspaceAgentThreadEntry.serializer(),
                    harness.updateProposalItemAccepted(req.threadId, req.proposalId, req.itemId, req.accepted),
                )
            }
            "agentHarness.discardProposal" -> {
                val req = daemonRpcJson.decodeFromString(DaemonProposalActionRequest.serializer(), body)
                daemonRpcJson.encodeToString(
                    WorkspaceAgentThreadEntry.serializer(),
                    harness.discardProposal(req.threadId, req.proposalId),
                )
            }
            "agentHarness.recalculateProposal" -> {
                val req = daemonRpcJson.decodeFromString(DaemonProposalActionRequest.serializer(), body)
                daemonRpcJson.encodeToString(
                    WorkspaceAgentThreadEntry.serializer(),
                    harness.recalculateProposal(req.threadId, req.proposalId),
                )
            }
            "agentHarness.applyProposal" -> {
                val req = daemonRpcJson.decodeFromString(DaemonProposalActionRequest.serializer(), body)
                daemonRpcJson.encodeToString(
                    WorkspaceAgentProposalCommitOutcome.serializer(),
                    harness.applyProposal(req.threadId, req.proposalId, req.applyAll),
                )
            }
            "agentHarness.applyProposalItem" -> {
                val req = daemonRpcJson.decodeFromString(DaemonProposalApplyItemRequest.serializer(), body)
                daemonRpcJson.encodeToString(
                    WorkspaceAgentProposalCommitOutcome.serializer(),
                    harness.applyProposalItem(req.threadId, req.proposalId, req.itemId),
                )
            }
            "agentHarness.saveAssistantNote" -> {
                val req = daemonRpcJson.decodeFromString(DaemonSaveAssistantNoteRequest.serializer(), body)
                daemonRpcJson.encodeToString(
                    WorkspaceSaveAssistantNoteOutcome.serializer(),
                    harness.saveAssistantMarkdownAsNewNote(req.markdown, req.fallbackTitle),
                )
            }
            "agentHarness.organizeNoteAsProposal" -> {
                val req = daemonRpcJson.decodeFromString(DaemonOrganizeNoteRequest.serializer(), body)
                daemonRpcJson.encodeToString(
                    DaemonNullableWrapper.serializer(WorkspaceNoteOrganizeOutcome.serializer()),
                    DaemonNullableWrapper(
                        harness.organizeNoteAsProposal(
                            noteId = req.noteId,
                            allowStyleOptimization = req.allowStyleOptimization,
                            backgroundSilent = req.backgroundSilent,
                        ),
                    ),
                )
            }
            "agentHarness.applyStandaloneProposal" -> {
                val req = daemonRpcJson.decodeFromString(DaemonApplyStandaloneProposalRequest.serializer(), body)
                daemonRpcJson.encodeToString(
                    WorkspaceNote.serializer(),
                    harness.applyStandaloneProposal(req.proposal, req.onlyItemId, req.applyAll),
                )
            }
            "agentHarness.compactThread" -> {
                val req = daemonRpcJson.decodeFromString(DaemonCompactThreadRequest.serializer(), body)
                daemonRpcJson.encodeToString(
                    WorkspaceAgentThreadEntry.serializer(),
                    harness.compactThread(req.threadId, req.activeContextRefs),
                )
            }
            "agentHarness.generateThreadTitle" -> {
                val req = daemonRpcJson.decodeFromString(DaemonGenerateThreadTitleRequest.serializer(), body)
                daemonRpcJson.encodeToString(
                    WorkspaceAgentThreadEntry.serializer(),
                    harness.generateThreadTitle(req.threadId, req.expectedCurrentTitle),
                )
            }
            "agentHarness.undoAutoAppliedChange" -> {
                val req = daemonRpcJson.decodeFromString(DaemonUndoAutoAppliedChangeRequest.serializer(), body)
                daemonRpcJson.encodeToString(
                    WorkspaceAgentThreadEntry.serializer(),
                    harness.undoAutoAppliedChange(req.threadId, req.changeId),
                )
            }
            "agentHarness.rollbackLastTurn" -> {
                val req = daemonRpcJson.decodeFromString(DaemonObjectIdRequest.serializer(), body)
                daemonRpcJson.encodeToString(
                    WorkspaceAgentTurnRollbackOutcome.serializer(),
                    harness.rollbackLastTurn(req.objectId),
                )
            }
            else -> throw IllegalArgumentException("未知的 Agent 会话 RPC 操作：$op")
        }
    }

    /**
     * 分发服务器双向同步与冲突恢复 RPC 请求。
     *
     * @param host 当前 Daemon 宿主。
     * @param op 操作名。
     * @param body 请求 JSON。
     * @return 响应 JSON。
     */
    private suspend fun dispatchServerRecovery(
        host: TagloomDaemonHost,
        op: String,
        body: String,
    ): String {
        val recovery = host.gateway.serverRecovery
        return when (op) {
            "serverRecovery.conflicts" -> daemonRpcJson.encodeToString(
                ListSerializer(WorkspaceSyncConflict.serializer()),
                recovery.conflicts(),
            )
            "serverRecovery.resolveConflict" -> {
                val req = daemonRpcJson.decodeFromString(DaemonResolveConflictRequest.serializer(), body)
                recovery.resolveConflict(req.conflictId, req.useRemote, req.expectedRevision, req.fieldId)
                "{}"
            }
            "serverRecovery.prepareCreation" -> {
                val req = daemonRpcJson.decodeFromString(DaemonServerPrepareCreationRequest.serializer(), body)
                daemonRpcJson.encodeToString(
                    WorkspacePreparedCreation.serializer(),
                    recovery.prepareCreation(req.serverUrl, req.pin),
                )
            }
            "serverRecovery.status" -> daemonRpcJson.encodeToString(
                DaemonNullableWrapper.serializer(WorkspaceServerRecoveryStatus.serializer()),
                DaemonNullableWrapper(recovery.status()),
            )
            "serverRecovery.publish" -> {
                val req = daemonRpcJson.decodeFromString(DaemonServerPublishRequest.serializer(), body)
                daemonRpcJson.encodeToString(
                    WorkspaceServerRecoveryStatus.serializer(),
                    recovery.publish(req.serverUrl, req.bootstrapToken, req.recoveryKeyText),
                )
            }
            "serverRecovery.updateIfChanged" -> daemonRpcJson.encodeToString(
                DaemonNullableWrapper.serializer(WorkspaceServerRecoveryStatus.serializer()),
                DaemonNullableWrapper(recovery.updateIfChanged()),
            )
            "serverRecovery.useLocalMode" -> daemonRpcJson.encodeToString(
                DaemonNullableWrapper.serializer(WorkspaceServerRecoveryStatus.serializer()),
                DaemonNullableWrapper(recovery.useLocalMode()),
            )
            "serverRecovery.restore" -> {
                val req = daemonRpcJson.decodeFromString(DaemonServerRestoreRequest.serializer(), body)
                daemonRpcJson.encodeToString(
                    DaemonNullableWrapper.serializer(WorkspaceOpenResult.serializer()),
                    DaemonNullableWrapper(recovery.restore(req.serverUrl, req.recoveryKeyText, req.pin)),
                )
            }
            else -> throw IllegalArgumentException("未知的服务器同步 RPC 操作：$op")
        }
    }

    /**
     * 分发链接卡片创建、刷新与撤销 RPC 请求。
     *
     * @param host 当前 Daemon 宿主。
     * @param op 操作名。
     * @param body 请求 JSON。
     * @return 响应 JSON。
     */
    private suspend fun dispatchLinks(
        host: TagloomDaemonHost,
        op: String,
        body: String,
    ): String {
        val links = host.gateway.links
        return when (op) {
            "links.create" -> {
                val req = daemonRpcJson.decodeFromString(CreateLinkNoteRequest.serializer(), body)
                daemonRpcJson.encodeToString(CreateLinkNoteResult.serializer(), links.create(req))
            }
            "links.refresh" -> {
                val req = daemonRpcJson.decodeFromString(DaemonObjectIdRequest.serializer(), body)
                daemonRpcJson.encodeToString(WorkspaceNote.serializer(), links.refresh(req.objectId))
            }
            "links.undo" -> {
                val undo = daemonRpcJson.decodeFromString(LinkCreationUndo.serializer(), body)
                daemonRpcJson.encodeToString(LinkCreationUndoResult.serializer(), links.undo(undo))
            }
            else -> throw IllegalArgumentException("未知的链接 RPC 操作：$op")
        }
    }

    /**
     * 分发常驻 Daemon 管理与外部 Agent 持久凭据管理 RPC 请求。
     *
     * @param host 当前 Daemon 宿主。
     * @param op 操作名。
     * @param body 请求 JSON。
     * @return 响应 JSON。
     */
    private suspend fun dispatchDaemonManagement(
        host: TagloomDaemonHost,
        op: String,
        body: String,
    ): String = when (op) {
        "daemon.status" -> daemonRpcJson.encodeToString(WorkspaceDaemonStatus.serializer(), host.daemonStatus())
        "daemon.listGrants" -> daemonRpcJson.encodeToString(
            ListSerializer(WorkspaceExternalAgentGrant.serializer()),
            host.listGrants(),
        )
        "daemon.createGrant" -> {
            val req = daemonRpcJson.decodeFromString(WorkspaceExternalAgentGrantCreateRequest.serializer(), body)
            daemonRpcJson.encodeToString(WorkspaceExternalAgentGrantCreated.serializer(), host.createGrant(req))
        }
        "daemon.revokeGrant" -> {
            val req = daemonRpcJson.decodeFromString(DaemonStringIdRequest.serializer(), body)
            host.revokeGrant(req.id)
            "{}"
        }
        "daemon.updateConfig" -> {
            val req = daemonRpcJson.decodeFromString(WorkspaceDaemonConfigUpdate.serializer(), body)
            daemonRpcJson.encodeToString(WorkspaceDaemonStatus.serializer(), host.updateConfig(req))
        }
        else -> throw IllegalArgumentException("未知的 Daemon 管理 RPC 操作：$op")
    }
}
