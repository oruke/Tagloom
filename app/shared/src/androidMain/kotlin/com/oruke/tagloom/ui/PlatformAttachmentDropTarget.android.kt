package com.oruke.tagloom.ui

import androidx.compose.ui.Modifier
import com.oruke.tagloom.platform.SelectedAttachmentFile

/**
 * Android 端附件导入走 SAF 文件选择器，外部桌面文件拖放默认透传原修饰符。
 */
internal actual fun Modifier.externalAttachmentDropTarget(
    enabled: Boolean,
    onFilesDropped: (List<SelectedAttachmentFile>) -> Unit,
): Modifier = this
