package com.oruke.tagloom.ui

import androidx.compose.ui.Modifier
import com.oruke.tagloom.platform.SelectedAttachmentFile

/**
 * 为编辑器挂载跨平台外部文件拖拽落点（桌面端接收从系统文件管理器拖入的图片/文件，移动端保持无操作）。
 *
 * 拖入文件只在内存中按单文件 20 MB 上限读取，不写临时明文文件。
 *
 * @param enabled 当前工作区是否处于可写解锁且已装配附件网关状态。
 * @param onFilesDropped 读取完有效拖入文件后的回调。
 * @return 挂载拖放监听后的修饰符。
 */
internal expect fun Modifier.externalAttachmentDropTarget(
    enabled: Boolean,
    onFilesDropped: (List<SelectedAttachmentFile>) -> Unit,
): Modifier
