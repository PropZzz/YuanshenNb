package app.shixu.feature.assistant

import java.util.UUID
import app.shixu.core.network.generated.models.AIProviderConfigDTO
import app.shixu.core.network.generated.models.AIProviderConfigRequest

enum class ProviderPreset(val label: String, val kind: String, val base: String, val modelName: String, val vision: Boolean, val audio: Boolean) {
    GEMINI("Gemini", "gemini", "https://generativelanguage.googleapis.com", "gemini-2.5-flash", true, true),
    OPENAI("OpenAI", "openai_compat", "https://api.openai.com/v1", "gpt-4o-mini", true, false),
    DASHSCOPE("通义千问", "openai_compat", "https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen-vl-plus", true, false),
    DEEPSEEK("DeepSeek", "openai_compat", "https://api.deepseek.com", "deepseek-chat", false, false),
    ARK("豆包 · 火山方舟", "openai_compat", "https://ark.cn-beijing.volces.com/api/v3", "", false, false),
    CUSTOM("自定义兼容端点", "openai_compat", "", "", false, false),
}

data class ProviderEditorState(
    val editingId: UUID? = null,
    val name: String = "",
    val providerKind: String = "openai_compat",
    val baseUrl: String = "https://api.openai.com/v1",
    val model: String = "gpt-4o-mini",
    val apiKey: String = "",
    val keyMask: String = "",
    val supportsVision: Boolean = true,
    val supportsAudio: Boolean = false,
    val asrBaseUrl: String = "",
    val asrModel: String = "",
    val asrApiKey: String = "",
    val asrKeyMask: String = "",
    val activate: Boolean = false,
) {
    fun withPreset(preset: ProviderPreset): ProviderEditorState = ProviderEditorState(
        name = preset.label, providerKind = preset.kind, baseUrl = preset.base, model = preset.modelName,
        supportsVision = preset.vision, supportsAudio = preset.audio,
    )
    fun validationError(): String? = when {
        name.isBlank() || baseUrl.isBlank() || model.isBlank() -> "请填写配置名称、Base URL 和模型"
        editingId == null && apiKey.isBlank() -> "新配置需要 API Key"
        (asrBaseUrl.isNotBlank() || asrModel.isNotBlank() || asrApiKey.isNotBlank()) && (asrBaseUrl.isBlank() || asrModel.isBlank()) -> "独立语音转写需要完整的 Base URL 与模型"
        else -> null
    }
    fun request(): AIProviderConfigRequest = AIProviderConfigRequest(
        baseUrl = baseUrl.trim(), model = model.trim(), name = name.trim(),
        providerKind = AIProviderConfigRequest.ProviderKind.entries.first { it.value == providerKind },
        activate = activate, apiKey = apiKey.trim().ifBlank { null }, supportsVision = supportsVision, supportsAudio = supportsAudio,
        asrBaseUrl = asrBaseUrl.trim(), asrModel = asrModel.trim(), asrApiKey = asrApiKey.trim().ifBlank { null },
    )
    companion object {
        fun from(profile: AIProviderConfigDTO) = ProviderEditorState(
            editingId = profile.id, name = profile.name, providerKind = profile.providerKind.value,
            baseUrl = profile.baseUrl, model = profile.model, keyMask = profile.apiKeyMask,
            supportsVision = profile.supportsVision, supportsAudio = profile.supportsAudio,
            asrBaseUrl = profile.asrBaseUrl, asrModel = profile.asrModel, asrKeyMask = profile.asrApiKeyMask,
        )
    }
}
