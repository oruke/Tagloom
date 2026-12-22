package com.oruke.tagloom.core.model

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/**
 * 验证全局 10 色语义颜色 token 归一化、自动轮换以及 `TagDefinition.colorToken` 序列化兼容性。
 */
class SemanticColorTokensAndTagColorTest {
    /** 验证全部 10 色标准 token、历史语义色兼容映射及异常输入回退。 */
    @Test
    fun normalizesStandardAndLegacyColorTokens() {
        SemanticColorTokens.ALL.forEach { token ->
            assertEquals(token, SemanticColorTokens.normalize(token))
            assertEquals(token, SemanticColorTokens.normalize(" ${token.uppercase()} "))
        }
        assertEquals("red", SemanticColorTokens.normalize("priority-high"))
        assertEquals("indigo", SemanticColorTokens.normalize("status-active"))
        assertEquals("green", SemanticColorTokens.normalize("status-success"))
        assertNull(SemanticColorTokens.normalize(null))
        assertNull(SemanticColorTokens.normalize("   "))
        assertNull(SemanticColorTokens.normalize("unknown-color"))
    }

    /** 验证自由标签和选项自动配色优先选取使用次数最少的有彩色。 */
    @Test
    fun cyclesAutoColorTokensEvenlyAcrossChromaticPalette() {
        val assigned = mutableListOf<String>()
        repeat(SemanticColorTokens.AUTO_CYCLE.size) {
            val next = SemanticColorTokens.nextAutoColorToken(assigned)
            assigned += next
        }
        assertEquals(SemanticColorTokens.AUTO_CYCLE, assigned)
        // 含历史别名时也能正确折算计数，避免连续撞色
        assertEquals("green", SemanticColorTokens.nextAutoColorToken(listOf("blue", "status-active")))
    }

    /** 验证 `TagDefinition.colorToken` 序列化往返、旧快照无字段兼容与长度/空白校验。 */
    @Test
    fun tagDefinitionColorTokenRoundTripsAndValidates() {
        val json = Json { ignoreUnknownKeys = true }
        val colored = TagDefinition(
            id = TagId("tag-project"),
            name = "Project",
            iconKey = "book",
            colorToken = "indigo",
        )
        val encoded = json.encodeToString(TagDefinition.serializer(), colored)
        val decoded = json.decodeFromString(TagDefinition.serializer(), encoded)
        assertEquals("indigo", decoded.colorToken)

        // 旧版加密快照不包含 colorToken 字段时应默认解码为 null
        val legacyJson = """{"id":"tag-legacy","name":"Legacy"}"""
        val legacy = json.decodeFromString(TagDefinition.serializer(), legacyJson)
        assertNull(legacy.colorToken)

        assertFailsWith<IllegalArgumentException> {
            TagDefinition(id = TagId("tag-blank-color"), name = "Invalid", colorToken = "   ")
        }
        assertFailsWith<IllegalArgumentException> {
            TagDefinition(id = TagId("tag-long-color"), name = "Invalid", colorToken = "x".repeat(33))
        }
    }
}
