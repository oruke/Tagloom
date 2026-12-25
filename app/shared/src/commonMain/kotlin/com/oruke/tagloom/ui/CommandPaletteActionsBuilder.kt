package com.oruke.tagloom.ui

import androidx.compose.runtime.Composable
import com.oruke.tagloom.editor.TagloomEditorState
import com.oruke.tagloom.editor.canRedo
import com.oruke.tagloom.editor.canUndo
import com.oruke.tagloom.editor.redo
import com.oruke.tagloom.editor.undo
import com.oruke.tagloom.platform.DocumentExportFormat
import com.oruke.tagloom.theme.LocalAppearanceSettings
import com.oruke.tagloom.theme.ThemeMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import tagloom.app.shared.generated.resources.*

/**
 * 根据当前工作区上下文（已解锁能力、Agent 开关、撤销栈状态与外观设置）构建全局命令面板的可执行命令清单。
 *
 * @param state 编辑器状态。
 * @param coroutineScope 用于持久化外观偏好与启动 Agent 会话的协程作用域。
 * @param hasAgentHarness 当前会话是否具备可用 Agent 引擎。
 * @param hasCurrentDocument 当前是否打开了一篇笔记。
 * @param onCreateDocument 新建笔记回调。
 * @param onCreateThread 新建 AI 会话回调。
 * @param onToggleCompanion 开关右侧 AI 伴随栏回调。
 * @param onToggleOutline 开关文档大纲面板回调。
 * @param onOpenAllNotes 打开全部笔记页回调。
 * @param onOpenMemoryCenter 打开记忆中心页回调。
 * @param onOpenLinks 打开链接库回调。
 * @param onOpenSupertags 打开笔记类型库回调。
 * @param onOpenSettings 打开工作区设置回调。
 * @param onOpenShortcuts 打开快捷键指南回调。
 * @param onExportMarkdown 导出当前笔记为 Markdown 回调。
 * @param onLockWorkspace 锁定当前工作区回调。
 * @return 当前可展示和执行的有序命令列表。
 */
@Composable
internal fun rememberWorkspacePaletteActions(
    state: TagloomEditorState,
    coroutineScope: CoroutineScope,
    hasAgentHarness: Boolean,
    hasCurrentDocument: Boolean,
    onCreateDocument: () -> Unit,
    onCreateThread: (() -> Unit)?,
    onToggleCompanion: (() -> Unit)?,
    onToggleOutline: (() -> Unit)?,
    onOpenAllNotes: (() -> Unit)?,
    onOpenMemoryCenter: (() -> Unit)?,
    onOpenLinks: (() -> Unit)?,
    onOpenSupertags: () -> Unit,
    onOpenSettings: (() -> Unit)?,
    onOpenShortcuts: () -> Unit,
    onExportMarkdown: (() -> Unit)?,
    onTogglePinCurrentNote: (() -> Unit)? = null,
    onImportMarkdown: (() -> Unit)? = null,
    onExportAllMarkdownZip: (() -> Unit)? = null,
    onLockWorkspace: (() -> Unit)?,
): List<CommandPaletteAction> {
    val appearance = LocalAppearanceSettings.current
    val actions = mutableListOf<CommandPaletteAction>()

    actions += CommandPaletteAction(
        id = "new-note",
        label = stringResource(Res.string.command_palette_cmd_new_note),
        keywords = "new note create 新建 笔记 创建",
        shortcut = "Ctrl+N",
        onExecute = onCreateDocument,
    )
    if (hasAgentHarness && onCreateThread != null) {
        actions += CommandPaletteAction(
            id = "new-thread",
            label = stringResource(Res.string.command_palette_cmd_new_thread),
            keywords = "new thread ai agent chat 新建 会话 对话",
            onExecute = onCreateThread,
        )
    }
    if (hasAgentHarness && onToggleCompanion != null) {
        actions += CommandPaletteAction(
            id = "toggle-companion",
            label = stringResource(Res.string.command_palette_cmd_toggle_companion),
            keywords = "toggle companion ai sidebar agent 开关 伴随栏 助手",
            shortcut = "Ctrl+J",
            onExecute = onToggleCompanion,
        )
    }
    if (hasCurrentDocument && state.canUndo) {
        actions += CommandPaletteAction(
            id = "undo",
            label = stringResource(Res.string.command_palette_cmd_undo),
            keywords = "undo 撤销 撤回",
            shortcut = "Ctrl+Z",
            onExecute = { state.undo() },
        )
    }
    if (hasCurrentDocument && state.canRedo) {
        actions += CommandPaletteAction(
            id = "redo",
            label = stringResource(Res.string.command_palette_cmd_redo),
            keywords = "redo 重做 恢复",
            shortcut = "Ctrl+Y",
            onExecute = { state.redo() },
        )
    }
    if (hasCurrentDocument) {
        actions += CommandPaletteAction(
            id = "toggle-width",
            label = stringResource(Res.string.command_palette_cmd_toggle_width),
            keywords = "width full wide reading 宽幅 标准 宽度 阅读",
            onExecute = {
                coroutineScope.launch {
                    appearance.setEditorFullWidth(!appearance.preferences.editorFullWidth)
                }
            },
        )
    }
    if (hasCurrentDocument && onToggleOutline != null) {
        actions += CommandPaletteAction(
            id = "toggle-outline",
            label = stringResource(Res.string.command_palette_cmd_toggle_outline),
            keywords = "outline toc 大纲 目录",
            onExecute = onToggleOutline,
        )
    }
    actions += CommandPaletteAction(
        id = "theme-light",
        label = stringResource(Res.string.command_palette_cmd_theme_light),
        keywords = "theme light appearance 浅色 亮色 主题 外观",
        onExecute = { coroutineScope.launch { appearance.setThemeMode(ThemeMode.LIGHT) } },
    )
    actions += CommandPaletteAction(
        id = "theme-dark",
        label = stringResource(Res.string.command_palette_cmd_theme_dark),
        keywords = "theme dark appearance 深色 暗黑 夜间 主题 外观",
        onExecute = { coroutineScope.launch { appearance.setThemeMode(ThemeMode.DARK) } },
    )
    actions += CommandPaletteAction(
        id = "theme-system",
        label = stringResource(Res.string.command_palette_cmd_theme_system),
        keywords = "theme system auto 跟随系统 主题",
        onExecute = { coroutineScope.launch { appearance.setThemeMode(ThemeMode.SYSTEM) } },
    )
    if (onOpenAllNotes != null) {
        actions += CommandPaletteAction(
            id = "open-all-notes",
            label = stringResource(Res.string.command_palette_cmd_all_notes),
            keywords = "all notes database 全部 笔记 数据库",
            onExecute = onOpenAllNotes,
        )
    }
    if (onOpenMemoryCenter != null) {
        actions += CommandPaletteAction(
            id = "open-memory-center",
            label = stringResource(Res.string.command_palette_cmd_memory_center),
            keywords = "memory center agent 记忆 中心",
            onExecute = onOpenMemoryCenter,
        )
    }
    if (onOpenLinks != null) {
        actions += CommandPaletteAction(
            id = "open-links",
            label = stringResource(Res.string.command_palette_cmd_links),
            keywords = "links library 链接 收藏",
            onExecute = onOpenLinks,
        )
    }
    actions += CommandPaletteAction(
        id = "open-supertags",
        label = stringResource(Res.string.command_palette_cmd_supertags),
        keywords = "supertag types schema 笔记类型 超级标签",
        onExecute = onOpenSupertags,
    )
    if (onOpenSettings != null) {
        actions += CommandPaletteAction(
            id = "open-settings",
            label = stringResource(Res.string.command_palette_cmd_settings),
            keywords = "settings preferences 设置 偏好",
            onExecute = onOpenSettings,
        )
    }
    if (hasCurrentDocument && onTogglePinCurrentNote != null) {
        actions += CommandPaletteAction(
            id = "toggle-pin-note",
            label = stringResource(Res.string.command_palette_cmd_toggle_pin),
            keywords = "pin unpin sidebar favorite 置顶 取消置顶 固定 侧栏",
            onExecute = onTogglePinCurrentNote,
        )
    }
    if (hasCurrentDocument && onExportMarkdown != null) {
        actions += CommandPaletteAction(
            id = "export-markdown",
            label = stringResource(Res.string.command_palette_cmd_export_md),
            keywords = "export markdown md 导出",
            onExecute = onExportMarkdown,
        )
    }
    if (onImportMarkdown != null) {
        actions += CommandPaletteAction(
            id = "import-markdown",
            label = stringResource(Res.string.command_palette_cmd_import_md),
            keywords = "import markdown md 导入 笔记",
            onExecute = onImportMarkdown,
        )
    }
    if (onExportAllMarkdownZip != null) {
        actions += CommandPaletteAction(
            id = "export-all-markdown",
            label = stringResource(Res.string.command_palette_cmd_export_all_md),
            keywords = "export all batch markdown zip 批量导出 笔记",
            onExecute = onExportAllMarkdownZip,
        )
    }
    actions += CommandPaletteAction(
        id = "open-shortcuts",
        label = stringResource(Res.string.command_palette_cmd_shortcuts),
        keywords = "shortcuts keymap help 快捷键 指南 帮助",
        shortcut = "Ctrl+/",
        onExecute = onOpenShortcuts,
    )
    if (onLockWorkspace != null) {
        actions += CommandPaletteAction(
            id = "lock-workspace",
            label = stringResource(Res.string.command_palette_cmd_lock),
            keywords = "lock workspace security 锁定 工作区 安全",
            onExecute = onLockWorkspace,
        )
    }
    return actions
}
