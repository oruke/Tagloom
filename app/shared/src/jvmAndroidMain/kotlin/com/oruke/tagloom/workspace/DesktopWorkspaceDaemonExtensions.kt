package com.oruke.tagloom.workspace

import com.oruke.tagloom.filesystem.jvm.crypto.LibsodiumCryptoProvider
import com.oruke.tagloom.platform.WorkspaceOpenResult
import com.oruke.tagloom.platform.WorkspacePreparedCreation
import java.nio.file.Path
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 为常驻无头 `tagloom-daemon` 提供无需 AWT 文件选择弹窗的显式路径工作区生命周期扩展。
 */

/**
 * 装配供常驻 `tagloom-daemon` 或隔离集成测试独占使用的 [DesktopWorkspaceGateway] 实例。
 *
 * @param registryFile 本机工作区访问登记文件路径（默认使用当前用户私有登记文件）。
 * @return 独立工作区网关实例。
 */
fun createDesktopWorkspaceGateway(
    registryFile: Path = DesktopWorkspaceAccessPaths.defaultRegistryFile(),
): DesktopWorkspaceGateway {
    val cryptoProvider = LibsodiumCryptoProvider()
    val normalizedParent = registryFile.toAbsolutePath().normalize().parent
    return DesktopWorkspaceGateway(
        manager = DesktopWorkspaceManager(cryptoProvider = cryptoProvider),
        localAccessService = DesktopWorkspaceLocalAccessService(
            accessStore = DesktopWorkspaceAccessStore(
                registryFile = registryFile,
                cryptoProvider = cryptoProvider,
            ),
        ),
        recoveryAccessDirectory = normalizedParent.resolve("server-recovery"),
    )
}

/**
 * 返回当前操作系统用户私有目录下的默认 `tagloom-daemon` 状态与配置目录（不参与工作区同步）。
 *
 * @return 可通过环境变量 `TAGLOOM_DAEMON_HOME` 覆盖的本机私有目录路径。
 */
fun defaultTagloomDaemonDirectory(): Path {
    val override = System.getenv("TAGLOOM_DAEMON_HOME")?.trim().orEmpty()
    if (override.isNotEmpty()) return Path.of(override)
    return DesktopWorkspaceAccessPaths.defaultRegistryFile().parent.resolve("daemon")
}

/**
 * 复用当前桌面平台的本机凭据保护器（Windows 为 DPAPI）加密保存 Daemon 私有字节材料。
 *
 * 在非 Windows 或未装配系统保护器的桌面环境下安全回退为透明字节（调用方仍须限制文件权限为仅当前用户可读）。
 *
 * @param purpose 绑定认证上下文的固定用途标识。
 * @param plaintext 待保护字节。
 * @return 带前缀头的受保护字节数组。
 */
fun protectDesktopDaemonBytes(purpose: String, plaintext: ByteArray): ByteArray {
    val aad = "tagloom-daemon:$purpose".toByteArray(Charsets.UTF_8)
    return runCatching {
        val protected = platformWorkspaceCredentialProtector().protect(plaintext, aad)
        byteArrayOf(0x01) + protected
    }.getOrElse {
        byteArrayOf(0x00) + plaintext.copyOf()
    }
}

/**
 * 解开由 [protectDesktopDaemonBytes] 封装的 Daemon 私有字节材料。
 *
 * @param purpose 与保护阶段一致的用途标识。
 * @param payload 磁盘读取的受保护字节数组。
 * @return 明文字节数组。
 */
fun unprotectDesktopDaemonBytes(purpose: String, payload: ByteArray): ByteArray {
    if (payload.isEmpty()) return ByteArray(0)
    val body = payload.copyOfRange(1, payload.size)
    return when (payload[0].toInt()) {
        0x01 -> platformWorkspaceCredentialProtector().unprotect(body, "tagloom-daemon:$purpose".toByteArray(Charsets.UTF_8))
        0x00 -> body
        else -> payload.copyOf()
    }
}

/**
 * 创建面向当前桌面 GUI 进程的本地系统文件/目录选择适配器（无头 Daemon 进程不得调用）。
 *
 * @return 桌面原生目录与备份文件选择器。
 */
fun createDesktopDocumentAccess(): WorkspaceDocumentAccess = platformWorkspaceDocuments()

/**
 * 判断当前桌面工作区网关是否持有已解锁会话。
 *
 * @return 已解锁时返回真。
 */
fun DesktopWorkspaceGateway.isWorkspaceUnlocked(): Boolean = manager.sessionOrNull() != null

/**
 * 在显式给定的空目录上准备新工作区（由客户端 GUI 选定目录后经本机 owner RPC 传入）。
 *
 * @param root 目标空工作区目录。
 * @param pin 可选本机 PIN。
 * @return 一次性 Recovery Key。
 */
suspend fun DesktopWorkspaceGateway.prepareCreationAt(
    root: Path,
    pin: String?,
): WorkspacePreparedCreation = withContext(Dispatchers.IO) {
    val prepared = localAccessService.preparePendingCreation(
        root = root,
        pin = pin,
        prepare = { secret -> manager.prepareCreation(root, secret) },
    )
    WorkspacePreparedCreation(prepared.recoveryKeyText)
}

/**
 * 在显式给定的既有工作区目录上凭 Recovery Key 建立本机访问入口。
 *
 * @param root 既有工作区目录。
 * @param recoveryKeyText Recovery Key 文本。
 * @param pin 可选本机 PIN。
 * @return 已打开工作区结果。
 */
suspend fun DesktopWorkspaceGateway.unlockWithRecoveryAt(
    root: Path,
    recoveryKeyText: String,
    pin: String?,
): WorkspaceOpenResult = withContext(Dispatchers.IO) {
    val result = localAccessService.establishLocalAccess(
        root = root,
        pin = pin,
        authenticate = { secret -> manager.recoverAndReplacePasswordSlot(root, recoveryKeyText, secret) },
        onRegistrationFailure = manager::lock,
    ).toSharedWorkspaceOpenResult()
    serverRecovery.useLocalMode()
    result
}

/**
 * 将当前确认点的密文备份写入显式指定的目标 ZIP 路径。
 *
 * @param destination 目标备份文件路径。
 */
suspend fun DesktopWorkspaceGateway.createBackupAt(destination: Path): Unit = withContext(Dispatchers.IO) {
    requireNotNull(manager.sessionOrNull()) { "工作区尚未解锁" }.createBackup(destination)
}

/**
 * 从显式指定的密文备份文件与空目录还原工作区并建立本机访问入口。
 *
 * @param archive 密文备份 ZIP 文件路径。
 * @param target 空恢复目标目录。
 * @param recoveryKeyText Recovery Key 文本。
 * @param pin 可选本机 PIN。
 * @return 已打开工作区结果。
 */
suspend fun DesktopWorkspaceGateway.restoreBackupAt(
    archive: Path,
    target: Path,
    recoveryKeyText: String,
    pin: String?,
): WorkspaceOpenResult = withContext(Dispatchers.IO) {
    localAccessService.establishLocalAccess(
        root = target,
        pin = pin,
        authenticate = { secret ->
            manager.restoreBackupWithRecovery(
                archive = archive,
                targetRoot = target,
                recoveryKeyText = recoveryKeyText,
                newPassword = secret,
            )
        },
        onRegistrationFailure = manager::lock,
    ).toSharedWorkspaceOpenResult()
}
