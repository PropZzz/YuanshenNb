package app.shixu.feature.capture

import app.shixu.core.network.generated.models.*
import java.time.Duration
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

enum class CaptureSaveState { READY, SAVED, FAILED, UNCERTAIN }

data class CaptureCard(
    val draft: CaptureDraft,
    val selected: Boolean = true,
    val title: String = draft.title,
    val start: String = draft.startAt.toString(),
    val end: String = draft.endAt.toString(),
    val category: ScheduleCategory = draft.category,
    val cognitiveLoad: CognitiveLoad = draft.cognitiveLoad,
    val flexibility: Flexibility = draft.flexibility,
    val overlapApproved: Boolean = false,
    val saveState: CaptureSaveState = CaptureSaveState.READY,
    val message: String? = null,
    val manual: Boolean = false,
    val id: String = UUID.randomUUID().toString(),
) {
    val editable: Boolean get() = saveState == CaptureSaveState.READY || saveState == CaptureSaveState.FAILED
    val requiresReparse: Boolean get() = !manual && (title != draft.title || start != draft.startAt.toString() ||
        end != draft.endAt.toString() || category != draft.category || cognitiveLoad != draft.cognitiveLoad || flexibility != draft.flexibility)
    fun previousDraft(): CaptureDraft {
        val from = OffsetDateTime.parse(start).withOffsetSameInstant(ZoneOffset.UTC)
        val to = OffsetDateTime.parse(end).withOffsetSameInstant(ZoneOffset.UTC)
        require(title.trim().isNotEmpty()) { "请填写日程标题" }
        require(to.isAfter(from)) { "结束时间必须晚于开始时间" }
        return draft.copy(title = title.trim(), startAt = from, endAt = to, category = category, cognitiveLoad = cognitiveLoad, flexibility = flexibility)
    }
    fun createRequest(): CreateScheduleItemRequest {
        require(!requiresReparse) { "草稿已修改，请重新解析以更新冲突与救援建议" }
        require(draft.suggestedAction != CaptureDraft.SuggestedAction.trigger_rescue) { "该草稿需要进入救援重排" }
        val edited = previousDraft()
        return CreateScheduleItemRequest(
            title = edited.title, startAt = edited.startAt, endAt = edited.endAt, category = edited.category,
            cognitiveLoad = edited.cognitiveLoad, flexibility = edited.flexibility, notes = edited.notes,
            deadlineAt = edited.deadlineAt, presentation = edited.presentation, reminderMinutes = edited.reminderMinutes,
            allowOverlap = overlapApproved,
        )
    }
    fun rescueRequest(): RescueOptionsRequest {
        require(!requiresReparse) { "草稿已修改，请重新解析后进入救援" }
        val edited = previousDraft()
        val base = requireNotNull(draft.rescuePrefill) { "救援预填信息缺失，请重新解析" }
        val task = requireNotNull(base.urgentTask) { "救援任务缺失，请重新解析" }
        return base.copy(urgentTask = task.copy(
            title = edited.title, notes = edited.notes, cognitiveLoad = edited.cognitiveLoad,
            durationMinutes = Duration.between(edited.startAt, edited.endAt).toMinutes(),
            deadlineAt = edited.deadlineAt ?: edited.endAt,
        ))
    }
}
