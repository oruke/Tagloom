package com.oruke.tagloom.workspace

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import com.oruke.tagloom.filesystem.AndroidFileSystemEnvironment
import com.oruke.tagloom.platform.SelectedAttachmentFile
import com.oruke.tagloom.platform.WorkspaceAttachmentGateway
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID

/** Android 私有工作区与系统备份文档入口；只把密文备份复制到外部 URI。 */
class AndroidWorkspaceDocuments(
    /** 只保留 Application，用于私有缓存和 ContentResolver。 */
    private val context: Context,
) : WorkspaceDocumentAccess {
    /** 当前绑定的 Activity，用于避免旧宿主解绑新宿主。 */
    private var owner: ComponentActivity? = null
    /** 密文备份导出选择器。 */
    private var createDocument: ActivityResultLauncher<String>? = null
    /** 通用附件另存为选择器。 */
    private var createAttachmentDocument: ActivityResultLauncher<String>? = null
    /** 密文备份与附件导入选择器。 */
    private var openDocument: ActivityResultLauncher<Array<String>>? = null
    /** 多文件文本导入选择器（用于批量导入 Markdown）。 */
    private var openMultipleDocuments: ActivityResultLauncher<Array<String>>? = null
    /** 同一宿主只允许一个等待结果的文档请求。 */
    private var pending: CompletableDeferred<Uri?>? = null
    /** 同一宿主只允许一个等待多选结果的文档请求。 */
    private var pendingMultiple: CompletableDeferred<List<Uri>>? = null

    /**
     * 在 Activity onCreate 中注册系统文档入口；重建时更新宿主绑定。
     * @param activity 尚未进入 STARTED 的宿主。
     */
    fun attach(activity: ComponentActivity) {
        owner = activity
        createDocument = activity.registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) {
            pending?.complete(it)
        }
        createAttachmentDocument = activity.registerForActivityResult(ActivityResultContracts.CreateDocument("*/*")) {
            pending?.complete(it)
        }
        openDocument = activity.registerForActivityResult(ActivityResultContracts.OpenDocument()) {
            pending?.complete(it)
        }
        openMultipleDocuments = activity.registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) {
            pendingMultiple?.complete(it)
        }
    }

    /**
     * 释放当前 Activity 引用；配置重建时保留等待结果的文档操作。
     * @param activity 即将销毁的宿主；旧宿主不能解除新绑定。
     */
    fun detach(activity: ComponentActivity) {
        if (owner !== activity) return
        if (!activity.isChangingConfigurations) {
            pending?.complete(null)
            pendingMultiple?.complete(emptyList())
        }
        createDocument?.unregister()
        createAttachmentDocument?.unregister()
        openDocument?.unregister()
        openMultipleDocuments?.unregister()
        createDocument = null
        createAttachmentDocument = null
        openDocument = null
        openMultipleDocuments = null
        owner = null
    }

    /**
     * 返回应用私有的新工作区目录；目录非空时由创建服务拒绝覆盖。
     * @return 稳定的本机默认工作区路径。
     */
    override suspend fun creationDirectory(): Path = AndroidFileSystemEnvironment.workspaceDirectory().resolve("default")

    /**
     * 定位最近登记或默认工作区，Recovery Key 只用于重新认证。
     * @return 可重新认证的私有目录。
     */
    override suspend fun recoveryDirectory(): Path =
        DesktopWorkspaceAccessStore().registeredRootOrNull() ?: creationDirectory()

    /**
     * 先生成完整加密备份，再流式写入用户选中的文档。
     * @param writeArchive 生成受认证备份的业务操作。
     * @return 选择取消为 false，写入成功为 true；I/O 失败继续抛出。
     */
    override suspend fun exportBackup(writeArchive: suspend (Path) -> Unit): Boolean {
        val uri = chooseDocument(export = true) ?: return false
        return withContext(Dispatchers.IO) {
            val temporary = Files.createTempFile(context.cacheDir.canonicalFile.toPath(), "encrypted-backup-", ".zip")
            try {
                writeArchive(temporary)
                context.contentResolver.openOutputStream(uri, "wt").use { output ->
                    checkNotNull(output) { "无法打开备份目标" }
                    Files.newInputStream(temporary).use { it.copyTo(output) }
                    output.flush()
                }
                true
            } finally {
                Files.deleteIfExists(temporary)
            }
        }
    }

    /**
     * 把选中的密文备份暂存到私有缓存，在全新私有目录中执行恢复。
     * @param restore 完整恢复和认证流程。
     * @return 取消时为空，否则为已认证工作区结果。
     */
    override suspend fun <T> importBackup(restore: suspend (Path, Path) -> T): T? {
        val uri = chooseDocument(export = false) ?: return null
        return withContext(Dispatchers.IO) {
            val temporary = Files.createTempFile(context.cacheDir.canonicalFile.toPath(), "encrypted-import-", ".zip")
            try {
                context.contentResolver.openInputStream(uri).use { input ->
                    checkNotNull(input) { "无法打开备份文件" }
                    Files.newOutputStream(temporary).use { input.copyTo(it) }
                }
                val parent = AndroidFileSystemEnvironment.workspaceDirectory()
                Files.createDirectories(parent)
                restore(temporary, parent.resolve("restored-" + UUID.randomUUID()))
            } finally {
                Files.deleteIfExists(temporary)
            }
        }
    }

    /**
     * 通过 Android SAF 文档选择器选取图片或文件并在内存中按 20 MB 上限读取。
     *
     * @param imagesOnly 为 `true` 时仅筛选图片 MIME 类型，否则允许所有文件类型。
     * @return 选中文件的内存字节载荷；取消返回 null。
     */
    override suspend fun pickAttachmentFile(imagesOnly: Boolean): SelectedAttachmentFile? {
        val launcher = openDocument ?: return null
        val mimeFilters = if (imagesOnly) arrayOf("image/*") else arrayOf("*/*")
        val uri = withContext(Dispatchers.Main) {
            val deferred = CompletableDeferred<Uri?>()
            pending = deferred
            launcher.launch(mimeFilters)
            deferred.await().also { if (pending === deferred) pending = null }
        } ?: return null

        return withContext(Dispatchers.IO) {
            val fileName = resolveDisplayName(uri) ?: if (imagesOnly) "image.png" else "attachment.bin"
            val mimeType = context.contentResolver.getType(uri) ?: WorkspaceAttachmentGateway.guessMimeType(fileName)
            val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val count = input.read(buf)
                    if (count < 0) break
                    total += count
                    require(total <= WorkspaceAttachmentGateway.MAX_ATTACHMENT_BYTES) {
                        "单个附件大小不能超过 ${WorkspaceAttachmentGateway.MAX_ATTACHMENT_BYTES / (1024 * 1024)} MB"
                    }
                    out.write(buf, 0, count)
                }
                out.toByteArray()
            } ?: return@withContext null
            if (bytes.isEmpty()) return@withContext null
            SelectedAttachmentFile(fileName = fileName, mimeType = mimeType, bytes = bytes)
        }
    }

    /**
     * 通过 Android SAF CreateDocument 将解密后的附件字节直接流式写出到用户选择的位置。
     *
     * @param suggestedFileName 建议文件名。
     * @param bytes 附件明文字节。
     * @return 写出完成返回 `true`，取消返回 `false`。
     */
    override suspend fun saveAttachmentBytes(suggestedFileName: String, bytes: ByteArray): Boolean {
        val launcher = createAttachmentDocument ?: return false
        val uri = withContext(Dispatchers.Main) {
            val deferred = CompletableDeferred<Uri?>()
            pending = deferred
            launcher.launch(suggestedFileName)
            deferred.await().also { if (pending === deferred) pending = null }
        } ?: return false

        return withContext(Dispatchers.IO) {
            context.contentResolver.openOutputStream(uri, "wt")?.use { output ->
                output.write(bytes)
                output.flush()
            } ?: error("无法打开目标导出位置")
            true
        }
    }

    /**
     * 通过 Android SAF 选取一个或多个 UTF-8 文本文件（用于 Markdown、Schema JSON 与书签导入）。
     *
     * @param mimeFilters 允许的 MIME 过滤列表。
     * @param allowMultiple 是否允许多选。
     * @return 读取到的 `(文件名, 文本)` 列表。
     */
    suspend fun pickTextFiles(
        mimeFilters: Array<String>,
        allowMultiple: Boolean,
    ): List<Pair<String, String>> {
        val uris = if (allowMultiple) {
            val launcher = openMultipleDocuments ?: return emptyList()
            withContext(Dispatchers.Main) {
                val deferred = CompletableDeferred<List<Uri>>()
                pendingMultiple = deferred
                launcher.launch(mimeFilters)
                deferred.await().also { if (pendingMultiple === deferred) pendingMultiple = null }
            }
        } else {
            val launcher = openDocument ?: return emptyList()
            val single = withContext(Dispatchers.Main) {
                val deferred = CompletableDeferred<Uri?>()
                pending = deferred
                launcher.launch(mimeFilters)
                deferred.await().also { if (pending === deferred) pending = null }
            }
            listOfNotNull(single)
        }
        if (uris.isEmpty()) return emptyList()
        return withContext(Dispatchers.IO) {
            uris.mapNotNull { uri ->
                val name = resolveDisplayName(uri) ?: "import.txt"
                val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(16 * 1024)
                    var total = 0
                    while (true) {
                        val count = input.read(buf)
                        if (count < 0) break
                        total += count
                        if (total > 10 * 1024 * 1024) return@use null
                        out.write(buf, 0, count)
                    }
                    out.toByteArray()
                } ?: return@mapNotNull null
                name to bytes.decodeToString()
            }
        }
    }

    /** 从 Android ContentResolver 查询文档显示名称。 */
    private fun resolveDisplayName(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull()

    /**
     * 在主线程发起一次可取消的系统文档交互。
     * @param export true 选择保存位置，false 选择已有备份。
     * @return 用户选择的 URI 或取消时为空。
     */
    private suspend fun chooseDocument(export: Boolean): Uri? = withContext(Dispatchers.Main.immediate) {
        check(owner != null && pending == null) { "文档入口未绑定或已有操作正在进行" }
        val result = CompletableDeferred<Uri?>()
        pending = result
        try {
            if (export) checkNotNull(createDocument).launch("tagloom-backup.tagloom-backup.zip")
            else checkNotNull(openDocument).launch(arrayOf("application/zip", "application/octet-stream"))
            result.await()
        } finally {
            if (pending === result) pending = null
        }
    }
}
