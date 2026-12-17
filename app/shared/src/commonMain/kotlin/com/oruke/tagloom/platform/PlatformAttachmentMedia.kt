package com.oruke.tagloom.platform

import androidx.compose.ui.graphics.ImageBitmap

/**
 * 将内存中的原始图片字节（PNG/JPEG/WebP/GIF/BMP）解码为 Compose [ImageBitmap]。
 *
 * 解码过程纯内存完成，绝不向磁盘临时目录落盘。
 *
 * @param bytes 已解密的图片原始字节。
 * @return 解码成功返回 [ImageBitmap]，损坏或不支持的格式返回 null。
 */
internal expect fun decodeImageBitmapOrNull(bytes: ByteArray): ImageBitmap?

/**
 * 尝试从系统剪贴板读取截图（编码为内存 PNG）或复制的本地文件列表。
 *
 * @return 剪贴板中的图片或文件列表；无可用媒体或超过大小上限时返回空列表。
 */
internal expect suspend fun readSystemClipboardAttachments(): List<SelectedAttachmentFile>
