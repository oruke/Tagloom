package com.oruke.tagloom.daemon

import com.oruke.tagloom.core.model.DatabaseDefinition
import com.oruke.tagloom.core.model.Note
import com.oruke.tagloom.core.model.ObjectId
import com.oruke.tagloom.core.model.ObjectRevision
import com.oruke.tagloom.core.model.PropertyDefinition
import com.oruke.tagloom.core.model.SavedQuery
import com.oruke.tagloom.core.model.TagDefinition
import com.oruke.tagloom.core.model.TagId
import com.oruke.tagloom.core.model.ViewDefinition
import com.oruke.tagloom.platform.WorkspaceAgentConfigGateway
import com.oruke.tagloom.platform.WorkspaceAgentHarnessGateway
import com.oruke.tagloom.platform.WorkspaceDaemonManagementGateway
import com.oruke.tagloom.platform.WorkspaceDatabaseCatalog
import com.oruke.tagloom.platform.WorkspaceDatabaseDefinition
import com.oruke.tagloom.platform.WorkspaceGateway
import com.oruke.tagloom.platform.WorkspaceLinkGateway
import com.oruke.tagloom.platform.WorkspaceMasterKeyRotationResult
import com.oruke.tagloom.platform.WorkspaceNote
import com.oruke.tagloom.platform.WorkspaceOpenResult
import com.oruke.tagloom.platform.WorkspacePreparedCreation
import com.oruke.tagloom.platform.WorkspacePropertyDefinition
import com.oruke.tagloom.platform.WorkspaceRecentWorkspace
import com.oruke.tagloom.platform.WorkspaceSavedQuery
import com.oruke.tagloom.platform.WorkspaceServerRecoveryGateway
import com.oruke.tagloom.platform.WorkspaceTagDefinition
import com.oruke.tagloom.platform.WorkspaceViewDefinition
import com.oruke.tagloom.workspace.WorkspaceDocumentAccess
import com.oruke.tagloom.workspace.createDesktopDocumentAccess
import java.security.SecureRandom
import java.time.Instant
import java.util.Base64
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.runBlocking

/**
 * 桌面 GUI 瘦客户端使用的 [WorkspaceGateway] 实现，所有权威工作区读写均通过本机回环 owner 通道转发至唯一 `tagloom-daemon`。
 *
 * GUI 进程不直接持有工作区目录单写入者租约、主密钥或 SQLCipher 句柄，仅在本地弹出系统目录/文件选择器并将选定路径交给 Daemon 执行。
 */
class DaemonWorkspaceGateway(
    /** 与本机 `tagloom-daemon` 通讯的 owner 回环 HTTP + SSE 客户端。 */
    private val client: DaemonRpcHttpClient,
    /** 仅在 GUI 进程使用的原生系统文件/目录选择器。 */
    private val documents: WorkspaceDocumentAccess = createDesktopDocumentAccess(),
) : WorkspaceGateway {
    /** 本地安全随机源，用于生成不含路径或标题语义的不透明 ID。 */
    private val secureRandom = SecureRandom()

    override val links: WorkspaceLinkGateway = DaemonLinkGateway(client)

    override val serverRecovery: WorkspaceServerRecoveryGateway = DaemonServerRecoveryGateway(client)

    override val agentConfig: WorkspaceAgentConfigGateway = DaemonAgentConfigGateway(client)

    override val agentHarness: WorkspaceAgentHarnessGateway = DaemonAgentHarnessGateway(client)

    override val daemonManagement: WorkspaceDaemonManagementGateway = DaemonManagementGateway(client)

    override val externalChanges: Flow<Unit> = client.workspaceChangeEvents()

    override fun createOpaqueId(purpose: String): String {
        val bytes = ByteArray(16).also(secureRandom::nextBytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    override fun currentUtcTimestamp(): String = Instant.now().toString()

    override suspend fun recentWorkspaceOrNull(): WorkspaceRecentWorkspace? = client.call(
        op = "workspace.recentWorkspaceOrNull",
        resSerializer = DaemonNullableWrapper.serializer(WorkspaceRecentWorkspace.serializer()),
    ).value

    override suspend fun reload(): WorkspaceOpenResult? = client.call(
        op = "workspace.reload",
        resSerializer = DaemonNullableWrapper.serializer(WorkspaceOpenResult.serializer()),
    ).value

    override suspend fun openRecentWorkspace(): WorkspaceOpenResult = client.call(
        op = "workspace.openRecentWorkspace",
        resSerializer = WorkspaceOpenResult.serializer(),
    )

    override suspend fun unlockRecentWorkspace(pin: String): WorkspaceOpenResult = client.call(
        op = "workspace.unlockRecentWorkspace",
        request = DaemonPinRequest(pin = pin),
        reqSerializer = DaemonPinRequest.serializer(),
        resSerializer = WorkspaceOpenResult.serializer(),
    )

    override suspend fun prepareCreation(pin: String?): WorkspacePreparedCreation? {
        val dir = documents.creationDirectory() ?: return null
        return client.call(
            op = "workspace.prepareCreationAt",
            request = DaemonPrepareCreationAtRequest(rootPath = dir.toAbsolutePath().toString(), pin = pin),
            reqSerializer = DaemonPrepareCreationAtRequest.serializer(),
            resSerializer = WorkspacePreparedCreation.serializer(),
        )
    }

    override suspend fun confirmCreation(): WorkspaceOpenResult = client.call(
        op = "workspace.confirmCreation",
        resSerializer = WorkspaceOpenResult.serializer(),
    )

    override fun cancelCreation() {
        runBlocking { runCatching { client.callUnit("workspace.cancelCreation") } }
    }

    override suspend fun unlockWithRecovery(
        recoveryKeyText: String,
        pin: String?,
    ): WorkspaceOpenResult? {
        val dir = documents.recoveryDirectory() ?: return null
        return client.call(
            op = "workspace.unlockWithRecoveryAt",
            request = DaemonUnlockWithRecoveryAtRequest(
                rootPath = dir.toAbsolutePath().toString(),
                recoveryKeyText = recoveryKeyText,
                pin = pin,
            ),
            reqSerializer = DaemonUnlockWithRecoveryAtRequest.serializer(),
            resSerializer = WorkspaceOpenResult.serializer(),
        )
    }

    override suspend fun createBackup(): Boolean = documents.exportBackup { destination ->
        client.callUnit(
            op = "workspace.createBackupAt",
            request = DaemonCreateBackupAtRequest(destinationPath = destination.toAbsolutePath().toString()),
            reqSerializer = DaemonCreateBackupAtRequest.serializer(),
        )
    }

    override suspend fun restoreBackup(
        recoveryKeyText: String,
        pin: String?,
    ): WorkspaceOpenResult? = documents.importBackup { archive, target ->
        client.call(
            op = "workspace.restoreBackupAt",
            request = DaemonRestoreBackupAtRequest(
                archivePath = archive.toAbsolutePath().toString(),
                targetPath = target.toAbsolutePath().toString(),
                recoveryKeyText = recoveryKeyText,
                pin = pin,
            ),
            reqSerializer = DaemonRestoreBackupAtRequest.serializer(),
            resSerializer = WorkspaceOpenResult.serializer(),
        )
    }

    override suspend fun enablePin(pin: String) {
        client.callUnit("workspace.enablePin", DaemonPinRequest(pin = pin), DaemonPinRequest.serializer())
    }

    override suspend fun changePin(currentPin: String, newPin: String) {
        client.callUnit(
            op = "workspace.changePin",
            request = DaemonChangePinRequest(currentPin = currentPin, newPin = newPin),
            reqSerializer = DaemonChangePinRequest.serializer(),
        )
    }

    override suspend fun disablePin(currentPin: String) {
        client.callUnit("workspace.disablePin", DaemonPinRequest(pin = currentPin), DaemonPinRequest.serializer())
    }

    override suspend fun rotateMasterKey(currentPin: String?): WorkspaceMasterKeyRotationResult = client.call(
        op = "workspace.rotateMasterKey",
        request = DaemonPinRequest(pin = currentPin),
        reqSerializer = DaemonPinRequest.serializer(),
        resSerializer = WorkspaceMasterKeyRotationResult.serializer(),
    )

    override suspend fun saveNote(
        objectId: ObjectId?,
        note: Note,
        expectedRevision: ObjectRevision?,
    ): WorkspaceNote = client.call(
        op = "workspace.saveNote",
        request = DaemonSaveNoteRequest(objectId = objectId, note = note, expectedRevision = expectedRevision),
        reqSerializer = DaemonSaveNoteRequest.serializer(),
        resSerializer = WorkspaceNote.serializer(),
    )

    override suspend fun deleteNote(objectId: ObjectId) {
        client.callUnit("workspace.deleteNote", DaemonObjectIdRequest(objectId), DaemonObjectIdRequest.serializer())
    }

    override suspend fun saveQuery(query: SavedQuery): WorkspaceSavedQuery = client.call(
        op = "workspace.saveQuery",
        request = query,
        reqSerializer = SavedQuery.serializer(),
        resSerializer = WorkspaceSavedQuery.serializer(),
    )

    override suspend fun saveTagDefinition(definition: TagDefinition): WorkspaceTagDefinition = client.call(
        op = "workspace.saveTagDefinition",
        request = definition,
        reqSerializer = TagDefinition.serializer(),
        resSerializer = WorkspaceTagDefinition.serializer(),
    )

    override suspend fun deleteTagDefinition(tagId: TagId) {
        client.callUnit("workspace.deleteTagDefinition", DaemonTagIdRequest(tagId), DaemonTagIdRequest.serializer())
    }

    override suspend fun savePropertyDefinition(definition: PropertyDefinition): WorkspacePropertyDefinition = client.call(
        op = "workspace.savePropertyDefinition",
        request = definition,
        reqSerializer = PropertyDefinition.serializer(),
        resSerializer = WorkspacePropertyDefinition.serializer(),
    )

    override suspend fun createDatabase(
        database: DatabaseDefinition,
        initialView: ViewDefinition,
    ): WorkspaceDatabaseCatalog = client.call(
        op = "workspace.createDatabase",
        request = DaemonCreateDatabaseRequest(database = database, initialView = initialView),
        reqSerializer = DaemonCreateDatabaseRequest.serializer(),
        resSerializer = WorkspaceDatabaseCatalog.serializer(),
    )

    override suspend fun saveDatabaseDefinition(definition: DatabaseDefinition): WorkspaceDatabaseDefinition = client.call(
        op = "workspace.saveDatabaseDefinition",
        request = definition,
        reqSerializer = DatabaseDefinition.serializer(),
        resSerializer = WorkspaceDatabaseDefinition.serializer(),
    )

    override suspend fun createViewDefinition(definition: ViewDefinition): WorkspaceViewDefinition = client.call(
        op = "workspace.createViewDefinition",
        request = definition,
        reqSerializer = ViewDefinition.serializer(),
        resSerializer = WorkspaceViewDefinition.serializer(),
    )

    override suspend fun saveViewDefinition(definition: ViewDefinition): WorkspaceViewDefinition = client.call(
        op = "workspace.saveViewDefinition",
        request = definition,
        reqSerializer = ViewDefinition.serializer(),
        resSerializer = WorkspaceViewDefinition.serializer(),
    )

    override suspend fun lock() {
        client.callUnit("workspace.lock")
    }
}
