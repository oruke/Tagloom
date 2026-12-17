package com.oruke.tagloom.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.oruke.tagloom.core.model.AttachmentBlockContent
import com.oruke.tagloom.core.model.Block
import com.oruke.tagloom.core.model.BlockTypes
import com.oruke.tagloom.core.model.ImageWidthModes
import com.oruke.tagloom.core.model.imageWidthMode
import com.oruke.tagloom.editor.TagloomEditorState
import com.oruke.tagloom.editor.updateAttachmentCaption
import com.oruke.tagloom.editor.updateImageWidthMode
import com.oruke.tagloom.platform.WorkspaceAttachmentGateway
import com.oruke.tagloom.platform.decodeImageBitmapOrNull
import kotlinx.coroutines.launch

/**
 * 渲染加密图片（`image`）与普通文件（`file`）附件 Block。
 *
 * 严格遵循零临时明文文件原则：图片直接在内存中解密解码为 [ImageBitmap]（支持宽幅档位与大图灯箱），
 * 普通文件提供「另存为导出」以及纯文本/代码类附件的应用内只读内存预览。
 *
 * @param state 编辑器状态。
 * @param block 当前附件 Block。
 * @param content 附件结构化载荷。
 */
@Composable
internal fun AttachmentBlockEditor(
    state: TagloomEditorState,
    block: Block,
    content: AttachmentBlockContent,
) {
    val attachments = LocalWorkspaceAttachments.current
    val scope = rememberCoroutineScope()
    val isImage = block.type == BlockTypes.IMAGE ||
        WorkspaceAttachmentGateway.isImageAttachment(content.fileName, content.mimeType)
    var statusNotice by remember(block.id, content.blobId) { mutableStateOf<String?>(null) }

    if (isImage) {
        EncryptedImageBlockEditor(
            state = state,
            block = block,
            content = content,
            attachments = attachments,
            statusNotice = statusNotice,
            onExport = {
                scope.launch {
                    val saved = attachments?.exportBlobToUserFile(content.blobId, content.fileName) == true
                    if (saved) statusNotice = "已另存为 ${content.fileName}"
                }
            },
        )
    } else {
        EncryptedFileBlockEditor(
            state = state,
            block = block,
            content = content,
            attachments = attachments,
            statusNotice = statusNotice,
            onExport = {
                scope.launch {
                    val saved = attachments?.exportBlobToUserFile(content.blobId, content.fileName) == true
                    if (saved) statusNotice = "已另存为 ${content.fileName}"
                }
            },
        )
    }
}

/** 渲染内联加密图片卡片、宽幅档位切换、大图灯箱预览与可编辑图注。 */
@Composable
private fun EncryptedImageBlockEditor(
    state: TagloomEditorState,
    block: Block,
    content: AttachmentBlockContent,
    attachments: WorkspaceAttachmentGateway?,
    statusNotice: String?,
    onExport: () -> Unit,
) {
    var bitmap by remember(content.blobId) { mutableStateOf<ImageBitmap?>(null) }
    var loading by remember(content.blobId) { mutableStateOf(attachments != null) }
    var decodeFailed by remember(content.blobId) { mutableStateOf(false) }
    var lightboxOpen by remember(block.id) { mutableStateOf(false) }
    val widthMode = block.imageWidthMode()
    val widthFraction = when (widthMode) {
        ImageWidthModes.COMPACT -> 0.52f
        ImageWidthModes.WIDE -> 1f
        else -> 0.8f
    }

    LaunchedEffect(content.blobId, attachments) {
        if (attachments == null) {
            loading = false
            return@LaunchedEffect
        }
        loading = true
        decodeFailed = false
        val bytes = runCatching { attachments.readBlobBytes(content.blobId) }.getOrNull()
        bitmap = bytes?.let(::decodeImageBitmapOrNull)
        if (bytes != null) bytes.fill(0)
        decodeFailed = bitmap == null
        loading = false
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("image-block-${block.id.value}"),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = content.fileName,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                AttachmentMiniPill("紧凑", widthMode == ImageWidthModes.COMPACT) {
                    state.updateImageWidthMode(block.id, ImageWidthModes.COMPACT)
                }
                AttachmentMiniPill("标准", widthMode == ImageWidthModes.STANDARD) {
                    state.updateImageWidthMode(block.id, ImageWidthModes.STANDARD)
                }
                AttachmentMiniPill("宽幅", widthMode == ImageWidthModes.WIDE) {
                    state.updateImageWidthMode(block.id, ImageWidthModes.WIDE)
                }
                if (bitmap != null) {
                    AttachmentMiniPill("大图", false) { lightboxOpen = true }
                }
                if (attachments != null) {
                    AttachmentMiniPill("另存为", false, onClick = onExport)
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                contentAlignment = Alignment.Center,
            ) {
                val decoded = bitmap
                when {
                    decoded != null -> Image(
                        bitmap = decoded,
                        contentDescription = content.caption.plainText.ifBlank { content.fileName },
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth(widthFraction)
                            .heightIn(max = 460.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { lightboxOpen = true }
                            .testTag("image-bitmap-${block.id.value}"),
                    )
                    loading -> Text(
                        text = "正在解密图片附件...",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 24.dp),
                    )
                    else -> Text(
                        text = if (decodeFailed) "无法解码或找到加密图片 ${content.fileName}" else "加密图片：${content.fileName}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 20.dp),
                    )
                }
            }

            AttachmentCaptionBar(state, block, content, statusNotice)
        }
    }

    if (lightboxOpen && bitmap != null) {
        AlertDialog(
            onDismissRequest = { lightboxOpen = false },
            title = { Text(content.fileName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            text = {
                Image(
                    bitmap = bitmap!!,
                    contentDescription = content.fileName,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp),
                )
            },
            confirmButton = {
                TextButton(onClick = { lightboxOpen = false }) { Text("关闭") }
            },
            dismissButton = if (attachments != null) {
                { TextButton(onClick = onExport) { Text("另存为") } }
            } else null,
        )
    }
}

/** 渲染加密文件卡片：仅提供另存为导出与纯文本/代码类附件的内存只读预览。 */
@Composable
private fun EncryptedFileBlockEditor(
    state: TagloomEditorState,
    block: Block,
    content: AttachmentBlockContent,
    attachments: WorkspaceAttachmentGateway?,
    statusNotice: String?,
    onExport: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val canPreviewText = WorkspaceAttachmentGateway.isTextPreviewable(content.fileName, content.mimeType)
    var textPreviewContent by remember(block.id) { mutableStateOf<String?>(null) }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("file-block-${block.id.value}"),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.75f),
                ) {
                    Text(
                        text = content.fileName.substringAfterLast('.', "FILE").uppercase().take(6),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = content.fileName,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "加密附件 · ${content.mimeType ?: "application/octet-stream"}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (canPreviewText && attachments != null) {
                    AttachmentMiniPill("内存预览", false, tag = "file-preview-${block.id.value}") {
                        scope.launch {
                            val bytes = runCatching { attachments.readBlobBytes(content.blobId) }.getOrNull() ?: return@launch
                            try {
                                val limited = bytes.take(WorkspaceAttachmentGateway.MAX_IN_MEMORY_TEXT_PREVIEW_BYTES).toByteArray()
                                val text = limited.decodeToString()
                                textPreviewContent = if (bytes.size > WorkspaceAttachmentGateway.MAX_IN_MEMORY_TEXT_PREVIEW_BYTES) {
                                    "$text\n\n...(超出 512 KB 预览上限，请使用「另存为」查看完整文件)"
                                } else {
                                    text
                                }
                            } finally {
                                bytes.fill(0)
                            }
                        }
                    }
                }
                if (attachments != null) {
                    AttachmentMiniPill("另存为", true, tag = "file-export-${block.id.value}", onClick = onExport)
                }
            }
            AttachmentCaptionBar(state, block, content, statusNotice)
        }
    }

    textPreviewContent?.let { previewText ->
        AlertDialog(
            onDismissRequest = { textPreviewContent = null },
            title = { Text("只读预览 · ${content.fileName}", maxLines = 1, overflow = TextOverflow.Ellipsis) },
            text = {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text(
                        text = previewText,
                        style = TextStyle(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                            color = MaterialTheme.colorScheme.onSurface,
                        ),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { textPreviewContent = null }) { Text("关闭") }
            },
        )
    }
}

/** 附件底部说明输入与状态提示条。 */
@Composable
private fun AttachmentCaptionBar(
    state: TagloomEditorState,
    block: Block,
    content: AttachmentBlockContent,
    statusNotice: String?,
) {
    val captionText = content.caption.plainText
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.2f))
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(modifier = Modifier.weight(1f)) {
            BasicTextField(
                value = captionText,
                onValueChange = { updated -> state.updateAttachmentCaption(block.id, updated) },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodySmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                modifier = Modifier.fillMaxWidth().testTag("attachment-caption-${block.id.value}"),
                decorationBox = { inner ->
                    if (captionText.isEmpty()) {
                        Text(
                            text = "添加附件说明（可选）...",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                        )
                    }
                    inner()
                },
            )
        }
        statusNotice?.let { notice ->
            Text(notice, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
        }
    }
}

/** 渲染附件工具栏紧凑按钮。 */
@Composable
private fun AttachmentMiniPill(
    label: String,
    highlighted: Boolean,
    tag: String? = null,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .clip(RoundedCornerShape(5.dp))
            .clickable(onClick = onClick)
            .let { mod -> if (tag != null) mod.testTag(tag) else mod },
        shape = RoundedCornerShape(5.dp),
        color = if (highlighted) MaterialTheme.colorScheme.primaryContainer
        else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (highlighted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
        )
    }
}
