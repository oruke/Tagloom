@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.oruke.tagloom.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.DragData
import androidx.compose.ui.draganddrop.dragData
import com.oruke.tagloom.platform.SelectedAttachmentFile
import com.oruke.tagloom.platform.WorkspaceAttachmentGateway
import java.net.URI
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Paths

/**
 * JVM 桌面端外部文件拖拽落点实现，接收系统文件管理器拖入的图片与普通文件。
 *
 * @param enabled 是否允许接收文件拖入。
 * @param onFilesDropped 读取到合法文件载荷后的回调。
 * @return 挂载拖放处理器的修饰符。
 */
@OptIn(ExperimentalFoundationApi::class)
internal actual fun Modifier.externalAttachmentDropTarget(
    enabled: Boolean,
    onFilesDropped: (List<SelectedAttachmentFile>) -> Unit,
): Modifier {
    if (!enabled) return this
    return this.dragAndDropTarget(
        shouldStartDragAndDrop = { event -> event.dragData() is DragData.FilesList },
        target = object : DragAndDropTarget {
            override fun onDrop(event: DragAndDropEvent): Boolean {
                val filesData = event.dragData() as? DragData.FilesList ?: return false
                val selected = filesData.readFiles().mapNotNull { uriStr ->
                    runCatching {
                        val path = Paths.get(URI(uriStr)).toAbsolutePath().normalize()
                        if (!Files.isRegularFile(path, NOFOLLOW_LINKS)) return@runCatching null
                        val size = Files.size(path)
                        if (size !in 1L..WorkspaceAttachmentGateway.MAX_ATTACHMENT_BYTES) return@runCatching null
                        val name = path.fileName?.toString().orEmpty().ifBlank { "attachment.bin" }
                        SelectedAttachmentFile(
                            fileName = name,
                            mimeType = WorkspaceAttachmentGateway.guessMimeType(name),
                            bytes = Files.readAllBytes(path),
                        )
                    }.getOrNull()
                }
                if (selected.isEmpty()) return false
                onFilesDropped(selected)
                return true
            }
        },
    )
}
