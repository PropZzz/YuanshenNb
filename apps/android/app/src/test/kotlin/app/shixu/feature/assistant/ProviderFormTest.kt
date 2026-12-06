package app.shixu.feature.assistant

import org.junit.Assert.*
import org.junit.Test

class ProviderFormTest {
    @Test fun `preset switch never carries secret into another provider`() {
        val current = ProviderEditorState(apiKey = "secret", asrApiKey = "asr-secret")
        val changed = current.withPreset(ProviderPreset.GEMINI)
        assertEquals("", changed.apiKey)
        assertEquals("", changed.asrApiKey)
        assertEquals("gemini", changed.providerKind)
        assertTrue(changed.baseUrl.startsWith("https://"))
    }
    @Test fun `new profile requires key but editing may retain it`() {
        val state = ProviderEditorState(name = "test", baseUrl = "https://api.example.com/v1", model = "model")
        assertNotNull(state.validationError())
        assertNull(state.copy(editingId = java.util.UUID.randomUUID()).validationError())
    }
}
