package com.oruke.tagloom.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import tagloom.app.shared.generated.resources.*

/**
 * 描述快捷键速查弹窗中的单条快捷键说明。
 */
private data class ShortcutGuideEntry(
    /** 操作说明文案资源。 */
    val labelRes: StringResource,
    /** 组合键键帽文本列表。 */
    val keys: List<String>,
)

/**
 * 描述快捷键速查弹窗中的单个分组。
 */
private data class ShortcutGuideSection(
    /** 分组标题资源。 */
    val titleRes: StringResource,
    /** 该分组包含的全部快捷键条目。 */
    val entries: List<ShortcutGuideEntry>,
)

/**
 * 渲染按功能分组的扁平双列快捷键速查浮层（支持 `Ctrl+/` 或点击右下角 `?` 呼出，`Esc` 关闭）。
 *
 * @param onDismiss 关闭弹窗回调。
 */
@Composable
internal fun ShortcutCheatSheetDialog(
    onDismiss: () -> Unit,
) {
    val sections = listOf(
        ShortcutGuideSection(
            titleRes = Res.string.shortcuts_group_global,
            entries = listOf(
                ShortcutGuideEntry(Res.string.shortcuts_item_command_palette, listOf("Ctrl", "K")),
                ShortcutGuideEntry(Res.string.shortcuts_item_command_mode, listOf("Ctrl", "Shift", "P")),
                ShortcutGuideEntry(Res.string.shortcuts_item_new_note, listOf("Ctrl", "N")),
                ShortcutGuideEntry(Res.string.shortcuts_item_save, listOf("Ctrl", "S")),
                ShortcutGuideEntry(Res.string.shortcuts_item_nav_back, listOf("Alt", "←")),
                ShortcutGuideEntry(Res.string.shortcuts_item_nav_forward, listOf("Alt", "→")),
                ShortcutGuideEntry(Res.string.shortcuts_item_find_in_note, listOf("Ctrl", "F")),
                ShortcutGuideEntry(Res.string.shortcuts_item_shortcuts_help, listOf("Ctrl", "/")),
            ),
        ),
        ShortcutGuideSection(
            titleRes = Res.string.shortcuts_group_editing,
            entries = listOf(
                ShortcutGuideEntry(Res.string.shortcuts_item_undo, listOf("Ctrl", "Z")),
                ShortcutGuideEntry(Res.string.shortcuts_item_redo, listOf("Ctrl", "Y")),
                ShortcutGuideEntry(Res.string.shortcuts_item_bold, listOf("Ctrl", "B")),
                ShortcutGuideEntry(Res.string.shortcuts_item_italic, listOf("Ctrl", "I")),
                ShortcutGuideEntry(Res.string.shortcuts_item_code, listOf("Ctrl", "E")),
                ShortcutGuideEntry(Res.string.shortcuts_item_strike, listOf("Ctrl", "Shift", "S")),
            ),
        ),
        ShortcutGuideSection(
            titleRes = Res.string.shortcuts_group_blocks,
            entries = listOf(
                ShortcutGuideEntry(Res.string.shortcuts_item_slash_menu, listOf("/")),
                ShortcutGuideEntry(Res.string.shortcuts_item_move_block, listOf("Ctrl", "Shift", "↑ / ↓")),
                ShortcutGuideEntry(Res.string.shortcuts_item_indent, listOf("Tab / Shift+Tab")),
                ShortcutGuideEntry(Res.string.shortcuts_item_toggle_todo, listOf("Ctrl", "Enter")),
            ),
        ),
        ShortcutGuideSection(
            titleRes = Res.string.shortcuts_group_agent,
            entries = listOf(
                ShortcutGuideEntry(Res.string.shortcuts_item_toggle_companion, listOf("Ctrl", "J")),
                ShortcutGuideEntry(Res.string.shortcuts_item_agent_send, listOf("Enter")),
            ),
        ),
    )

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .widthIn(max = 680.dp)
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .testTag("shortcut-cheatsheet-dialog"),
            shape = RoundedCornerShape(TagloomSurfaceTokens.PanelCornerRadius),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(TagloomSurfaceTokens.HairlineBorderWidth, MaterialTheme.colorScheme.outlineVariant),
            tonalElevation = 0.dp,
            shadowElevation = 10.dp,
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(Res.string.shortcuts_dialog_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(RoundedCornerShape(TagloomSurfaceTokens.ControlCornerRadius))
                            .tagloomHandPointer()
                            .clickable(role = Role.Button, onClick = onDismiss)
                            .testTag("shortcut-cheatsheet-close"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(Res.drawable.ic_close),
                            contentDescription = stringResource(Res.string.editor_action_close),
                            modifier = Modifier.size(15.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                HorizontalDivider(
                    thickness = TagloomSurfaceTokens.HairlineBorderWidth,
                    color = tagloomSubtleDividerColor(),
                )
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 460.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                ) {
                    val twoColumns = maxWidth >= 520.dp
                    if (twoColumns) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(24.dp),
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(18.dp),
                            ) {
                                ShortcutSectionBlock(sections[0])
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(18.dp),
                            ) {
                                ShortcutSectionBlock(sections[1])
                                ShortcutSectionBlock(sections[2])
                                ShortcutSectionBlock(sections[3])
                            }
                        }
                    } else {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(18.dp),
                        ) {
                            sections.forEach { section -> ShortcutSectionBlock(section) }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 渲染单个快捷键分组及其键帽明细行。
 *
 * @param section 快捷键分组数据。
 */
@Composable
private fun ShortcutSectionBlock(section: ShortcutGuideSection) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = stringResource(section.titleRes),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
        )
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            section.entries.forEach { entry ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = stringResource(entry.labelRes),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        entry.keys.forEach { keyLabel ->
                            KeycapBadge(text = keyLabel)
                        }
                    }
                }
            }
        }
    }
}
