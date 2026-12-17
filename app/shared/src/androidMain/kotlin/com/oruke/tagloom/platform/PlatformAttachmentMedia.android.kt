package com.oruke.tagloom.platform

import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap

/**
 * 使用 Android `BitmapFactory` 在内存中直接解码加密图片字节，零临时文件。
 *
 * @param bytes 已解密的图片原始字节。
 * @return 解码后的 [ImageBitmap] 或 null。
 */
internal actual fun decodeImageBitmapOrNull(bytes: ByteArray): ImageBitmap? = runCatching {
    if (bytes.isEmpty()) return null
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
}.getOrNull()

/**
 * Android 端图片与文件导入通过 SAF 文档选择器完成，系统剪贴板二进制读取默认返回空列表。
 *
 * @return 空列表。
 */
internal actual suspend fun readSystemClipboardAttachments(): List<SelectedAttachmentFile> = emptyList()
