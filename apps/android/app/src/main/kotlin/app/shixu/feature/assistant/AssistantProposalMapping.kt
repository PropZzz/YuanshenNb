package app.shixu.feature.assistant

import app.shixu.core.network.generated.models.*
import java.util.UUID
import app.shixu.feature.capture.CaptureCard
import java.time.OffsetDateTime

sealed interface AssistantCommand {
    data class Create(val request: CreateScheduleItemRequest) : AssistantCommand
    data class Update(val id: UUID, val request: UpdateScheduleItemRequest, val expectedUpdatedAt: OffsetDateTime) : AssistantCommand
    data class Rescue(val request: RescueOptionsRequest, val options: RescueOptionsResponse, val plan: RescueOptionPlan) : AssistantCommand
    data class Meeting(val workspaceId: UUID, val request: ConfirmMeetingRequest) : AssistantCommand
}
fun AssistantActionProposal.confirmedCommand(allowOverlap: Boolean = false, strategy: RescueStrategy? = null): AssistantCommand {
    require(status == AssistantActionProposal.Status.pending) { "该提案已处理，请刷新对话" }
    require(conflicts.none { it.isHardConflict }) { "存在时间冲突，请先调整时间或请求重排" }
    require(conflicts.isEmpty() || allowOverlap) { "请先明确同意时间重叠" }
    return when (kind) {
        AssistantActionProposal.Kind.create_schedule -> {
            val draft = requireNotNull(createDraft) { "新建提案缺少日程草稿" }
            require(draft.suggestedAction != CaptureDraft.SuggestedAction.confirm_overlap || allowOverlap) { "请先明确同意时间重叠" }
            AssistantCommand.Create(CaptureCard(draft, overlapApproved = allowOverlap).createRequest())
        }
        AssistantActionProposal.Kind.update_schedule -> {
            val before = requireNotNull(item) { "修改提案缺少原日程" }
            require(before.meetingProposalId == null) { "团队会议需要通过团队回执操作" }
            AssistantCommand.Update(before.id, requireNotNull(update) { "修改内容缺失" }.copy(allowOverlap = allowOverlap), before.updatedAt)
        }
        AssistantActionProposal.Kind.cancel_schedule -> {
            val before = requireNotNull(item) { "取消提案缺少原日程" }
            require(before.meetingProposalId == null) { "团队会议需要通过团队回执操作" }
            AssistantCommand.Update(before.id, UpdateScheduleItemRequest(status = ScheduleStatus.cancelled), before.updatedAt)
        }
        AssistantActionProposal.Kind.apply_rescue -> {
            val request = requireNotNull(rescueRequest) { "救援请求缺失" }
            val options = requireNotNull(rescueOptions) { "救援方案缺失，请重新计算" }
            val selected = requireNotNull(options.options.firstOrNull { it.strategy == strategy && it.feasible }) { "请选择可行的救援策略" }
            require(selected.optionHash.isNotBlank() && options.baselineVersion.isNotBlank()) { "救援校验信息缺失，请重新计算" }
            AssistantCommand.Rescue(request, options, selected)
        }
        AssistantActionProposal.Kind.confirm_meeting -> AssistantCommand.Meeting(requireNotNull(workspaceId) { "工作区缺失" }, requireNotNull(meeting) { "会议方案缺失" })
    }
}
