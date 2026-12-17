package com.oruke.tagloom.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * 定义原生 Callout 提示卡片容器支持的语义色调常量。
 */
object CalloutTones {
    /** 通用信息说明（默认蓝紫色调）。 */
    const val INFO: String = "info"

    /** 实用技巧与最佳实践（绿色调）。 */
    const val TIP: String = "tip"

    /** 注意事项与温和警示（琥珀色调）。 */
    const val WARNING: String = "warning"

    /** 高风险操作与危险告警（红色调）。 */
    const val DANGER: String = "danger"

    /** 按推荐展示顺序排列的全部已知 Callout 色调集合。 */
    val ALL: List<String> = listOf(INFO, TIP, WARNING, DANGER)

    /**
     * 判断给定色调编码是否属于受支持的 Callout 语义色调。
     *
     * @param tone 待检查色调编码。
     * @return 合法时返回 `true`。
     */
    fun isSupported(tone: String): Boolean = tone in ALL

    /**
     * 将外部输入（如 Markdown `[!note]` / `[!caution]` 等常见别名）归一化为标准 Callout 色调。
     *
     * @param raw 原始色调字符串。
     * @return 规范化后的标准色调编码；未命中别名时回退为 [INFO]。
     */
    fun normalizeOrDefault(raw: String?): String = when (raw?.trim()?.lowercase()) {
        INFO, "note", "abstract", "summary" -> INFO
        TIP, "hint", "important", "success", "check" -> TIP
        WARNING, "warn", "caution", "attention" -> WARNING
        DANGER, "error", "bug", "failure", "fail" -> DANGER
        else -> INFO
    }
}

/**
 * 表示原生 Callout 提示卡片容器 Block 的结构化载荷。
 *
 * Callout 通过标准 `parentId` / `orderKey` 树结构承载嵌套子块（段落、列表、待办、代码块、表格等），
 * 容器自身仅保存语义色调与可选富文本标题。
 */
@Serializable
@SerialName("callout")
data class CalloutBlockContent(
    /** 语义色调编码，取值来自 [CalloutTones]（`info` / `tip` / `warning` / `danger`）。 */
    val tone: String = CalloutTones.INFO,
    /** 提示卡片的规范化富文本标题，可为空。 */
    val title: RichText = RichText(),
) : BlockContent {
    init {
        require(CalloutTones.isSupported(tone)) {
            "Callout 色调必须是 ${CalloutTones.ALL.joinToString("/")} 之一，当前为：$tone"
        }
    }
}
