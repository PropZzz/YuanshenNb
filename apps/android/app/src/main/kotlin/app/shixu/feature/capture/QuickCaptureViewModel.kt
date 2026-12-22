package app.shixu.feature.capture

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.shixu.core.network.ApiResult
import app.shixu.core.network.ErrorMessageMapper
import app.shixu.core.network.generated.models.*
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.OffsetDateTime
import java.time.ZoneId
import javax.inject.Inject

data class QuickCaptureState(
    val session: CaptureSession? = null,
    val capabilities: AICaptureCapabilitiesResponse? = null,
    val loadingCapabilities: Boolean = true,
    val text: String = "",
    val media: List<CaptureMedia> = emptyList(),
    val cards: List<CaptureCard> = emptyList(),
    val parsing: Boolean = false,
    val saving: Boolean = false,
    val transcript: String = "",
    val warnings: List<String> = emptyList(),
    val error: String? = null,
)

@HiltViewModel
class QuickCaptureViewModel @Inject constructor(private val repository: CaptureDataSource) : ViewModel() {
    private val mutableState = MutableStateFlow(QuickCaptureState())
    val state = mutableState.asStateFlow()
    private var operation: Job? = null
    init {
        viewModelScope.launch {
            repository.sessions.distinctUntilChanged().collect { session ->
                if (state.value.session?.key != session?.key || state.value.loadingCapabilities) {
                    operation?.cancel()
                    mutableState.value = QuickCaptureState(session = session, loadingCapabilities = session != null)
                    if (session != null) loadCapabilities(session.key)
                } else mutableState.update { it.copy(session = session) }
            }
        }
    }
    private fun loadCapabilities(key: String) {
        operation = viewModelScope.launch {
            val result = repository.capabilities()
            if (state.value.session?.key != key) return@launch
            mutableState.update { current -> when (result) {
                is ApiResult.Success -> current.copy(capabilities = result.data, loadingCapabilities = false)
                is ApiResult.HttpError -> current.copy(loadingCapabilities = false, error = ErrorMessageMapper.messageFor(result))
                is ApiResult.NetworkError -> current.copy(loadingCapabilities = false, error = ErrorMessageMapper.messageFor(result))
            } }
        }
    }
    fun setText(text: String) { if (!state.value.saving && !state.value.parsing) mutableState.update { it.copy(text = text.take(12000), error = null) } }
    fun reportError(message: String) { mutableState.update { it.copy(error = message) } }
    fun addMedia(media: CaptureMedia) {
        val current = state.value
        if (current.saving || current.parsing || current.session == null) return
        if (current.media.size >= (current.capabilities?.maxAttachments ?: 3).coerceAtMost(3)) { reportError("每次最多添加 3 个附件"); return }
        // JSON contains Base64, so leave margin below the server's 6 MiB route limit.
        if (current.media.sumOf { it.dataBase64.length } + media.dataBase64.length > 5_800_000) { reportError("附件总量过大，请减少图片或录音"); return }
        mutableState.update { it.copy(media = it.media + media, error = null) }
    }
    fun removeMedia(index: Int) { if (!state.value.saving && !state.value.parsing) mutableState.update { it.copy(media = it.media.filterIndexed { idx, _ -> idx != index }) } }
    fun updateCard(index: Int, update: (CaptureCard) -> CaptureCard) {
        if (state.value.saving || state.value.parsing) return
        mutableState.update { it.copy(cards = it.cards.mapIndexed { idx, card -> if (idx == index && card.editable) update(card) else card }) }
    }
    fun addManualDraft() = addDatedDraft(null)

    fun addDatedDraft(day: java.time.LocalDate?) {
        if (state.value.session == null || state.value.saving || state.value.parsing) return
        if (state.value.cards.count { it.editable } >= 20) { reportError("每轮最多 20 条草稿"); return }
        val zone = state.value.session?.zone ?: ZoneId.systemDefault()
        val local = java.time.ZonedDateTime.now(zone).withSecond(0).withNano(0)
        val now = if (day == null || day == local.toLocalDate()) local.toOffsetDateTime()
            else day.atTime(9, 0).atZone(zone).toOffsetDateTime()
        val draft = CaptureDraft(ScheduleCategory.routine, CognitiveLoad.low, emptyList(), now.plusMinutes(30), Flexibility.flexible,
            emptyList(), now, CaptureDraft.SuggestedAction.create_direct, "")
        mutableState.update { it.copy(cards = it.cards + CaptureCard(draft, title = it.text.trim(), manual = true), error = null) }
    }
    fun parse() {
        val current = state.value
        val session = current.session ?: return
        if (current.parsing || current.saving) return
        if (current.capabilities?.enabled != true) { reportError("AI 尚未启用，可使用手动录入"); return }
        if (current.text.isNotBlank() && !current.capabilities.supportsText) { reportError("当前服务不支持文字解析，可手动录入"); return }
        if (current.media.any { it.kind == "image" && !current.capabilities.supportsImage || it.kind == "audio" && !current.capabilities.supportsAudio }) {
            reportError("当前服务不支持部分附件，请移除后重试"); return
        }
        if (current.media.any { it.kind == "audio" && it.mimeType !in current.capabilities.supportedAudioMimeTypes }) {
            reportError("当前服务不支持这段录音，请移除后重试"); return
        }
        if (current.text.isBlank() && current.media.isEmpty() && current.cards.none { it.editable }) { reportError("请输入内容或添加图片、录音"); return }
        val previous = try { current.cards.filter { it.editable }.map { it.previousDraft() } }
            catch (_: Exception) { reportError("请先填写标题并选择有效起止时间"); return }
        val request = AICaptureParseRequest(
            clientNow = OffsetDateTime.now(session.zone), timezone = session.zone.id, text = current.text,
            attachments = current.media.map { media -> CaptureAttachment(media.dataBase64,
                CaptureAttachment.Kind.entries.first { it.value == media.kind }, CaptureAttachment.MimeType.entries.first { it.value == media.mimeType }) },
            previousDrafts = previous,
        )
        mutableState.update { it.copy(parsing = true, error = null) }
        operation = viewModelScope.launch {
            val result = repository.parse(request)
            if (state.value.session?.key != session.key) return@launch
            mutableState.update { currentState -> when (result) {
                is ApiResult.Success -> currentState.copy(parsing = false, text = "", media = emptyList(), cards = currentState.cards.filter { !it.editable } + result.data.drafts.map(::CaptureCard), transcript = result.data.transcript, warnings = result.data.warnings)
                is ApiResult.HttpError -> currentState.copy(parsing = false, error = ErrorMessageMapper.messageFor(result))
                is ApiResult.NetworkError -> currentState.copy(parsing = false, error = ErrorMessageMapper.messageFor(result))
            } }
        }
    }
    fun confirmSelected() {
        val current = state.value
        val key = current.session?.key ?: return
        if (current.parsing || current.saving) return
        val pending = current.cards.withIndex().filter { it.value.selected && it.value.editable && it.value.draft.suggestedAction != CaptureDraft.SuggestedAction.trigger_rescue }
        if (pending.isEmpty()) return
        val requests = try { pending.map { it.index to it.value.createRequest() } }
            catch (error: Exception) { reportError(error.message ?: "请检查起止时间是否有效"); return }
        if (pending.any { it.value.draft.suggestedAction == CaptureDraft.SuggestedAction.confirm_overlap && !it.value.overlapApproved }) {
            reportError("请审阅冲突并勾选允许重叠后再确认"); return
        }
        mutableState.update { it.copy(saving = true, error = null) }
        operation = viewModelScope.launch {
            for ((index, request) in requests) {
                if (state.value.session?.key != key) return@launch
                val result = repository.create(request)
                if (state.value.session?.key != key) return@launch
                val uncertain = result is ApiResult.NetworkError || (result is ApiResult.HttpError && result.httpCode >= 500)
                mutableState.update { state -> state.copy(cards = state.cards.mapIndexed { idx, card -> if (idx != index) card else when (result) {
                    is ApiResult.Success -> card.copy(saveState = CaptureSaveState.SAVED, selected = false, message = "已添加到日程，提醒已刷新")
                    is ApiResult.HttpError -> card.copy(saveState = if (uncertain) CaptureSaveState.UNCERTAIN else CaptureSaveState.FAILED, message = ErrorMessageMapper.messageFor(result))
                    is ApiResult.NetworkError -> card.copy(saveState = CaptureSaveState.UNCERTAIN, message = "结果尚不确定，请先到日历核对，避免重复创建")
                } }) }
                if (result !is ApiResult.Success) break
            }
            mutableState.update { it.copy(saving = false) }
        }
    }
}
