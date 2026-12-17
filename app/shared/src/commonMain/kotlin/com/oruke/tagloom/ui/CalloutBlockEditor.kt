package com.oruke.tagloom.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.oruke.tagloom.core.model.Block
import com.oruke.tagloom.core.model.BlockId
import com.oruke.tagloom.core.model.CalloutBlockContent
import com.oruke.tagloom.core.model.CalloutTones
import com.oruke.tagloom.core.model.ObjectId
import com.oruke.tagloom.editor.EditorCursorTarget
import com.oruke.tagloom.editor.TagloomEditorState
import com.oruke.tagloom.editor.appendBlockToCallout
import com.oruke.tagloom.editor.updateCalloutTitle
import com.oruke.tagloom.editor.updateCalloutTone
import com.oruke.tagloom.editor.visibleBlockDepth
import com.oruke.tagloom.editor.visibleBlocksInCallout
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import tagloom.app.shared.generated.resources.Res
import tagloom.app.shared.generated.resources.editor_callout_add_block
import tagloom.app.shared.generated.resources.editor_callout_title_placeholder
import tagloom.app.shared.generated.resources.editor_callout_tone_danger
import tagloom.app.shared.generated.resources.editor_callout_tone_info
import tagloom.app.shared.generated.resources.editor_callout_tone_tip
import tagloom.app.shared.generated.resources.editor_callout_tone_warning

/**
 * 封装原生 Callout 提示卡片在编辑器与 WYSIWYG 原位 Diff 中共享的语义色与图标符号。
 */
internal data class CalloutToneStyle(
    /** 语义色调编码（来自 [CalloutTones]）。 */
    val tone: String,
    /** 简洁无依赖的视觉引导图标字形。 */
    val glyph: String,
    /** 本地化色调标签资源。 */
    val labelRes: StringResource,
    /** 左侧强调色条与标题徽标主色。 */
    val accent: Color,
    /** 卡片柔和填充底色。 */
    val container: Color,
    /** 卡片外框轻边框色。 */
    val border: Color,
)

/**
 * 根据语义色调与当前主题明暗返回统一的 [CalloutToneStyle]，确保编辑器与 Diff 预览视觉完全一致。
 *
 * @param tone Callout 色调编码（`info` / `tip` / `warning` / `danger`）。
 * @return 适配当前浅色或深色主题的语义视觉样式。
 */
@Composable
internal fun rememberCalloutToneStyle(tone: String): CalloutToneStyle {
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    return when (CalloutTones.normalizeOrDefault(tone)) {
        CalloutTones.TIP -> CalloutToneStyle(
            tone = CalloutTones.TIP,
            glyph = "✦",
            labelRes = Res.string.editor_callout_tone_tip,
            accent = if (isDark) Color(0xFF4ADE80) else Color(0xFF15803D),
            container = if (isDark) Color(0xFF12261C) else Color(0xFFF0FDF4),
            border = if (isDark) Color(0xFF1F4B34) else Color(0xFFBBF7D0),
        )
        CalloutTones.WARNING -> CalloutToneStyle(
            tone = CalloutTones.WARNING,
            glyph = "▲",
            labelRes = Res.string.editor_callout_tone_warning,
            accent = if (isDark) Color(0xFFFBBF24) else Color(0xFFB45309),
            container = if (isDark) Color(0xFF2B2111) else Color(0xFFFFFBEB),
            border = if (isDark) Color(0xFF574018) else Color(0xFFFDE68A),
        )
        CalloutTones.DANGER -> CalloutToneStyle(
            tone = CalloutTones.DANGER,
            glyph = "!",
            labelRes = Res.string.editor_callout_tone_danger,
            accent = if (isDark) Color(0xFFF87171) else Color(0xFFB91C1C),
            container = if (isDark) Color(0xFF2C1618) else Color(0xFFFEF2F2),
            border = if (isDark) Color(0xFF5C2429) else Color(0xFFFECACA),
        )
        else -> CalloutToneStyle(
            tone = CalloutTones.INFO,
            glyph = "i",
            labelRes = Res.string.editor_callout_tone_info,
            accent = if (isDark) Color(0xFF818CF8) else Color(0xFF4338CA),
            container = if (isDark) Color(0xFF191C30) else Color(0xFFEEF2FF),
            border = if (isDark) Color(0xFF2E3461) else Color(0xFFC7D2FE),
        )
    }
}

/**
 * 渲染原生 Callout 提示卡片容器编辑器（支持语义色调切换、富文本标题与内部任意多子块完整编辑）。
 *
 * @param state 编辑器状态。
 * @param databaseController Database Block 可用的目录与写入控制器。
 * @param block 当前 Callout 容器 Block。
 * @param content 当前 Callout 结构化载荷。
 * @param cursorRequest 外部焦点请求。
 * @param commandMenuBlockId 当前强制打开 Slash 菜单的 Block。
 * @param onCursorRequest 请求光标移动。
 * @param onCursorConsumed 已消费光标请求。
 * @param onCommandMenuRequest 请求指定 Block 打开命令菜单。
 * @param onCommandMenuDismiss 关闭命令菜单。
 * @param onCreateDatabaseBlock 请求创建并绑定 Database。
 * @param onOpenNote 从内部引用打开目标 Note。
 * @param onSaveRequest 保存快捷键动作。
 */
@Composable
internal fun CalloutBlockEditor(
    state: TagloomEditorState,
    databaseController: DatabaseEditorController?,
    block: Block,
    content: CalloutBlockContent,
    cursorRequest: EditorCursorTarget?,
    commandMenuBlockId: BlockId?,
    onCursorRequest: (EditorCursorTarget) -> Unit,
    onCursorConsumed: () -> Unit,
    onCommandMenuRequest: (BlockId) -> Unit,
    onCommandMenuDismiss: () -> Unit,
    onCreateDatabaseBlock: (BlockId) -> Unit,
    onOpenNote: (ObjectId) -> Unit,
    onSaveRequest: () -> Unit,
) {
    val note = state.selectedDocument?.note ?: return
    val style = rememberCalloutToneStyle(content.tone)
    val children = state.visibleBlocksInCallout(block.id, note)
    val foldState = LocalEditorFoldState.current
    val collapsed = foldState?.isCollapsed(block) == true
    var toneMenuOpen by remember(block.id) { mutableStateOf(false) }
    val shape = RoundedCornerShape(8.dp)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(style.container, shape)
            .border(1.dp, style.border, shape)
            .drawBehind {
                drawRoundRect(
                    color = style.accent,
                    topLeft = Offset.Zero,
                    size = Size(3.5.dp.toPx(), size.height),
                    cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
                )
            }
            .padding(start = 14.dp, end = 12.dp, top = 10.dp, bottom = 10.dp)
            .testTag("callout-block-${block.id.value}"),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(style.accent.copy(alpha = 0.14f))
                        .clickable { toneMenuOpen = true }
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                        .testTag("callout-tone-${block.id.value}"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = style.glyph,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = style.accent,
                    )
                    Text(
                        text = stringResource(style.labelRes),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = style.accent,
                    )
                }
                DropdownMenu(
                    expanded = toneMenuOpen,
                    onDismissRequest = { toneMenuOpen = false },
                ) {
                    CalloutTones.ALL.forEach { candidateTone ->
                        val candidateStyle = rememberCalloutToneStyle(candidateTone)
                        DropdownMenuItem(
                            text = {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        text = candidateStyle.glyph,
                                        color = candidateStyle.accent,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    Text(
                                        text = stringResource(candidateStyle.labelRes),
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                            },
                            onClick = {
                                state.updateCalloutTone(block.id, candidateTone)
                                toneMenuOpen = false
                            },
                            modifier = Modifier.testTag("callout-tone-option-$candidateTone"),
                        )
                    }
                }
            }

            Box(modifier = Modifier.weight(1f)) {
                val titleText = content.title.plainText
                BasicTextField(
                    value = titleText,
                    onValueChange = { updated -> state.updateCalloutTitle(block.id, updated) },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.titleSmall.copy(
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    ),
                    cursorBrush = SolidColor(style.accent),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("callout-title-${block.id.value}"),
                    decorationBox = { inner ->
                        if (titleText.isEmpty()) {
                            Text(
                                text = stringResource(Res.string.editor_callout_title_placeholder),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                            )
                        }
                        inner()
                    },
                )
            }
            if (foldState != null) {
                EditorInlineFoldChip(
                    collapsed = collapsed,
                    label = if (collapsed) "展开 (${children.size})" else null,
                    accentColor = style.accent,
                    onToggle = { foldState.toggle(block) },
                    testTag = "callout-fold-${block.id.value}",
                )
            }
        }

        if (collapsed) {
            // 折叠时仅保留色调标题行，隐藏内部子块以降低长文档视觉噪音。
        } else if (children.isEmpty()) {
            Text(
                text = "+ ${stringResource(Res.string.editor_callout_add_block)}",
                style = MaterialTheme.typography.bodySmall,
                color = style.accent.copy(alpha = 0.85f),
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .clickable {
                        state.appendBlockToCallout(block.id)?.let(onCursorRequest)
                    }
                    .padding(horizontal = 4.dp, vertical = 3.dp)
                    .testTag("callout-add-child-${block.id.value}"),
            )
        } else {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                CompositionLocalProvider(LocalBlockDragContainer provides block.id) {
                    children.forEach { child ->
                        key(child.id) {
                            EditorBlockRow(
                                state = state,
                                databaseController = databaseController,
                                block = child,
                                depth = state.visibleBlockDepth(child, note),
                                cursorRequest = cursorRequest,
                                commandMenuBlockId = commandMenuBlockId,
                                onCursorRequest = onCursorRequest,
                                onCursorConsumed = onCursorConsumed,
                                onCommandMenuRequest = onCommandMenuRequest,
                                onCommandMenuDismiss = onCommandMenuDismiss,
                                onCreateDatabaseBlock = onCreateDatabaseBlock,
                                onOpenNote = onOpenNote,
                                onSaveRequest = onSaveRequest,
                            )
                        }
                    }
                }
            }
        }
    }
}
