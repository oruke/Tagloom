package com.oruke.tagloom.core.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject

/**
 * 表示 AI Agent、外部 MCP/CLI 或整理引擎编写的原生结构化 Block 递归草稿。
 *
 * 与持久化 [Block] 共享完全一致的 `type`、`content`（`_contentType` 与 `RichText.runs`）及 `attributes`，
 * 但不包含需要系统生成的不透明 `BlockId`、`parentId` 与 `orderKey`；树形嵌套通过 [children] 表达，
 * 落盘或预演时由 [BlockDraftCodec] 递归展开并生成稳定标识。
 */
@Serializable
data class BlockDraft(
    /** Block 协议类型（来自 [BlockTypes]）。 */
    val type: String,
    /** 按类型区分的底层结构化内容（必须与 [type] 严格匹配）。 */
    val content: BlockContent,
    /** 可选扩展属性对象。 */
    val attributes: JsonObject = buildJsonObject { },
    /** 嵌套子块草稿列表（例如 `callout` 的正文子块、`tabs` 下的 `tab`、`tab` 的子块或多级列表）。 */
    val children: List<BlockDraft> = emptyList(),
)

/**
 * 描述单个原生 Block 草稿校验失败时的精确字段路径与可自修正提示。
 */
@Serializable
data class BlockDraftValidationIssue(
    /** 出错字段的 JSON 路径（如 `blocks[1].content._contentType`）。 */
    val path: String,
    /** 稳定机器错误码。 */
    val code: String,
    /** 面向模型自我修正与日志诊断的中文说明。 */
    val message: String,
)

/**
 * 封装原生 [BlockDraft] 数组的严格解析与校验结果。
 */
sealed interface BlockDraftParseResult {
    /** 解析与全部结构/嵌套规则校验通过，内容已完成规范化。 */
    data class Success(
        /** 规范化后的顶层原生块草稿列表。 */
        val drafts: List<BlockDraft>,
    ) : BlockDraftParseResult

    /** 存在一处或多处字段类型、载荷匹配或容器嵌套违规。 */
    data class Failure(
        /** 按出现顺序排列的字段级错误列表。 */
        val issues: List<BlockDraftValidationIssue>,
    ) : BlockDraftParseResult {
        /**
         * 生成面向工具返回结果的高信息密度自修正诊断文本。
         *
         * @return 包含具体路径与修正建议的汇总说明。
         */
        fun toDiagnosticMessage(): String = buildString {
            append("blocks 校验失败（共 ${issues.size} 处）：")
            issues.take(8).forEachIndexed { idx, issue ->
                if (idx > 0) append("；")
                append("${issue.path}: ${issue.message}")
            }
            if (issues.size > 8) {
                append("；其余 ${issues.size - 8} 处已省略")
            }
            append("。请对照规范修正，可调用 read_skill(name=\"tagloom-note-authoring\") 查询完整格式。")
        }
    }
}
