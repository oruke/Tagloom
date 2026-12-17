package com.oruke.tagloom.platform

import androidx.compose.ui.graphics.ImageBitmap

/**
 * iOS 平台占位解码实现；待 iOS 宿主补齐完整附件适配。
 *
 * @param bytes 已解密的图片原始字节。
 * @return 当前返回 null。
 */
internal actual fun decodeImageBitmapOrNull(bytes: ByteArray): ImageBitmap? = null

/**
 * iOS 平台占位剪贴板媒体读取实现。
 *
 * @return 空列表。
 */
internal actual suspend fun readSystemClipboardAttachments(): List<SelectedAttachmentFile> = emptyList()
