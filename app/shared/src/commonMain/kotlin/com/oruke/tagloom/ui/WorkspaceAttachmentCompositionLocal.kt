package com.oruke.tagloom.ui

import androidx.compose.runtime.staticCompositionLocalOf
import com.oruke.tagloom.platform.WorkspaceAttachmentGateway

/**
 * 向共享编辑器子树提供当前解锁会话的加密 Blob 附件能力（预览/单元测试环境可为空）。
 */
internal val LocalWorkspaceAttachments = staticCompositionLocalOf<WorkspaceAttachmentGateway?> { null }
