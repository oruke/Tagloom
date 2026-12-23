package com.oruke.tagloom.ui

import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isBackPressed
import androidx.compose.ui.input.pointer.isForwardPressed
import androidx.compose.ui.input.pointer.pointerInput

/**
 * 聚合工作区根容器支持的全局快捷键动作与当前视图状态，供键盘分发函数统一消费。
 */
internal data class WorkspaceGlobalShortcutActions(
    /** 当前中央区域是否处于笔记正文编辑视图（非设置、类型库、全部笔记或全屏 Agent 页）。 */
    val isEditingNoteView: Boolean,
    /** 当前选中笔记是否存在可撤销步骤。 */
    val canUndo: Boolean,
    /** 当前选中笔记是否存在可重做步骤。 */
    val canRedo: Boolean,
    /** 当前会话是否具备可用 Agent 引擎。 */
    val hasAgentHarness: Boolean,
    /** 触发新建笔记流程。 */
    val onCreateDocument: () -> Unit,
    /** 打开全局命令面板，并可预填初始查询（如 `"> "` 直达命令模式）。 */
    val onOpenCommandPalette: (String) -> Unit,
    /** 开关快捷键速查浮层。 */
    val onToggleShortcutsHelp: () -> Unit,
    /** 开关右侧 AI 伴随栏。 */
    val onToggleCompanion: () -> Unit,
    /** 执行当前笔记编辑级撤销。 */
    val onUndo: () -> Unit,
    /** 执行当前笔记编辑级重做。 */
    val onRedo: () -> Unit,
    /** 执行多笔记浏览历史后退。 */
    val onNavigateBack: () -> Unit,
    /** 执行多笔记浏览历史前进。 */
    val onNavigateForward: () -> Unit,
)

/**
 * 分发工作区级全局快捷键：命令面板（`Ctrl+K` / `Ctrl+Shift+P`）、快捷键指南（`Ctrl+/`）、
 * 新建笔记（`Ctrl+N`）、AI 伴随栏（`Ctrl+J`）、编辑级撤销重做（`Ctrl+Z` / `Ctrl+Shift+Z` / `Ctrl+Y`）
 * 以及多笔记历史穿梭（`Alt+←` / `Alt+→`）。
 *
 * @param event 拦截到的键盘预览事件。
 * @param actions 当前工作区上下文动作集合。
 * @return 事件已被消费时返回 `true`。
 */
internal fun handleWorkspaceGlobalKeyEvent(
    event: KeyEvent,
    actions: WorkspaceGlobalShortcutActions,
): Boolean {
    if (event.type != KeyEventType.KeyDown) return false
    val primaryModifier = event.isCtrlPressed || event.isMetaPressed

    // Alt + 方向键：多笔记浏览历史后退 / 前进。
    if (event.isAltPressed && !primaryModifier && !event.isShiftPressed) {
        return when (event.key) {
            Key.DirectionLeft -> {
                actions.onNavigateBack()
                true
            }
            Key.DirectionRight -> {
                actions.onNavigateForward()
                true
            }
            else -> false
        }
    }

    if (!primaryModifier || event.isAltPressed) return false

    return when (event.key) {
        Key.N -> {
            actions.onCreateDocument()
            true
        }
        Key.K -> {
            actions.onOpenCommandPalette("")
            true
        }
        Key.P -> if (event.isShiftPressed) {
            actions.onOpenCommandPalette("> ")
            true
        } else {
            false
        }
        Key.Slash -> {
            actions.onToggleShortcutsHelp()
            true
        }
        Key.J -> if (actions.hasAgentHarness) {
            actions.onToggleCompanion()
            true
        } else {
            false
        }
        Key.Z -> if (actions.isEditingNoteView) {
            if (event.isShiftPressed) {
                if (actions.canRedo) actions.onRedo()
            } else {
                if (actions.canUndo) actions.onUndo()
            }
            true
        } else {
            false
        }
        Key.Y -> if (actions.isEditingNoteView && !event.isShiftPressed) {
            if (actions.canRedo) actions.onRedo()
            true
        } else {
            false
        }
        else -> false
    }
}

/**
 * 为工作区根容器挂载桌面鼠标侧键（后退 / 前进）监听，与 `Alt+← / Alt+→` 保持一致的历史穿梭体验。
 *
 * 仅在 [PointerEventPass.Initial] 阶段捕获鼠标后退/前进侧键并消费，不干扰任何左键、右键与滚轮交互。
 *
 * @param onNavigateBack 后退历史回调。
 * @param onNavigateForward 前进历史回调。
 * @return 附加鼠标侧键导航能力的修饰符。
 */
internal fun Modifier.onWorkspaceMouseNavigation(
    onNavigateBack: () -> Unit,
    onNavigateForward: () -> Unit,
): Modifier = pointerInput(onNavigateBack, onNavigateForward) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (event.type == PointerEventType.Press) {
                when {
                    event.buttons.isBackPressed -> {
                        event.changes.forEach { it.consume() }
                        onNavigateBack()
                    }
                    event.buttons.isForwardPressed -> {
                        event.changes.forEach { it.consume() }
                        onNavigateForward()
                    }
                }
            }
        }
    }
}
