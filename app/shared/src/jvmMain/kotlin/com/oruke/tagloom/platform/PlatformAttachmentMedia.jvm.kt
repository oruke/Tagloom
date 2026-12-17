package com.oruke.tagloom.platform

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Image as SkiaImage
import java.awt.Image
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.time.Instant
import javax.imageio.ImageIO

/**
 * 使用 Skia 直接在内存中解码图片字节为 [ImageBitmap]，零临时文件。
 *
 * @param bytes 已解密的图片字节。
 * @return 解码后的位图或 null。
 */
internal actual fun decodeImageBitmapOrNull(bytes: ByteArray): ImageBitmap? = runCatching {
    if (bytes.isEmpty()) return null
    SkiaImage.makeFromEncoded(bytes).toComposeImageBitmap()
}.getOrNull()

/**
 * 从 JVM 桌面系统剪贴板读取截图（AWT `imageFlavor`）或复制的文件列表（`javaFileListFlavor`）。
 *
 * @return 符合体积上限的附件载荷列表。
 */
internal actual suspend fun readSystemClipboardAttachments(): List<SelectedAttachmentFile> = withContext(Dispatchers.IO) {
    runCatching {
        val clipboard = Toolkit.getDefaultToolkit().systemClipboard
        val transferable = clipboard.getContents(null) ?: return@runCatching emptyList()

        // 优先处理剪贴板文件列表（资源管理器复制的图片或普通文件）。
        if (transferable.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) {
            @Suppress("UNCHECKED_CAST")
            val files = transferable.getTransferData(DataFlavor.javaFileListFlavor) as? List<File>
            if (!files.isNullOrEmpty()) {
                return@runCatching files.mapNotNull { file ->
                    if (!file.isFile) return@mapNotNull null
                    val path = file.toPath()
                    if (Files.isSymbolicLink(path)) return@mapNotNull null
                    val size = Files.size(path)
                    if (size <= 0L || size > WorkspaceAttachmentGateway.MAX_ATTACHMENT_BYTES) return@mapNotNull null
                    SelectedAttachmentFile(
                        fileName = file.name,
                        mimeType = WorkspaceAttachmentGateway.guessMimeType(file.name),
                        bytes = Files.readAllBytes(path),
                    )
                }
            }
        }

        // 其次处理截图工具写入剪贴板的位图对象，在内存中编码为 PNG。
        if (transferable.isDataFlavorSupported(DataFlavor.imageFlavor)) {
            val awtImage = transferable.getTransferData(DataFlavor.imageFlavor) as? Image ?: return@runCatching emptyList()
            val buffered = toBufferedImage(awtImage) ?: return@runCatching emptyList()
            val out = ByteArrayOutputStream()
            ImageIO.write(buffered, "png", out)
            val pngBytes = out.toByteArray()
            if (pngBytes.isNotEmpty() && pngBytes.size <= WorkspaceAttachmentGateway.MAX_ATTACHMENT_BYTES) {
                val stamp = Instant.now().epochSecond
                return@runCatching listOf(
                    SelectedAttachmentFile(
                        fileName = "screenshot-$stamp.png",
                        mimeType = "image/png",
                        bytes = pngBytes,
                    ),
                )
            }
        }
        emptyList()
    }.getOrDefault(emptyList())
}

/**
 * 将任意 AWT [Image] 规范转换为可直接由 ImageIO 编码的 [BufferedImage]。
 *
 * @param image 原始 AWT 图像。
 * @return 转换后的 [BufferedImage]；宽高不可用时返回 null。
 */
private fun toBufferedImage(image: Image): BufferedImage? {
    if (image is BufferedImage) return image
    val width = image.getWidth(null)
    val height = image.getHeight(null)
    if (width <= 0 || height <= 0) return null
    val copy = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
    val g = copy.createGraphics()
    try {
        g.drawImage(image, 0, 0, null)
    } finally {
        g.dispose()
    }
    return copy
}
