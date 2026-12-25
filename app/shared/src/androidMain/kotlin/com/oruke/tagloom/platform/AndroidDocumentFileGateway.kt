package com.oruke.tagloom.platform

import com.oruke.tagloom.core.markdown.MarkdownCodec
import com.oruke.tagloom.core.markdown.MarkdownExportMode
import com.oruke.tagloom.workspace.AndroidWorkspaceDocuments
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 基于 Android SAF (`AndroidWorkspaceDocuments`) 的文档与数据交换文件网关实现。
 */
class AndroidDocumentFileGateway(
    /** 宿主 Activity 绑定的系统文档访问入口。 */
    private val documents: AndroidWorkspaceDocuments,
) : DocumentFileGateway {
    /**
     * 将单篇笔记导出为 Markdown 或可打印 HTML 文档。
     *
     * @param request 导出请求。
     * @return 用户确认并完成写出时为 `true`。
     */
    override suspend fun exportDocument(request: DocumentExportRequest): Boolean {
        val markdown = MarkdownCodec.export(request.note, MarkdownExportMode.TAGLOOM_EXTENDED).markdown
        return when (request.format) {
            DocumentExportFormat.MARKDOWN -> saveTextFile("${request.suggestedBaseName}.md", markdown, "md")
            DocumentExportFormat.HTML,
            DocumentExportFormat.PDF,
            DocumentExportFormat.WORD,
            -> {
                val ext = if (request.format == DocumentExportFormat.WORD) "doc" else "html"
                val html = "<!DOCTYPE html><html><head><meta charset=\"UTF-8\"><title>${request.note.title}</title></head><body><pre>$markdown</pre></body></html>"
                saveTextFile("${request.suggestedBaseName}.$ext", html, ext)
            }
        }
    }

    /**
     * 通过 Android SAF 选取一个或多个 UTF-8 文本文件。
     *
     * @param title 对话框标题。
     * @param extensions 扩展名提示。
     * @param allowMultiple 是否允许多选。
     * @return 读取完成的文本文件列表。
     */
    override suspend fun pickTextFiles(
        title: String,
        extensions: List<String>,
        allowMultiple: Boolean,
    ): List<ImportedTextFile> {
        val mimes = arrayOf("text/*", "application/json", "application/octet-stream", "*/*")
        return documents.pickTextFiles(mimes, allowMultiple).map { (name, text) ->
            ImportedTextFile(fileName = name, content = text)
        }
    }

    /**
     * 通过 Android SAF 写出单个 UTF-8 文本文件。
     *
     * @param suggestedFileName 建议文件名。
     * @param content UTF-8 内容。
     * @param extension 默认扩展名。
     * @return 写入成功返回 `true`。
     */
    override suspend fun saveTextFile(
        suggestedFileName: String,
        content: String,
        extension: String,
    ): Boolean = documents.saveAttachmentBytes(
        suggestedFileName = suggestedFileName,
        bytes = content.toByteArray(StandardCharsets.UTF_8),
    )

    /**
     * 通过 Android SAF 将多份文本文件打包写出为 ZIP 压缩包。
     *
     * @param suggestedFileName 建议 ZIP 文件名。
     * @param files 待打包文件列表。
     * @return 写入成功返回 `true`。
     */
    override suspend fun saveTextFilesZip(
        suggestedFileName: String,
        files: List<ExportedTextFile>,
    ): Boolean {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out, StandardCharsets.UTF_8).use { zip ->
            files.forEach { file ->
                zip.putNextEntry(ZipEntry(file.fileName))
                zip.write(file.content.toByteArray(StandardCharsets.UTF_8))
                zip.closeEntry()
            }
        }
        return documents.saveAttachmentBytes(suggestedFileName, out.toByteArray())
    }
}
