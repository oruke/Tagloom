package com.oruke.tagloom.platform

import com.oruke.tagloom.core.model.BlobId

/**
 * 描述用户通过文件选择器、剪贴板截图或拖拽导入后已加密落盘的附件元数据。
 */
data class ImportedAttachment(
    /** 已由事务确认落盘的随机不透明 Blob 标识。 */
    val blobId: BlobId,
    /** 脱敏后的原始文件名（仅保存在加密 Note payload 内）。 */
    val fileName: String,
    /** 检测或用户提供的 MIME 类型，可为空。 */
    val mimeType: String?,
    /** 原始明文字节大小。 */
    val byteSize: Int,
    /** 是否属于支持内联渲染的图片格式。 */
    val isImage: Boolean,
)

/**
 * 承载单次本地文件选择或剪贴板读取得到的原始附件字节载荷（仅存内存）。
 */
data class SelectedAttachmentFile(
    /** 文件名。 */
    val fileName: String,
    /** 可选 MIME 类型。 */
    val mimeType: String?,
    /** 完整原始字节（须受 [MAX_ATTACHMENT_BYTES] 上限约束）。 */
    val bytes: ByteArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SelectedAttachmentFile) return false
        return fileName == other.fileName && mimeType == other.mimeType && bytes.contentEquals(other.bytes)
    }

    override fun hashCode(): Int {
        var result = fileName.hashCode()
        result = 31 * result + (mimeType?.hashCode() ?: 0)
        result = 31 * result + bytes.contentHashCode()
        return result
    }
}

/**
 * 抽象加密工作区附件（`image` / `file`）的导入、内存解密、安全导出与锁定清零能力。
 *
 * 所有附件字节均以 `blobs/<blobId>.blob.enc` 加密信封落盘，并受 `TransactionCoordinator` 保护；
 * 严禁把任何明文附件写入系统临时目录。
 */
interface WorkspaceAttachmentGateway {
    /**
     * 打开系统文件选择器并把选中文件加密导入当前工作区。
     *
     * @param imagesOnly 为 `true` 时优先筛选常见图片格式。
     * @return 导入成功的附件元数据；用户取消选择时返回 null。
     */
    suspend fun pickAndImportAttachment(imagesOnly: Boolean): ImportedAttachment?

    /**
     * 直接把内存字节（如剪贴板截图、文件拖拽或集成测试输入）加密写入 `blobs/<id>.blob.enc`。
     *
     * @param fileName 原始文件名。
     * @param mimeType 可选 MIME 类型。
     * @param bytes 原始明文字节（不可为空且不得超过 [MAX_ATTACHMENT_BYTES]）。
     * @return 已确认落盘的附件元数据。
     */
    suspend fun importBytes(
        fileName: String,
        mimeType: String?,
        bytes: ByteArray,
    ): ImportedAttachment

    /**
     * 从系统剪贴板读取图片或文件并加密导入（无图片/文件时返回 null）。
     *
     * @return 成功导入的附件列表；剪贴板不含图片或文件时为空列表。
     */
    suspend fun importFromClipboard(): List<ImportedAttachment>

    /**
     * 在内存中验证并解密指定加密 Blob（仅在解锁会话内存缓存，绝不写临时明文文件）。
     *
     * @param blobId 加密 Blob 标识。
     * @return 明文字节副本；工作区已锁定、Blob 不存在或认证失败时返回 null。
     */
    suspend fun readBlobBytes(blobId: BlobId): ByteArray?

    /**
     * 让用户显式选择保存目标路径，并将解密后的附件直接写入目标路径（不经临时目录）。
     *
     * @param blobId 加密 Blob 标识。
     * @param suggestedFileName 建议导出文件名。
     * @return 用户确认并写入完成返回 `true`，取消返回 `false`。
     */
    suspend fun exportBlobToUserFile(
        blobId: BlobId,
        suggestedFileName: String,
    ): Boolean

    /**
     * 立即覆写清零并释放全部解密附件内存缓存（工作区锁定时调用）。
     */
    fun clearMemoryCache()

    companion object {
        /** 单个加密附件允许的最大体积（20 MiB）。 */
        const val MAX_ATTACHMENT_BYTES: Int = 20 * 1024 * 1024

        /** 应用内纯文本/代码预览允许的最大字节数（512 KiB）。 */
        const val MAX_IN_MEMORY_TEXT_PREVIEW_BYTES: Int = 512 * 1024

        /**
         * 根据 MIME 或文件扩展名判断附件是否为支持内联渲染的图片。
         *
         * @param fileName 文件名。
         * @param mimeType 可选 MIME 类型。
         * @return 属于常见位图图片格式时返回 `true`。
         */
        fun isImageAttachment(fileName: String, mimeType: String?): Boolean {
            val normalizedMime = mimeType?.trim()?.lowercase().orEmpty()
            if (normalizedMime.startsWith("image/") && normalizedMime != "image/svg+xml") return true
            val ext = fileName.substringAfterLast('.', "").lowercase()
            return ext in IMAGE_EXTENSIONS
        }

        /**
         * 根据扩展名推断常见 MIME 类型。
         *
         * @param fileName 文件名。
         * @return 推断出的 MIME 字符串，未知时返回 `application/octet-stream`。
         */
        fun guessMimeType(fileName: String): String {
            return when (fileName.substringAfterLast('.', "").lowercase()) {
                "png" -> "image/png"
                "jpg", "jpeg" -> "image/jpeg"
                "webp" -> "image/webp"
                "gif" -> "image/gif"
                "bmp" -> "image/bmp"
                "pdf" -> "application/pdf"
                "txt", "log" -> "text/plain"
                "md", "markdown" -> "text/markdown"
                "json" -> "application/json"
                "xml" -> "application/xml"
                "yaml", "yml" -> "text/yaml"
                "csv" -> "text/csv"
                "kt", "java", "py", "js", "ts", "sh", "sql", "toml", "ini", "conf" -> "text/plain"
                "zip" -> "application/zip"
                else -> "application/octet-stream"
            }
        }

        /**
         * 判断附件是否适合在应用内以只读纯文本/代码弹窗安全预览。
         *
         * @param fileName 文件名。
         * @param mimeType 可选 MIME 类型。
         * @return 属于纯文本/配置/代码类型时返回 `true`。
         */
        fun isTextPreviewable(fileName: String, mimeType: String?): Boolean {
            val mime = mimeType?.trim()?.lowercase().orEmpty()
            if (mime.startsWith("text/") || mime == "application/json" || mime == "application/xml") return true
            val ext = fileName.substringAfterLast('.', "").lowercase()
            return ext in TEXT_PREVIEW_EXTENSIONS
        }

        private val IMAGE_EXTENSIONS: Set<String> = setOf("png", "jpg", "jpeg", "webp", "gif", "bmp")
        private val TEXT_PREVIEW_EXTENSIONS: Set<String> = setOf(
            "txt", "md", "markdown", "json", "yaml", "yml", "xml", "csv", "log",
            "kt", "kts", "java", "py", "js", "ts", "tsx", "jsx", "sh", "bash", "ps1",
            "sql", "toml", "ini", "conf", "properties", "gradle", "c", "cpp", "h", "rs", "go",
        )
    }
}
