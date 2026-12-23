package com.oruke.tagloom.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.oruke.tagloom.core.model.Block
import com.oruke.tagloom.core.model.PropertyDefinition
import com.oruke.tagloom.core.model.PropertyId
import com.oruke.tagloom.core.model.TagDefinition
import com.oruke.tagloom.editor.EditorCursorTarget
import com.oruke.tagloom.editor.EditorDocument
import com.oruke.tagloom.editor.PropertyDefinitionDestination
import com.oruke.tagloom.editor.TagloomEditorState
import com.oruke.tagloom.editor.redo
import com.oruke.tagloom.editor.undo
import com.oruke.tagloom.editor.search.NoteSearchField
import com.oruke.tagloom.editor.search.NoteSearchTarget
import com.oruke.tagloom.platform.WorkspaceNoteOrganizeOutcome
import com.oruke.tagloom.ui.search.NoteSearchTextViewport
import com.oruke.tagloom.ui.search.rememberNoteSearchDecoration
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import tagloom.app.shared.generated.resources.Res
import tagloom.app.shared.generated.resources.agent_organize_applied_toast
import tagloom.app.shared.generated.resources.agent_organize_banner_apply_meta
import tagloom.app.shared.generated.resources.agent_organize_banner_dismiss
import tagloom.app.shared.generated.resources.agent_organize_banner_review
import tagloom.app.shared.generated.resources.editor_sidebar_untitled_note
import tagloom.app.shared.generated.resources.ic_ai_organize

/**
 * 渲染滚动文档流顶部的笔记标题、保存后整理轻横幅以及类型/标签/属性元数据面板。
 *
 * 全局操作栏已独立提升至始终置顶的 [EditorStickyTopBar]，本组件仅承载文档本体头部内容。
 *
 * @param state 编辑器状态。
 * @param document 当前文档。
 * @param firstBlock 第一个可编辑 Block。
 * @param onCursorRequest 正文焦点请求。
 * @param onSaveRequest 立即保存请求。
 * @param onSaveTagDefinition 持久化工作区标签定义。
 * @param onSavePropertyDefinition 持久化工作区属性定义。
 * @param onCreatePropertyOption 持久化并选择一个自由属性选项。
 */
@Composable
internal fun PageHeader(
    state: TagloomEditorState,
    document: EditorDocument,
    firstBlock: Block?,
    onCursorRequest: (EditorCursorTarget) -> Unit,
    onSaveRequest: () -> Unit,
    onSaveTagDefinition: (TagDefinition, Boolean) -> Unit,
    onSavePropertyDefinition: (PropertyDefinition, PropertyDefinitionDestination) -> Unit,
    onCreatePropertyOption: (PropertyId, String) -> Unit,
) {
    val find = rememberNoteSearchDecoration(NoteSearchTarget(NoteSearchField.TITLE))
    val titleFocus = remember(document.id) { FocusRequester() }
    LaunchedEffect(document.id, state.newNoteTitleFocusId) {
        if (state.newNoteTitleFocusId == document.id) {
            titleFocus.requestFocus()
            state.newNoteTitleFocusId = null
        }
    }
    LaunchedEffect(state.pendingTitleFocusVersion) {
        if (state.pendingTitleFocusVersion > 0L) {
            runCatching { titleFocus.requestFocus() }
        }
    }
    Column(Modifier.fillMaxWidth().padding(bottom = 18.dp)) {
        LocalWorkspaceAgentHarness.current?.let { agentController ->
            val banner = agentController.saveOrganizeBanner
            if (banner != null && banner.proposal.noteId == document.id) {
                val bannerScope = rememberCoroutineScope()
                val appliedToast = stringResource(Res.string.agent_organize_applied_toast)
                EditorSaveOrganizeSuggestionBanner(
                    outcome = banner,
                    busy = agentController.proposalBusy,
                    onApplyMetadata = {
                        bannerScope.launch { agentController.applySaveOrganizeBannerMetadata(appliedToast) }
                    },
                    onReviewDiff = agentController::openSaveOrganizeBannerDiff,
                    onDismiss = agentController::dismissSaveOrganizeBanner,
                )
                Spacer(Modifier.height(14.dp))
            }
        }
        NoteSearchTextViewport(Modifier.fillMaxWidth()) { fieldModifier ->
            BasicTextField(
                value = document.note.title,
                visualTransformation = find.transformation(),
                onTextLayout = find.onTextLayout,
                onValueChange = state::updateTitle,
                modifier = fieldModifier
                    .testTag("note-title-input")
                    .focusRequester(titleFocus)
                    .then(find.modifier)
                    .onPreviewKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown) {
                            return@onPreviewKeyEvent false
                        }
                        when {
                            (event.isCtrlPressed || event.isMetaPressed) && event.isShiftPressed && event.key == Key.Z -> {
                                state.redo()
                                true
                            }

                            (event.isCtrlPressed || event.isMetaPressed) && event.key == Key.Z -> {
                                state.undo()
                                true
                            }

                            (event.isCtrlPressed || event.isMetaPressed) && event.key == Key.Y -> {
                                state.redo()
                                true
                            }

                            (event.isCtrlPressed || event.isMetaPressed) && event.key == Key.S -> {
                                onSaveRequest()
                                true
                            }

                            (event.key == Key.Enter || event.key == Key.DirectionDown) && firstBlock != null -> {
                                onCursorRequest(EditorCursorTarget(firstBlock.id, 0))
                                true
                            }

                            else -> false
                        }
                    },
                textStyle = MaterialTheme.typography.headlineLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                singleLine = true,
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                decorationBox = { innerTextField ->
                    Box(Modifier.fillMaxWidth()) {
                        if (document.note.title.isBlank()) {
                            Text(
                                stringResource(Res.string.editor_sidebar_untitled_note),
                                style = MaterialTheme.typography.headlineLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        innerTextField()
                    }
                },
            )
        }
        Spacer(Modifier.height(8.dp))
        DocumentMetadataPanel(
            state = state,
            document = document,
            onSaveTagDefinition = onSaveTagDefinition,
            onSavePropertyDefinition = onSavePropertyDefinition,
            onCreatePropertyOption = onCreatePropertyOption,
        )
    }
}

/**
 * 渲染手动保存笔记后由 AI 后台静默分析产出的非阻塞元数据整理轻横幅。
 *
 * @param outcome 整理建议摘要与待审阅提案。
 * @param busy 当前是否正在提交整理变更。
 * @param onApplyMetadata 一键应用元数据建议回调。
 * @param onReviewDiff 展开原位 IDEA Diff 逐项审阅回调。
 * @param onDismiss 忽略并关闭该轻横幅回调。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EditorSaveOrganizeSuggestionBanner(
    outcome: WorkspaceNoteOrganizeOutcome,
    busy: Boolean,
    onApplyMetadata: () -> Unit,
    onReviewDiff: () -> Unit,
    onDismiss: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("editor-save-organize-banner"),
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.38f),
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.32f)),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    painter = painterResource(Res.drawable.ic_ai_organize),
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = outcome.summary,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Button(
                    onClick = onApplyMetadata,
                    enabled = !busy,
                    modifier = Modifier.height(28.dp).testTag("editor-save-organize-apply"),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = stringResource(Res.string.agent_organize_banner_apply_meta),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                OutlinedButton(
                    onClick = onReviewDiff,
                    enabled = !busy,
                    modifier = Modifier.height(28.dp).testTag("editor-save-organize-review"),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = stringResource(Res.string.agent_organize_banner_review),
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
                TextButton(
                    onClick = onDismiss,
                    enabled = !busy,
                    modifier = Modifier.height(28.dp).testTag("editor-save-organize-dismiss"),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = stringResource(Res.string.agent_organize_banner_dismiss),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
