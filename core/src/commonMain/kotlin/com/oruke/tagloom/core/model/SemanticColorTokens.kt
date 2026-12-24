package com.oruke.tagloom.core.model

/**
 * 定义工作区跨平台共享的 10 色语义颜色 token 规范（纯领域常量，不绑定具体渲染框架）。
 *
 * 同时服务于普通标签、单选/多选/级联属性选项以及超级标签（笔记类型），并向下兼容历史内置语义 token。
 */
object SemanticColorTokens {
    /** 中性灰语义色 token。 */
    const val GRAY: String = "gray"

    /** 红色语义色 token。 */
    const val RED: String = "red"

    /** 橙色语义色 token。 */
    const val ORANGE: String = "orange"

    /** 黄色语义色 token。 */
    const val YELLOW: String = "yellow"

    /** 绿色语义色 token。 */
    const val GREEN: String = "green"

    /** 青色语义色 token。 */
    const val TEAL: String = "teal"

    /** 蓝色语义色 token。 */
    const val BLUE: String = "blue"

    /** 靛蓝语义色 token。 */
    const val INDIGO: String = "indigo"

    /** 紫色语义色 token。 */
    const val PURPLE: String = "purple"

    /** 粉色语义色 token。 */
    const val PINK: String = "pink"

    /** 全部 10 个标准可选颜色 token。 */
    val ALL: List<String> = listOf(
        GRAY,
        RED,
        ORANGE,
        YELLOW,
        GREEN,
        TEAL,
        BLUE,
        INDIGO,
        PURPLE,
        PINK,
    )

    /** 自由新建标签或选项时用于自动轮换分配的 9 个有彩色 token。 */
    val AUTO_CYCLE: List<String> = listOf(
        "blue",
        "green",
        "purple",
        "orange",
        "teal",
        "pink",
        "indigo",
        "yellow",
        "red",
    )

    private val validSet: Set<String> = ALL.toSet()

    /**
     * 把协议中保存的颜色 token（含历史内置语义色）归一化为 10 色标准值。
     *
     * @param rawToken 原始颜色 token；为空或不可识别时返回 `null` 表示默认中性色。
     * @return 标准 10 色 token 之一，或 `null`。
     */
    fun normalize(rawToken: String?): String? {
        val cleaned = rawToken?.trim()?.lowercase()?.takeIf(String::isNotEmpty) ?: return null
        return when (cleaned) {
            "priority-high" -> "red"
            "status-active" -> "indigo"
            "status-success" -> "green"
            else -> cleaned.takeIf { it in validSet }
        }
    }

    /**
     * 为新创建的自由标签或属性选项确定性地挑选下一个分布最均衡的有彩色 token。
     *
     * @param existingTokens 同目录已有选项的 `colorToken` 集合。
     * @return 出现次数最少的首个有彩色 token。
     */
    fun nextAutoColorToken(existingTokens: Collection<String?>): String {
        val counts = mutableMapOf<String, Int>()
        existingTokens.forEach { raw ->
            normalize(raw)?.let { normalized ->
                counts[normalized] = (counts[normalized] ?: 0) + 1
            }
        }
        return AUTO_CYCLE.minByOrNull { token -> counts[token] ?: 0 } ?: AUTO_CYCLE.first()
    }
}
