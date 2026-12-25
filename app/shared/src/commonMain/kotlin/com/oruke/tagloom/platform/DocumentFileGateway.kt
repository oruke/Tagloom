package com.oruke.tagloom.platform

import com.oruke.tagloom.core.model.Note

/**
 * 区分编辑器直接支持的文档导出格式。
 */
enum class DocumentExportFormat {
    /** 保留 Tagloom 扩展加注语义的 UTF-8 Markdown。 */
    MARKDOWN,

    /** 可在浏览器中独立打开的 UTF-8 HTML。 */
    HTML,

    /** 适合阅读和打印的 PDF。 */
    PDF,

    /** 可继续编辑的 Office Open XML Word 文档。 */
    WORD,
}

/**
 * 描述一次平台文档导出请求。
 */
data class DocumentExportRequest(
    /** 不含路径和扩展名的脱敏建议文件名。 */
    val suggestedBaseName: String,
    /** 当前已解锁会话中的完整 Note payload。 */
    val note: Note,
    /** 用户选择的目标格式。 */
    val format: DocumentExportFormat,
)

/**
 * 表示从平台文件选择器读取的单个 UTF-8 文本文件载荷（用于 Markdown / Schema JSON / 书签导入）。
 */
data class ImportedTextFile(
    /** 脱敏文件名（不含本机目录路径）。 */
    val fileName: String,
    /** 文件完整 UTF-8 文本内容。 */
    val content: String,
)

/**
 * 表示待打包或直接写出的 UTF-8 文本文件条目（用于批量 Markdown ZIP 导出）。
 */
data class ExportedTextFile(
    /** 压缩包或目标文件中的相对文件名。 */
    val fileName: String,
    /** 待写出的 UTF-8 文本内容。 */
    val content: String,
)

/**
 * 抽象平台文件选择器与文档编解码能力，避免共享 UI 依赖 JVM、Android 或 iOS 文件 API。
 */
interface DocumentFileGateway {
    /**
     * 请求用户选择目标位置并原子写入指定格式文档。
     *
     * @param request 不含本地路径的导出请求。
     * @return 用户确认并完成写入时为 true，取消选择时为 false。
     */
    suspend fun exportDocument(request: DocumentExportRequest): Boolean

    /**
     * 通过系统文件选择器选取一个或多个 UTF-8 文本文件（如 `.md`、`.json`、`.html`）。
     *
     * @param title 选择器标题。
     * @param extensions 允许的扩展名列表（不含前导点，例如 `listOf("md", "markdown")`）。
     * @param allowMultiple 是否允许多选。
     * @return 读取到的文本文件列表；取消或当前平台不支持时返回空列表。
     */
    suspend fun pickTextFiles(
        title: String,
        extensions: List<String>,
        allowMultiple: Boolean = false,
    ): List<ImportedTextFile> = emptyList()

    /**
     * 通过系统保存对话框写出单个 UTF-8 文本文件（如 `.json`、`.html`、`.md`）。
     *
     * @param suggestedFileName 建议文件名（含扩展名）。
     * @param content 完整 UTF-8 文本内容。
     * @param extension 默认扩展名（不含前导点），用于筛选与自动补齐后缀。
     * @return 用户确认并完成写入时为 `true`，取消或不支持时为 `false`。
     */
    suspend fun saveTextFile(
        suggestedFileName: String,
        content: String,
        extension: String,
    ): Boolean = false

    /**
     * 通过系统保存对话框将多份 UTF-8 文本文件打包写出为 ZIP 压缩包（如批量导出 Markdown）。
     *
     * @param suggestedFileName 建议 ZIP 文件名。
     * @param files 待打包的文本文件清单。
     * @return 用户确认并完成写入时为 `true`，取消或不支持时为 `false`。
     */
    suspend fun saveTextFilesZip(
        suggestedFileName: String,
        files: List<ExportedTextFile>,
    ): Boolean = false
}
