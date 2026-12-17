package com.oruke.tagloom.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import com.oruke.tagloom.editor.applyNoteReferenceAt
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.oruke.tagloom.core.model.Block
import com.oruke.tagloom.core.model.BlockDraftCodec
import com.oruke.tagloom.core.model.BlockId
import com.oruke.tagloom.core.model.HeadingBlockContent
import com.oruke.tagloom.core.model.Note
import com.oruke.tagloom.core.model.NoteReferenceBlockContent
import com.oruke.tagloom.core.model.ObjectId
import com.oruke.tagloom.core.model.extractPlainText
import com.oruke.tagloom.editor.TagloomEditorState

/**
 * 追踪当前原位嵌入渲染链路的祖先笔记轨迹，防止 A 嵌 B、B 嵌 A 导致无限递归。
 */
internal val LocalNoteEmbedTrail = compositionLocalOf<List<ObjectId>> { emptyList() }

/** 嵌入预览允许的最大递归嵌套深度。 */
internal const val MAX_NOTE_EMBED_DEPTH: Int = 2

/**
 * 渲染 `note-reference` 在 `attributes.referenceDisplay == "embed"` 下的原位只读实时内容嵌入卡片。
 *
 * 特点：
 * 1. 单一事实来源：直接读取目标笔记当前内存快照进行只读渲染，不复制副本；
 * 2. 支持嵌入整篇笔记或指定单个 Block（若为标题则包含其同级章节，若为容器则包含其子块）；
 * 3. 检测循环引用或超过 [MAX_NOTE_EMBED_DEPTH] 层嵌套时自动降级为提示卡片链接。
 *
 * @param state 编辑器状态。
 * @param hostNoteId 宿主笔记 ID。
 * @param block 当前引用块。
 * @param content 引用载荷（含 `noteId` 与可选 `blockId`）。
 * @param onOpenNote 点击跳转打开原笔记回调。
 * @param menuContent 右侧复用操作菜单内容。
 */
@Composable
internal fun NoteEmbedBlockContent(
    state: TagloomEditorState,
    hostNoteId: ObjectId?,
    block: Block,
    content: NoteReferenceBlockContent,
    onOpenNote: (ObjectId) -> Unit,
    menuContent: @Composable () -> Unit,
) {
    val trail = LocalNoteEmbedTrail.current
    val effectiveTrail = remember(trail, hostNoteId) {
        if (hostNoteId != null && hostNoteId !in trail) trail + hostNoteId else trail
    }
    val cycleOrTooDeep = content.noteId in effectiveTrail || effectiveTrail.size > MAX_NOTE_EMBED_DEPTH
    val targetDoc = state.documents.firstOrNull { it.id == content.noteId }
    var collapsed by remember(block.id) { mutableStateOf(false) }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("note-embed-${block.id.value}"),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // 来源头栏：显示被嵌入笔记标题、块定位指示、折叠切换与“打开原笔记”按钮。
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.22f))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(4.dp),
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                ) {
                    Text(
                        text = if (content.blockId != null) "嵌入块" else "嵌入笔记",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
                Text(
                    text = targetDoc?.note?.title?.ifBlank { "未命名笔记" } ?: "目标笔记不可用",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (!cycleOrTooDeep && targetDoc != null) {
                    EditorInlineFoldChip(
                        collapsed = collapsed,
                        label = if (collapsed) "展开" else "收起",
                        onToggle = { collapsed = !collapsed },
                        testTag = "embed-fold-${block.id.value}",
                    )
                }
                if (targetDoc != null) {
                    val openInteraction = remember { MutableInteractionSource() }
                    val openHovered by openInteraction.collectIsHoveredAsState()
                    val openBg by animateColorAsState(
                        targetValue = if (openHovered) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                        else Color.Transparent,
                        animationSpec = tween(120),
                    )
                    Text(
                        text = "↗ 打开原笔记",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(openBg)
                            .hoverable(openInteraction)
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable(interactionSource = openInteraction, indication = null) {
                                onOpenNote(content.noteId)
                            }
                            .padding(horizontal = 7.dp, vertical = 4.dp)
                            .testTag("embed-open-${block.id.value}"),
                    )
                }
                menuContent()
            }

            if (targetDoc == null) {
                NoteReferenceTargetPicker(state, block)
            } else if (cycleOrTooDeep) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenNote(content.noteId) }
                        .padding(12.dp)
                        .testTag("embed-cycle-fallback-${block.id.value}"),
                ) {
                    Text(
                        text = "检测到循环引用或嵌套超过 $MAX_NOTE_EMBED_DEPTH 层，已自动降级为卡片链接（点击打开原笔记）",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else if (!collapsed) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                val sliceBlocks = remember(targetDoc.note.blocks, content.blockId) {
                    extractEmbeddedBlocks(targetDoc.note, content.blockId)
                }
                val drafts = remember(sliceBlocks) {
                    BlockDraftCodec.fromBlocks(sliceBlocks)
                }
                CompositionLocalProvider(LocalNoteEmbedTrail provides (effectiveTrail + content.noteId)) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (drafts.isEmpty()) {
                            Text(
                                text = if (content.blockId != null) "被引用的原始段落已删除或为空" else "目标笔记暂无正文内容",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            AgentNativeBlockPreviewList(drafts = drafts)
                        }
                    }
                }
            }
        }
    }
}

/**
 * 从目标笔记中提取待只读嵌入的 Block 集合：
 * - `targetBlockId == null`：返回全部活动块（最多前 40 个顶层块避免超大文档拖垮预览）；
 * - 指定 `targetBlockId`：返回该块及其全部子孙；若目标是标题，还一并提取该标题所属章节直到下一个同级/更高级标题。
 *
 * @param targetNote 目标笔记。
 * @param targetBlockId 可选目标 Block ID。
 * @return 提取后的活动块列表（保持原有父子关系，顶层块 `parentId` 置空供独立渲染）。
 */
internal fun extractEmbeddedBlocks(
    targetNote: Note,
    targetBlockId: BlockId?,
): List<Block> {
    val active = targetNote.blocks.filterNot(Block::deleted)
    if (targetBlockId == null) return active.take(80)

    val anchor = active.firstOrNull { it.id == targetBlockId } ?: return emptyList()
    val childrenByParent = active.groupBy(Block::parentId)

    val selected = linkedSetOf<BlockId>()
    fun collectSubtree(id: BlockId) {
        if (!selected.add(id)) return
        childrenByParent[id].orEmpty()
            .sortedWith(compareBy<Block> { it.orderKey }.thenBy { it.id.value })
            .forEach { child -> collectSubtree(child.id) }
    }

    collectSubtree(anchor.id)
    val anchorHeading = anchor.content as? HeadingBlockContent
    if (anchorHeading != null) {
        val siblings = childrenByParent[anchor.parentId].orEmpty()
            .sortedWith(compareBy<Block> { it.orderKey }.thenBy { it.id.value })
        val idx = siblings.indexOfFirst { it.id == anchor.id }
        if (idx >= 0) {
            for (i in idx + 1 until siblings.size) {
                val next = siblings[i]
                val nextHeading = next.content as? HeadingBlockContent
                if (nextHeading != null && nextHeading.level <= anchorHeading.level) break
                collectSubtree(next.id)
            }
        }
    }

    return active.filter { it.id in selected }.map { b ->
        if (b.parentId !in selected) b.copy(parentId = null) else b
    }
}

/**
 * 供斜杠 `/embed` / `/reference` 弹窗筛选站内笔记与可选具体 Block 的简洁选择面板。
 *
 * @param state 编辑器状态。
 * @param block 当前待绑定的引用 Block。
 * @param onDismiss 关闭选择器。
 */
@Composable
internal fun NoteEmbedTargetPickerDialog(
    state: TagloomEditorState,
    block: Block,
    onDismiss: () -> Unit,
) {
    var selectedNoteId by remember { mutableStateOf<ObjectId?>(null) }
    val candidates = state.documents.filter { it.id != state.selectedDocumentId }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (selectedNoteId == null) "选择要嵌入引用的笔记" else "选择嵌入范围（整篇或指定块）") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (selectedNoteId == null) {
                    if (candidates.isEmpty()) {
                        Text("工作区中暂无其他可引用的笔记", style = MaterialTheme.typography.bodySmall)
                    } else {
                        candidates.forEach { doc ->
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable { selectedNoteId = doc.id },
                                shape = RoundedCornerShape(6.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                            ) {
                                Text(
                                    text = doc.note.title.ifBlank { "未命名笔记" },
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                )
                            }
                        }
                    }
                } else {
                    val target = candidates.firstOrNull { it.id == selectedNoteId }
                    if (target != null) {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(6.dp))
                                .clickable {
                                    state.applyNoteReferenceAt(block.id, target.id, targetBlockId = null)
                                    onDismiss()
                                },
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f),
                        ) {
                            Text(
                                text = "嵌入整篇笔记：${target.note.title.ifBlank { "未命名笔记" }}",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            )
                        }
                        target.note.blocks.filterNot(Block::deleted).take(30).forEach { targetBlock ->
                            val preview = targetBlock.extractPlainText()?.lineSequence()?.firstOrNull()?.take(48).orEmpty()
                            if (preview.isNotBlank()) {
                                Surface(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(6.dp))
                                        .clickable {
                                            state.applyNoteReferenceAt(block.id, target.id, targetBlockId = targetBlock.id)
                                            onDismiss()
                                        },
                                    shape = RoundedCornerShape(6.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                                ) {
                                    Text(
                                        text = "[${targetBlock.type}] $preview",
                                        style = MaterialTheme.typography.bodySmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (selectedNoteId != null) {
                TextButton(onClick = { selectedNoteId = null }) { Text("返回选笔记") }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}
