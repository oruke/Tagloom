package com.oruke.tagloom.ui

import androidx.compose.ui.Modifier
import com.oruke.tagloom.platform.SelectedAttachmentFile

/**
 * iOS 端外部文件拖放占位实现，透传原修饰符。
 */
internal actual fun Modifier.externalAttachmentDropTarget(
    enabled: Boolean,
    onFilesDropped: (List<SelectedAttachmentFile>) -> Unit,
): Modifier = this
