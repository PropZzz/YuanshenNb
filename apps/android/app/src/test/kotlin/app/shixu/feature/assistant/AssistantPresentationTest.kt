package app.shixu.feature.assistant

import org.junit.Assert.*
import org.junit.Test
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID

class AssistantPresentationTest {
    @Test fun `proposal range uses account timezone and readable same-day labels`() {
        assertEquals("12月8日 周二 14:00–15:30", AssistantTimeFormatter.range(OffsetDateTime.parse("2026-12-08T06:00Z"), OffsetDateTime.parse("2026-12-08T07:30Z"), ZoneId.of("Asia/Shanghai")))
        val cross = AssistantTimeFormatter.range(OffsetDateTime.parse("2026-12-08T15:00Z"), OffsetDateTime.parse("2026-12-08T17:00Z"), ZoneId.of("Asia/Shanghai"))
        assertTrue(cross.contains("12月9日"))
        assertFalse(cross.contains("2026-12"))
    }
    @Test fun `native picker rejects DST gaps and retains chosen overlap offset`() {
        val paris = ZoneId.of("Europe/Paris")
        assertNull(AssistantTimeFormatter.selected(LocalDate.parse("2026-03-29"), LocalTime.of(2, 30), paris))
        val old = OffsetDateTime.parse("2026-10-25T02:30+01:00")
        assertEquals(old, AssistantTimeFormatter.selected(old.toLocalDate(), old.toLocalTime(), paris, old.offset))
        val original = OffsetDateTime.parse("2026-12-08T06:00Z")
        assertEquals("Selecting the same account-local time must preserve the draft representation", original,
            AssistantTimeFormatter.editSelection(original, LocalDate.of(2026, 12, 8), LocalTime.of(14, 0), ZoneId.of("Asia/Shanghai")))
    }
    @Test fun `workspace names use cached labels and never expose unknown UUID`() {
        val id = UUID.randomUUID()
        assertEquals("研发组", assistantWorkspaceName(id, mapOf(id to "研发组")))
        assertEquals("当前团队工作区", assistantWorkspaceName(id, emptyMap()))
        assertEquals("当前团队工作区", assistantWorkspaceName(null, emptyMap()))
    }
    @Test fun `Markdown supports emphasis code lists and quotes while markup stays inert text`() {
        val blocks = parseAssistantMarkdown("**重点** `14:00`\n- 第一项\n1. 第二项\n> 引用\n<script>alert(1)</script>")
        assertTrue(blocks.first().runs.any { it.bold && it.text == "重点" })
        assertTrue(blocks.first().runs.any { it.code && it.text == "14:00" })
        assertEquals(MarkdownBlockKind.BULLET, blocks[1].kind)
        assertEquals(MarkdownBlockKind.NUMBERED, blocks[2].kind)
        assertEquals(MarkdownBlockKind.QUOTE, blocks[3].kind)
        assertEquals("<script>alert(1)</script>", blocks[4].runs.joinToString("") { it.text })
    }
    @Test fun `provider preset defaults match supported examples without carrying keys`() {
        assertEquals("gpt-4o-mini", ProviderPreset.OPENAI.modelName)
        assertEquals("deepseek-chat", ProviderPreset.DEEPSEEK.modelName)
        assertEquals("qwen-vl-plus", ProviderPreset.DASHSCOPE.modelName)
        assertTrue(ProviderPreset.DASHSCOPE.vision)
        assertFalse(ProviderPreset.ARK.vision)
        assertFalse(ProviderPreset.CUSTOM.vision)
        assertTrue(ProviderPreset.ARK.modelName.isBlank())
        val preset = ProviderEditorState(apiKey = "unsaved-key", asrApiKey = "unsaved-asr").withPreset(ProviderPreset.DEEPSEEK)
        assertEquals("", preset.apiKey)
        assertEquals("", preset.asrApiKey)
    }
}
