package com.oruke.tagloom

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/** 验证桌面宿主运行时托盘图标资源可从 classpath 正常加载。 */
class DesktopSystemTrayTest {
    /** 验证 tray-logo.png 随 desktopApp 打包并解码为预期的 256×256 品牌图标。 */
    @Test
    fun loadsDesktopTrayIconFromClasspath() {
        val image = assertNotNull(DesktopSystemTray.loadTrayIconImage())
        assertEquals(256, image.getWidth(null))
        assertEquals(256, image.getHeight(null))
    }
}
