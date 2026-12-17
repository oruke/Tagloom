package com.oruke.tagloom.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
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
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.oruke.tagloom.core.ai.AgentContextRef
import com.oruke.tagloom.core.ai.AgentContextRefKind
import com.oruke.tagloom.core.ai.AgentWriteMode
import com.oruke.tagloom.core.ai.AiModelToolsState
import com.oruke.tagloom.core.ai.AiRetrievalScope
import com.oruke.tagloom.editor.TagloomEditorState
import com.oruke.tagloom.platform.WorkspaceSavedQuery
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import tagloom.app.shared.generated.resources.Res
import tagloom.app.shared.generated.resources.agent_composer_attach_context
import tagloom.app.shared.generated.resources.agent_composer_current_note_badge
import tagloom.app.shared.generated.resources.agent_composer_placeholder
import tagloom.app.shared.generated.resources.agent_composer_ref_locked_warning
import tagloom.app.shared.generated.resources.agent_composer_scope_all
import tagloom.app.shared.generated.resources.agent_composer_scope_chat_only
import tagloom.app.shared.generated.resources.agent_composer_scope_cited
import tagloom.app.shared.generated.resources.agent_composer_send
import tagloom.app.shared.generated.resources.agent_composer_stop
import tagloom.app.shared.generated.resources.agent_composer_web_search_chat_only
import tagloom.app.shared.generated.resources.agent_composer_web_search_off
import tagloom.app.shared.generated.resources.agent_composer_web_search_on
import tagloom.app.shared.generated.resources.agent_composer_write_mode_auto
import tagloom.app.shared.generated.resources.agent_composer_write_mode_auto_tooltip
import tagloom.app.shared.generated.resources.agent_composer_write_mode_disabled_tooltip
import tagloom.app.shared.generated.resources.agent_composer_write_mode_review
import tagloom.app.shared.generated.resources.agent_composer_write_mode_review_tooltip
import tagloom.app.shared.generated.resources.ic_at
import tagloom.app.shared.generated.resources.ic_close
import tagloom.app.shared.generated.resources.ic_globe
import tagloom.app.shared.generated.resources.ic_library
import tagloom.app.shared.generated.resources.ic_send
import tagloom.app.shared.generated.resources.ic_stop

/**
 * 渲染全屏 Agent 工作台与右侧伴随栏共享的无边框轻盈作曲框（Composer）。
 *
 * 严格遵循语义正名的三枚纯图标功能键与合一「模型 · 思考 ▾」无框文本按钮规范：
 * - 左侧：`@` 精准挂载引用 + 书库图标切换「全库笔记 / 仅引用」+ `🌐` 地球图标切换「联网搜索」（均带悬停提示）；
 * - 右侧：`AgentModelThinkingSelector` 文本按钮 + 发送圆钮 / 流式生成期间切换为红色方块停止按钮。
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun AgentComposerBar(
    controller: WorkspaceAgentHarnessController,
    editorState: TagloomEditorState,
    savedQueries: List<WorkspaceSavedQuery>,
    enabledModels: List<com.oruke.tagloom.core.ai.AiModelConfig>,
    onOpenSettings: () -> Unit,
    isCompactViewport: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val inputFocusRequester = remember { FocusRequester() }
    var pickerOpen by remember { mutableStateOf(false) }
    var editingBlockRef by remember { mutableStateOf<AgentContextRef?>(null) }

    LaunchedEffect(controller.composerFocusVersion) {
        if (controller.composerFocusVersion > 0) {
            runCatching { inputFocusRequester.requestFocus() }
        }
    }

    val selectedModel = controller.effectiveModel
    val isRunning = controller.runningThreadId != null &&
        (controller.runningThreadId == controller.selectedThreadId || controller.selectedThreadId == null)
    val isChatOnly = selectedModel?.toolsState == AiModelToolsState.CHAT_ONLY
    val effectiveScope = coerceRetrievalScopeForModel(controller.retrievalScope, selectedModel)
    val canSend = controller.promptDraft.trim().isNotEmpty() &&
        !isRunning &&
        controller.readiness == AgentReadinessStatus.READY

    editingBlockRef?.let { targetRef ->
        AgentNoteBlockSelectorDialog(
            ref = targetRef,
            state = editorState,
            onConfirm = { updated ->
                scope.launch {
                    controller.upsertContextRef(updated.copy(autoAttached = false))
                }
            },
            onDismiss = { editingBlockRef = null },
        )
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("agent-composer-box"),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (controller.activeContextRefs.isNotEmpty()) {
                val quotedRefs = controller.activeContextRefs.filter(AgentContextRefDisplayResolver::shouldRenderAsPreviewCard)
                val chipRefs = controller.activeContextRefs.filterNot(AgentContextRefDisplayResolver::shouldRenderAsPreviewCard)
                Column(
                    modifier = Modifier.fillMaxWidth().testTag("agent-composer-ref-row"),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    quotedRefs.forEach { ref ->
                        val locked = isContextRefLockedInEditor(ref, editorState, controller.blockedRefIds)
                        val resolved = AgentContextRefDisplayResolver.resolve(ref, editorState)
                        AgentQuotePreviewCard(
                            resolved = resolved,
                            isLocked = locked,
                            inBubble = false,
                            onLocate = if (resolved.canLocate) {
                                { controller.jumpToContextRef(ref, isCompactViewport) }
                            } else {
                                null
                            },
                            onRemove = { scope.launch { controller.removeContextRef(ref.id) } },
                        )
                    }
                    if (chipRefs.isNotEmpty()) {
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            chipRefs.forEach { ref ->
                                val locked = isContextRefLockedInEditor(ref, editorState, controller.blockedRefIds)
                                ComposerContextRefChip(
                                    ref = ref,
                                    isLocked = locked,
                                    onClick = {
                                        if (!locked && ref.kind == AgentContextRefKind.NOTE) {
                                            editingBlockRef = ref
                                        }
                                    },
                                    onRemove = { scope.launch { controller.removeContextRef(ref.id) } },
                                )
                            }
                        }
                    }
                }
            }

            BasicTextField(
                value = controller.promptDraft,
                onValueChange = { next ->
                    val justTypedAt = next.length == controller.promptDraft.length + 1 &&
                        next.endsWith("@") &&
                        (controller.promptDraft.isEmpty() || controller.promptDraft.last().isWhitespace())
                    controller.promptDraft = next
                    if (justTypedAt) {
                        pickerOpen = true
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 44.dp, max = 148.dp)
                    .focusRequester(inputFocusRequester)
                    .onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown && event.key == Key.Enter) {
                            val sendByEnter = !event.isShiftPressed || event.isCtrlPressed || event.isMetaPressed
                            if (sendByEnter && canSend) {
                                scope.launch { controller.sendMessage(backgroundScope = scope) }
                                return@onPreviewKeyEvent true
                            }
                        }
                        false
                    }
                    .testTag("agent-composer-input"),
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                decorationBox = { inner ->
                    Box(Modifier.fillMaxWidth()) {
                        if (controller.promptDraft.isEmpty()) {
                            Text(
                                text = stringResource(Res.string.agent_composer_placeholder),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                            )
                        }
                        inner()
                    }
                },
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Box {
                    TooltipBox(
                        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
                        tooltip = { PlainTooltip { Text(stringResource(Res.string.agent_composer_attach_context)) } },
                        state = rememberTooltipState(),
                    ) {
                        IconButton(
                            onClick = { pickerOpen = true },
                            modifier = Modifier.size(32.dp).testTag("agent-composer-attach-button"),
                        ) {
                            Icon(
                                painter = painterResource(Res.drawable.ic_at),
                                contentDescription = stringResource(Res.string.agent_composer_attach_context),
                                modifier = Modifier.size(17.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    AgentContextPickerDropdown(
                        expanded = pickerOpen,
                        state = editorState,
                        savedQueries = savedQueries,
                        onDismiss = { pickerOpen = false },
                        onAttachNote = { id, title, blocks ->
                            stripTrailingAtTrigger(controller)
                            scope.launch { controller.attachNoteRef(id, title, blocks) }
                        },
                        onAttachTagScope = { id, name ->
                            stripTrailingAtTrigger(controller)
                            scope.launch { controller.attachTagScopeRef(id, name) }
                        },
                        onAttachQueryScope = { id, name ->
                            stripTrailingAtTrigger(controller)
                            scope.launch { controller.attachSavedQueryRef(id, name) }
                        },
                    )
                }

                // 书库图标：清晰承担「工作区全库笔记检索 / 仅引用上下文」切换
                val scopeDesc = when {
                    isChatOnly -> stringResource(Res.string.agent_composer_scope_chat_only)
                    effectiveScope == AiRetrievalScope.ALL_NOTES -> stringResource(Res.string.agent_composer_scope_all)
                    else -> stringResource(Res.string.agent_composer_scope_cited)
                }
                val allNotesActive = !isChatOnly && effectiveScope == AiRetrievalScope.ALL_NOTES
                TooltipBox(
                    positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
                    tooltip = { PlainTooltip { Text(scopeDesc) } },
                    state = rememberTooltipState(),
                ) {
                    Surface(
                        modifier = Modifier.size(32.dp),
                        color = if (allNotesActive) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = CircleShape,
                    ) {
                        IconButton(
                            onClick = { scope.launch { controller.toggleRetrievalScope() } },
                            enabled = !isChatOnly,
                            modifier = Modifier
                                .size(32.dp)
                                .alpha(if (isChatOnly) 0.38f else 1f)
                                .testTag("agent-composer-scope-button"),
                        ) {
                            Icon(
                                painter = painterResource(Res.drawable.ic_library),
                                contentDescription = scopeDesc,
                                modifier = Modifier.size(17.dp),
                                tint = if (allNotesActive) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                // 地球图标 🌐：正式归还给「联网搜索」开关（会话级默认关闭，保护加密隐私）
                val webSearchActive = !isChatOnly && controller.webSearchEnabled
                val webSearchDesc = when {
                    isChatOnly -> stringResource(Res.string.agent_composer_web_search_chat_only)
                    webSearchActive -> stringResource(Res.string.agent_composer_web_search_on)
                    else -> stringResource(Res.string.agent_composer_web_search_off)
                }
                TooltipBox(
                    positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
                    tooltip = { PlainTooltip { Text(webSearchDesc) } },
                    state = rememberTooltipState(),
                ) {
                    Surface(
                        modifier = Modifier.size(32.dp),
                        color = if (webSearchActive) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = CircleShape,
                    ) {
                        IconButton(
                            onClick = { controller.toggleWebSearch() },
                            enabled = !isChatOnly,
                            modifier = Modifier
                                .size(32.dp)
                                .alpha(if (isChatOnly) 0.38f else 1f)
                                .testTag("agent-composer-web-search-button"),
                        ) {
                            Icon(
                                painter = painterResource(Res.drawable.ic_globe),
                                contentDescription = webSearchDesc,
                                modifier = Modifier.size(17.dp),
                                tint = if (webSearchActive) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                // 写入模式胶囊：切换普通笔记「审阅提案（REVIEW）」与「自动直写（AUTO_APPLY）」
                val isIncognito = controller.selectedThreadEntry?.incognito == true
                val writeModeEditable = !isChatOnly && !isIncognito
                val isAutoWrite = writeModeEditable && controller.writeMode == AgentWriteMode.AUTO_APPLY
                val writeModeTooltip = when {
                    !writeModeEditable -> stringResource(Res.string.agent_composer_write_mode_disabled_tooltip)
                    isAutoWrite -> stringResource(Res.string.agent_composer_write_mode_auto_tooltip)
                    else -> stringResource(Res.string.agent_composer_write_mode_review_tooltip)
                }
                TooltipBox(
                    positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
                    tooltip = { PlainTooltip { Text(writeModeTooltip) } },
                    state = rememberTooltipState(),
                ) {
                    Surface(
                        modifier = Modifier
                            .alpha(if (writeModeEditable) 1f else 0.42f)
                            .clickable(enabled = writeModeEditable) { controller.toggleWriteMode() }
                            .testTag("agent-composer-write-mode-button"),
                        color = if (isAutoWrite) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = if (isAutoWrite) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        shape = MaterialTheme.shapes.small,
                    ) {
                        Text(
                            text = stringResource(
                                if (isAutoWrite) Res.string.agent_composer_write_mode_auto
                                else Res.string.agent_composer_write_mode_review,
                            ),
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }

                Spacer(Modifier.weight(1f))

                AgentModelThinkingSelector(
                    enabledModels = enabledModels,
                    selectedModel = selectedModel,
                    thinkingEffort = controller.thinkingEffort,
                    onSelect = { modelId, effort ->
                        scope.launch { controller.updateModelAndThinking(modelId, effort) }
                    },
                    onOpenSettings = onOpenSettings,
                )

                if (isRunning) {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.size(32.dp),
                    ) {
                        IconButton(
                            onClick = controller::stopGeneration,
                            modifier = Modifier.size(32.dp).testTag("agent-composer-stop-button"),
                        ) {
                            Icon(
                                painter = painterResource(Res.drawable.ic_stop),
                                contentDescription = stringResource(Res.string.agent_composer_stop),
                                modifier = Modifier.size(15.dp),
                                tint = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                } else {
                    Surface(
                        color = if (canSend) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.surfaceContainerHighest,
                        shape = CircleShape,
                        modifier = Modifier.size(32.dp),
                    ) {
                        IconButton(
                            onClick = { scope.launch { controller.sendMessage(backgroundScope = scope) } },
                            enabled = canSend,
                            modifier = Modifier.size(32.dp).testTag("agent-composer-send-button"),
                        ) {
                            Icon(
                                painter = painterResource(Res.drawable.ic_send),
                                contentDescription = stringResource(Res.string.agent_composer_send),
                                modifier = Modifier.size(15.dp),
                                tint = if (canSend) MaterialTheme.colorScheme.onPrimary
                                else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                            )
                        }
                    }
                }
            }
        }
    }

    AgentComposerDock(controller = controller)
    }
}

/**
 * 渲染作曲框顶部单条已挂载 `@` 引用胶囊；自动挂载的当前笔记额外展示「当前笔记」徽标，若策略为 `LOCKED` 则展示拦截警告样式。
 *
 * @param ref 引用上下文对象。
 * @param isLocked 是否命中 `LOCKED` 策略拦截。
 * @param onClick 点击整篇笔记胶囊打开段落二次勾选的回调。
 * @param onRemove 点击关闭图标移除该引用的回调。
 */
@Composable
private fun ComposerContextRefChip(
    ref: AgentContextRef,
    isLocked: Boolean,
    onClick: () -> Unit,
    onRemove: () -> Unit,
) {
    val containerColor = when {
        isLocked -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f)
        ref.autoAttached -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
        else -> MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val contentColor = if (isLocked) MaterialTheme.colorScheme.onErrorContainer
    else MaterialTheme.colorScheme.onSurface
    val border = if (!isLocked && ref.autoAttached) {
        BorderStroke(0.8.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.28f))
    } else {
        null
    }
    val suffix = when {
        isLocked -> " · ${stringResource(Res.string.agent_composer_ref_locked_warning)}"
        ref.excludedBlockIds.isNotEmpty() -> " (-${ref.excludedBlockIds.size})"
        else -> ""
    }
    Surface(
        modifier = Modifier
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(enabled = !isLocked && ref.kind == AgentContextRefKind.NOTE, onClick = onClick)
            .testTag("agent-composer-ref-${ref.id}"),
        color = containerColor,
        contentColor = contentColor,
        border = border,
        shape = MaterialTheme.shapes.small,
    ) {
        Row(
            modifier = Modifier.padding(start = 8.dp, end = 5.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (ref.autoAttached && !isLocked) {
                Text(
                    text = stringResource(Res.string.agent_composer_current_note_badge),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                )
            }
            Text(
                text = "${ref.label}$suffix",
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(
                painter = painterResource(Res.drawable.ic_close),
                contentDescription = null,
                modifier = Modifier
                    .size(14.dp)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable(onClick = onRemove)
                    .testTag("agent-composer-ref-remove-${ref.id}"),
                tint = contentColor.copy(alpha = 0.75f),
            )
        }
    }
}

/**
 * 在用户通过键盘输入 `@` 呼出选择器并完成挂载后，移除末尾触发用的孤立 `@` 字符。
 */
private fun stripTrailingAtTrigger(controller: WorkspaceAgentHarnessController) {
    val current = controller.promptDraft
    if (current.endsWith("@") && (current.length == 1 || current[current.length - 2].isWhitespace())) {
        controller.promptDraft = current.dropLast(1)
    }
}
