package com.oruke.tagloom.platform

import com.oruke.tagloom.core.markdown.MarkdownCodec
import com.oruke.tagloom.core.markdown.MarkdownExportMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter

/**
 * 基于 Swing `JFileChooser` 的 JVM 桌面端文档与数据交换文件网关实现。
 *
 * 仅在 GUI 进程内执行用户显式确认的文件读写，不访问工作区密文存储。
 */
class JvmDocumentFileGateway : DocumentFileGateway {
    /**
     * 将单篇笔记导出为 Markdown 或独立 HTML 文档。
     *
     * @param request 导出请求。
     * @return 用户确认并完成写入时为 `true`，取消返回 `false`。
     */
    override suspend fun exportDocument(request: DocumentExportRequest): Boolean {
        val markdown = MarkdownCodec.export(request.note, MarkdownExportMode.TAGLOOM_EXTENDED).markdown
        return when (request.format) {
            DocumentExportFormat.MARKDOWN -> saveTextFile(
                suggestedFileName = "${request.suggestedBaseName}.md",
                content = markdown,
                extension = "md",
            )

            DocumentExportFormat.HTML,
            DocumentExportFormat.PDF,
            DocumentExportFormat.WORD,
            -> {
                val html = renderSimpleStandaloneHtml(request.note.title, markdown)
                val ext = when (request.format) {
                    DocumentExportFormat.HTML -> "html"
                    DocumentExportFormat.PDF -> "html"
                    DocumentExportFormat.WORD -> "doc"
                    DocumentExportFormat.MARKDOWN -> "md"
                }
                saveTextFile(
                    suggestedFileName = "${request.suggestedBaseName}.$ext",
                    content = html,
                    extension = ext,
                )
            }
        }
    }

    /**
     * 通过 Swing 文件选择器选取一个或多个 UTF-8 文本文件。
     *
     * @param title 对话框标题。
     * @param extensions 允许扩展名列表。
     * @param allowMultiple 是否允许多选。
     * @return 读取完成的文本载荷列表。
     */
    override suspend fun pickTextFiles(
        title: String,
        extensions: List<String>,
        allowMultiple: Boolean,
    ): List<ImportedTextFile> {
        val normalizedExt = extensions.map { it.trim().trimStart('.').lowercase() }.filter(String::isNotEmpty)
        val chosenPaths = withContext(Dispatchers.Swing) {
            val chooser = JFileChooser().apply {
                dialogTitle = title
                fileSelectionMode = JFileChooser.FILES_ONLY
                isMultiSelectionEnabled = allowMultiple
                if (normalizedExt.isNotEmpty()) {
                    val label = normalizedExt.joinToString(", ") { "*.$it" }
                    fileFilter = FileNameExtensionFilter(label, *normalizedExt.toTypedArray())
                }
            }
            if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                val selected = if (allowMultiple) chooser.selectedFiles.toList() else listOfNotNull(chooser.selectedFile)
                selected.map { it.toPath().toAbsolutePath().normalize() }
            } else {
                emptyList()
            }
        }
        if (chosenPaths.isEmpty()) return emptyList()
        return withContext(Dispatchers.IO) {
            chosenPaths.mapNotNull { path ->
                if (!Files.isRegularFile(path, NOFOLLOW_LINKS)) return@mapNotNull null
                val size = Files.size(path)
                if (size > MAX_IMPORT_TEXT_BYTES) return@mapNotNull null
                val content = Files.readString(path, StandardCharsets.UTF_8)
                ImportedTextFile(
                    fileName = path.fileName?.toString().orEmpty().ifBlank { "import.txt" },
                    content = content,
                )
            }
        }
    }

    /**
     * 通过 Swing 保存对话框写出单个 UTF-8 文本文件。
     *
     * @param suggestedFileName 建议文件名。
     * @param content UTF-8 内容。
     * @param extension 默认后缀。
     * @return 写入完成返回 `true`，取消返回 `false`。
     */
    override suspend fun saveTextFile(
        suggestedFileName: String,
        content: String,
        extension: String,
    ): Boolean {
        val cleanExt = extension.trim().trimStart('.').lowercase()
        val destination = chooseSavePath(suggestedFileName, cleanExt) ?: return false
        withContext(Dispatchers.IO) {
            destination.parent?.let(Files::createDirectories)
            Files.writeString(destination, content, StandardCharsets.UTF_8)
        }
        return true
    }

    /**
     * 通过 Swing 保存对话框将多份 UTF-8 文本打包写入 ZIP 压缩包。
     *
     * @param suggestedFileName 建议 ZIP 文件名。
     * @param files 待写入文件列表。
     * @return 写入完成返回 `true`，取消返回 `false`。
     */
    override suspend fun saveTextFilesZip(
        suggestedFileName: String,
        files: List<ExportedTextFile>,
    ): Boolean {
        val destination = chooseSavePath(suggestedFileName, "zip") ?: return false
        withContext(Dispatchers.IO) {
            val zipBytes = encodeZipBytes(files)
            destination.parent?.let(Files::createDirectories)
            Files.write(destination, zipBytes)
        }
        return true
    }

    /** 在 Swing 线程弹出文件保存对话框并自动补齐缺失后缀。 */
    private suspend fun chooseSavePath(suggestedFileName: String, extension: String): Path? =
        withContext(Dispatchers.Swing) {
            val chooser = JFileChooser().apply {
                dialogTitle = suggestedFileName
                fileSelectionMode = JFileChooser.FILES_ONLY
                selectedFile = java.io.File(suggestedFileName)
                if (extension.isNotEmpty()) {
                    fileFilter = FileNameExtensionFilter("*.$extension", extension)
                }
            }
            if (chooser.showSaveDialog(null) == JFileChooser.APPROVE_OPTION) {
                val raw = chooser.selectedFile.toPath().toAbsolutePath().normalize()
                if (extension.isNotEmpty() && !raw.fileName.toString().endsWith(".$extension", ignoreCase = true)) {
                    raw.resolveSibling("${raw.fileName}.$extension")
                } else {
                    raw
                }
            } else {
                null
            }
        }

    /** 将文本清单编码为内存 UTF-8 ZIP 字节。 */
    private fun encodeZipBytes(files: List<ExportedTextFile>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out, StandardCharsets.UTF_8).use { zip ->
            files.forEach { file ->
                zip.putNextEntry(ZipEntry(file.fileName))
                zip.write(file.content.toByteArray(StandardCharsets.UTF_8))
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    /** 生成可独立在浏览器中阅读或打印的极简 UTF-8 HTML 文档。 */
    private fun renderSimpleStandaloneHtml(title: String, markdown: String): String {
        val escapedTitle = escapeHtml(title.ifBlank { "Tagloom" })
        val escapedBody = escapeHtml(markdown)
        return """
            <!DOCTYPE html>
            <html lang="zh-CN">
            <head>
            <meta charset="UTF-8">
            <title>$escapedTitle</title>
            <style>body{max-width:780px;margin:40px auto;padding:0 20px;font-family:-apple-system,BlinkMacSystemFont,"Segoe UI",sans-serif;line-height:1.7;color:#1f2328;}pre{white-space:pre-wrap;font-family:inherit;}</style>
            </head>
            <body><pre>$escapedBody</pre></body>
            </html>
        """.trimIndent()
    }

    /** 转义 HTML 关键字符。 */
    private fun escapeHtml(raw: String): String = raw
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")

    private companion object {
        /** 单个待导入文本文件大小上限（10 MB），防止误选超大二进制文件耗尽内存。 */
        const val MAX_IMPORT_TEXT_BYTES: Long = 10L * 1024L * 1024L
    }
}
