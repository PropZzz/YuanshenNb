package app.shixu.feature.assistant

import app.shixu.core.network.generated.models.*
import app.shixu.feature.capture.draft
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID
import java.time.OffsetDateTime
import java.time.LocalDate

class AssistantProposalMappingTest {
    @Test fun `pending creation maps to existing schedule contract only after explicit overlap consent`() {
        val proposal = AssistantActionProposal(emptyList(), UUID.randomUUID(), AssistantActionProposal.Kind.create_schedule,
            AssistantActionProposal.Status.pending, "会议", createDraft = draft().copy(suggestedAction = CaptureDraft.SuggestedAction.confirm_overlap))
        assertThrows(IllegalArgumentException::class.java) { proposal.confirmedCommand() }
        val command = proposal.confirmedCommand(allowOverlap = true) as AssistantCommand.Create
        assertTrue(command.request.allowOverlap == true)
        assertEquals("会议", command.request.title)
    }
    @Test fun `applied proposal and malformed rescue cannot execute`() {
        val applied = AssistantActionProposal(emptyList(), UUID.randomUUID(), AssistantActionProposal.Kind.create_schedule,
            AssistantActionProposal.Status.applied, "已经确认", createDraft = draft())
        assertThrows(IllegalArgumentException::class.java) { applied.confirmedCommand() }
        val incomplete = applied.copy(status = AssistantActionProposal.Status.pending, kind = AssistantActionProposal.Kind.apply_rescue)
        assertThrows(IllegalArgumentException::class.java) { incomplete.confirmedCommand() }
    }
    @Test fun `updates cancellations rescue and meeting retain authoritative payloads`() {
        val now = OffsetDateTime.parse("2026-12-07T01:00Z")
        val item = ScheduleItemDTO(ScheduleCategory.routine, CognitiveLoad.low, now, 60, now.plusHours(1), Flexibility.flexible,
            UUID.randomUUID(), "", 10, now, ScheduleStatus.planned, "旧日程", now, UUID.randomUUID())
        val base = AssistantActionProposal(emptyList(), UUID.randomUUID(), AssistantActionProposal.Kind.update_schedule,
            AssistantActionProposal.Status.pending, "修改", item = item, update = UpdateScheduleItemRequest(title = "新标题"))
        assertEquals("新标题", (base.confirmedCommand() as AssistantCommand.Update).request.title)
        assertEquals(item.updatedAt, (base.confirmedCommand() as AssistantCommand.Update).expectedUpdatedAt)
        assertEquals(ScheduleStatus.cancelled, (base.copy(kind = AssistantActionProposal.Kind.cancel_schedule).confirmedCommand() as AssistantCommand.Update).request.status)
        val day = LocalDate.parse("2026-12-07")
        val task = UrgentTaskDTO(CognitiveLoad.high, now.plusHours(3), 60, "紧急任务")
        val request = RescueOptionsRequest(day = day, triggerReason = RescueTriggerReason.urgent_task, urgentTask = task)
        val plan = RescueOptionPlan(
            deferredCount = 0,
            diffItems = emptyList(),
            energyMatchScore = 82,
            explanationTags = emptyList(),
            fatigueRiskLevel = RescueOptionPlan.FatigueRiskLevel.low,
            feasible = true,
            movedCount = 1,
            optionHash = "hash-from-server",
            overdueRiskCount = 0,
            recommended = true,
            recoveryMinutes = 15,
            strategy = RescueStrategy.protect_deadline,
            summary = "方案",
        )
        val rescue = base.copy(kind = AssistantActionProposal.Kind.apply_rescue, rescueRequest = request, rescueOptions = RescueOptionsResponse(baselineVersion = "baseline", day = day, options = listOf(plan)))
        val selected = rescue.confirmedCommand(strategy = RescueStrategy.protect_deadline) as AssistantCommand.Rescue
        assertEquals("hash-from-server", selected.plan.optionHash)
        assertEquals("baseline", selected.options.baselineVersion)
        val meeting = ConfirmMeetingRequest(CognitiveLoad.medium, now.plusHours(1), listOf(item.userId.toString()), now, "团队会")
        val team = base.copy(kind = AssistantActionProposal.Kind.confirm_meeting, workspaceId = UUID.randomUUID(), meeting = meeting)
        assertEquals(meeting, (team.confirmedCommand() as AssistantCommand.Meeting).request)
    }
}
