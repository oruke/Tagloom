package com.oruke.tagloom.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.oruke.tagloom.core.markdown.MarkdownCodec
import com.oruke.tagloom.core.markdown.MarkdownExportMode
import com.oruke.tagloom.core.model.AiAccessPolicy
import com.oruke.tagloom.editor.EditorDocument
import com.oruke.tagloom.editor.TagloomEditorState
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import tagloom.app.shared.generated.resources.*

/**
 * 为桌面鼠标右键点击附加跨平台回调修饰符（不拦截常规左键与滚轮事件）。
 *
 * @param enabled 当前是否启用右键响应。
 * @param onSecondaryClick 右键按下触发的回调。
 * @return 附加右键监听后的修饰符。
 */
internal fun Modifier.onTagloomSecondaryClick(
    enabled: Boolean = true,
    onSecondaryClick: () -> Unit,
): Modifier = if (!enabled) {
    this
} else {
    pointerInput(onSecondaryClick) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent()
                if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed) {
                    event.changes.forEach { it.consume() }
                    onSecondaryClick()
                }
            }
        }
    }
}

/**
 * 渲染侧边栏笔记行的右键 / 悬停 `⋯` 快捷操作菜单，以及轻量重命名弹窗。
 *
 * 支持原位重命名、复制标题、复制内部引用 `[[标题]]`、复制为 Markdown、快速切换 AI 访问权限，
 * 以及带可撤销轻提示的笔记删除动作。
 *
 * @param state 编辑器状态。
 * @param document 目标笔记文档。
 * @param expanded 菜单当前是否展开。
 * @param onDismiss 关闭菜单回调。
 * @param onRequestDelete 请求延迟可撤销删除该笔记。
 * @param onNotify 操作完成后的轻提示消息回调（如复制成功）。
 * @param onTogglePin 可选置顶/取消置顶该笔记回调。
 * @param canMovePinUp 是否允许在置顶分区内上移。
 * @param canMovePinDown 是否允许在置顶分区内下移。
 * @param onMovePinUp 置顶上移回调。
 * @param onMovePinDown 置顶下移回调。
 */
@Suppress("DEPRECATION")
@Composable
internal fun SidebarNoteContextMenu(
    state: TagloomEditorState,
    document: EditorDocument,
    expanded: Boolean,
    onDismiss: () -> Unit,
    onRequestDelete: (EditorDocument) -> Unit,
    onNotify: (String) -> Unit,
    onTogglePin: (() -> Unit)? = null,
    canMovePinUp: Boolean = false,
    canMovePinDown: Boolean = false,
    onMovePinUp: (() -> Unit)? = null,
    onMovePinDown: (() -> Unit)? = null,
) {
    val clipboard = LocalClipboardManager.current
    val noteActions = LocalWorkspaceNoteActions.current
    val scope = rememberCoroutineScope()
    var renameDialogOpen by remember(document.id) { mutableStateOf(false) }

    val untitledLabel = stringResource(Res.string.editor_sidebar_untitled_note)
    val copiedToast = stringResource(Res.string.editor_copied_toast)
    val effectiveTitle = document.note.title.trim().ifEmpty { untitledLabel }
    val currentOverride = document.note.aiAccessPolicy

    /**
     * 安全写入系统剪贴板并弹出非阻断微提示。
     *
     * @param text 待复制纯文本。
     */
    fun copyWithFeedback(text: String) {
        runCatching { clipboard.setText(AnnotatedString(text)) }
        onNotify(copiedToast)
    }

    /**
     * 更新目标笔记的显式 AI 权限覆盖并在已解锁工作区中立即持久化。
     *
     * @param policy 目标 AI 访问策略。
     */
    fun applyAiPolicy(policy: AiAccessPolicy) {
        val changed = state.updateNoteById(document.id) { note ->
            note.copy(aiAccessPolicy = policy)
        }
        if (changed) {
            scope.launch { noteActions?.saveDocumentById(document.id) }
        }
    }

    TagloomDropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        modifier = Modifier.widthIn(min = 200.dp).testTag("sidebar-doc-menu-${document.id.value}"),
    ) {
        if (onTogglePin != null) {
            TagloomMenuItem(
                text = stringResource(
                    if (document.note.pinned) Res.string.note_unpin_action else Res.string.note_pin_action,
                ),
                leadingIcon = {
                    Icon(
                        painter = painterResource(Res.drawable.ic_pin),
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        tint = if (document.note.pinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
                modifier = Modifier.testTag("sidebar-note-action-pin"),
                onClick = {
                    onDismiss()
                    onTogglePin()
                },
            )
            if (document.note.pinned && canMovePinUp && onMovePinUp != null) {
                TagloomMenuItem(
                    text = stringResource(Res.string.note_pin_move_up),
                    modifier = Modifier.testTag("sidebar-note-action-pin-up"),
                    onClick = {
                        onDismiss()
                        onMovePinUp()
                    },
                )
            }
            if (document.note.pinned && canMovePinDown && onMovePinDown != null) {
                TagloomMenuItem(
                    text = stringResource(Res.string.note_pin_move_down),
                    modifier = Modifier.testTag("sidebar-note-action-pin-down"),
                    onClick = {
                        onDismiss()
                        onMovePinDown()
                    },
                )
            }
            TagloomMenuDivider()
        }
        TagloomMenuItem(
            text = stringResource(Res.string.sidebar_note_rename),
            modifier = Modifier.testTag("sidebar-note-action-rename"),
            onClick = {
                onDismiss()
                renameDialogOpen = true
            },
        )
        TagloomMenuDivider()
        TagloomMenuItem(
            text = stringResource(Res.string.sidebar_note_copy_title),
            modifier = Modifier.testTag("sidebar-note-action-copy-title"),
            onClick = {
                onDismiss()
                copyWithFeedback(effectiveTitle)
            },
        )
        TagloomMenuItem(
            text = stringResource(Res.string.sidebar_note_copy_wikilink),
            modifier = Modifier.testTag("sidebar-note-action-copy-wikilink"),
            onClick = {
                onDismiss()
                copyWithFeedback("[[$effectiveTitle]]")
            },
        )
        TagloomMenuItem(
            text = stringResource(Res.string.sidebar_note_copy_markdown),
            modifier = Modifier.testTag("sidebar-note-action-copy-markdown"),
            onClick = {
                onDismiss()
                val markdown = MarkdownCodec.export(document.note, MarkdownExportMode.STANDARD).markdown
                copyWithFeedback(markdown)
            },
        )
        TagloomMenuDivider()
        TagloomMenuSectionHeader(title = stringResource(Res.string.sidebar_note_ai_policy))
        AiPolicyMenuItem(
            label = stringResource(Res.string.agent_policy_option_allow),
            selected = currentOverride == null || currentOverride == AiAccessPolicy.ALLOW,
            testTag = "sidebar-note-ai-allow",
            onClick = {
                onDismiss()
                applyAiPolicy(AiAccessPolicy.ALLOW)
            },
        )
        AiPolicyMenuItem(
            label = stringResource(Res.string.agent_policy_option_ref_only),
            selected = currentOverride == AiAccessPolicy.REFERENCE_ONLY,
            testTag = "sidebar-note-ai-ref-only",
            onClick = {
                onDismiss()
                applyAiPolicy(AiAccessPolicy.REFERENCE_ONLY)
            },
        )
        AiPolicyMenuItem(
            label = stringResource(Res.string.agent_policy_option_locked),
            selected = currentOverride == AiAccessPolicy.LOCKED,
            testTag = "sidebar-note-ai-locked",
            onClick = {
                onDismiss()
                applyAiPolicy(AiAccessPolicy.LOCKED)
            },
        )
        TagloomMenuDivider()
        TagloomMenuItem(
            text = stringResource(Res.string.sidebar_note_delete),
            destructive = true,
            modifier = Modifier.testTag("sidebar-note-action-delete"),
            onClick = {
                onDismiss()
                onRequestDelete(document)
            },
        )
    }

    if (renameDialogOpen) {
        SidebarNoteRenameDialog(
            initialTitle = document.note.title,
            onDismiss = { renameDialogOpen = false },
            onConfirm = { nextTitle ->
                renameDialogOpen = false
                val normalized = nextTitle.trim()
                if (normalized.isNotEmpty() && normalized != document.note.title) {
                    val changed = state.updateNoteById(document.id) { note -> note.copy(title = normalized) }
                    if (changed) {
                        scope.launch { noteActions?.saveDocumentById(document.id) }
                    }
                }
            },
        )
    }
}

/**
 * 渲染侧边栏快捷菜单中的单条 AI 访问权限选项。
 *
 * @param label 本地化策略名称。
 * @param selected 当前是否显式设为该策略。
 * @param testTag 自动化测试标识。
 * @param onClick 选中回调。
 */
@Composable
private fun AiPolicyMenuItem(
    label: String,
    selected: Boolean,
    testTag: String,
    onClick: () -> Unit,
) {
    TagloomMenuItem(
        text = label,
        selected = selected,
        leadingIcon = {
            if (selected) {
                Text("✓", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            }
        },
        modifier = Modifier.testTag(testTag),
        onClick = onClick,
    )
}

/**
 * 渲染侧边栏笔记快捷重命名弹窗，自动全选原标题并支持回车即刻确认。
 *
 * @param initialTitle 当前标题文本。
 * @param onDismiss 取消弹窗。
 * @param onConfirm 提交新标题。
 */
@Composable
private fun SidebarNoteRenameDialog(
    initialTitle: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var fieldValue by remember(initialTitle) {
        mutableStateOf(TextFieldValue(initialTitle, TextRange(0, initialTitle.length)))
    }
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("sidebar-note-rename-dialog"),
        containerColor = MaterialTheme.colorScheme.surface,
        title = {
            Text(
                text = stringResource(Res.string.sidebar_note_rename_title),
                style = MaterialTheme.typography.titleMedium,
            )
        },
        text = {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = RoundedCornerShape(TagloomSurfaceTokens.ControlCornerRadius),
                border = BorderStroke(TagloomSurfaceTokens.HairlineBorderWidth, MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)),
            ) {
                BasicTextField(
                    value = fieldValue,
                    onValueChange = { fieldValue = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester)
                        .onPreviewKeyEvent { event ->
                            if (event.type == KeyEventType.KeyDown &&
                                (event.key == Key.Enter || event.key == Key.NumPadEnter) &&
                                fieldValue.text.isNotBlank()
                            ) {
                                onConfirm(fieldValue.text)
                                true
                            } else {
                                false
                            }
                        }
                        .padding(horizontal = 10.dp, vertical = 9.dp)
                        .testTag("sidebar-note-rename-input"),
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                )
            }
        },
        confirmButton = {
            TagloomPrimaryButton(
                text = stringResource(Res.string.workspace_action_save),
                enabled = fieldValue.text.isNotBlank(),
                modifier = Modifier.testTag("sidebar-note-rename-confirm"),
                onClick = { onConfirm(fieldValue.text) },
            )
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(Res.string.workspace_action_cancel))
            }
        },
    )
}
