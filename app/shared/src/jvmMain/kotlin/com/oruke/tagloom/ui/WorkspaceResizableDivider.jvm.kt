package com.oruke.tagloom.ui

import androidx.compose.ui.input.pointer.PointerIcon
import java.awt.Cursor

/**
 * 在 JVM 桌面端提供系统原生的水平双向箭头调整光标。
 *
 * @return AWT `E_RESIZE_CURSOR` 对应的 [PointerIcon]。
 */
internal actual fun horizontalResizePointerIcon(): PointerIcon =
    PointerIcon(Cursor.getPredefinedCursor(Cursor.E_RESIZE_CURSOR))
