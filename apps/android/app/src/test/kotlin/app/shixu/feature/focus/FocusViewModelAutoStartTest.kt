package app.shixu.feature.focus

import app.shixu.core.network.generated.models.*
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

class FocusViewModelAutoStartTest {
 private val owner = UUID.randomUUID()
 private val start = Instant.parse("2026-12-11T04:00:13Z")
 private var now = start.minusSeconds(301)
 private val machine = ScheduledFocusAutoStart { now }
 private val item = ScheduleItemDTO(category = ScheduleCategory.deep_work, cognitiveLoad = CognitiveLoad.high, createdAt = OffsetDateTime.ofInstant(start, ZoneOffset.UTC), durationMinutes = 30, endAt = OffsetDateTime.ofInstant(start.plusSeconds(1800), ZoneOffset.UTC), flexibility = Flexibility.flexible, id = UUID.randomUUID(), notes = "", reminderMinutes = 0, startAt = OffsetDateTime.ofInstant(start, ZoneOffset.UTC), status = ScheduleStatus.planned, title = "测试日程", updatedAt = OffsetDateTime.ofInstant(start, ZoneOffset.UTC), userId = owner)
 private fun check(busy: Boolean = false, auto: Boolean = true, epoch: Long = 1) = machine.reconcile(owner, epoch, listOf(item), auto, 5, busy)
 @Test fun preStartBoundaryAndSecondsCountdown() {
  assertNull(check().prompt); now = start.minusSeconds(300); assertEquals(300L, check().prompt?.remainingSeconds)
  now = start.minusSeconds(268); assertEquals(268L, check().prompt?.remainingSeconds)
 }
 @Test fun onTimeStartIsClaimedOnceAndPauseCannotRearm() {
  check(); now = start; assertEquals(item.id, check().autoStart?.id); machine.started(item);
  now = start.plusSeconds(10); assertNull(check().autoStart); assertNull(check().prompt)
 }
 @Test fun skipIsPerOccurrenceAndRescheduleIsFresh() {
  now = start.minusSeconds(60); check(); machine.skip(item); now = start; assertNull(check().autoStart)
  val moved = item.copy(startAt = item.startAt.plusMinutes(2));
  assertEquals(moved.id, machine.reconcile(owner, 1, listOf(moved), true, 5, false).prompt?.item?.id)
 }
 @Test fun runningTimerConflictRemainsExplicitEvenAfterPause() {
  now = start.minusSeconds(60); assertTrue(check(busy = true).prompt!!.conflict);
  now = start; assertNull(check().autoStart); assertTrue(check().prompt!!.conflict)
 }
 @Test fun failedStartNeedsManualRetryAndIdentityChangeClearsMemory() {
  now = start; check(); machine.failed(item, "offline"); assertNull(check().autoStart); assertEquals("offline", check().prompt?.error)
  machine.skip(item); assertEquals(item.id, check(epoch = 2).autoStart?.id)
  assertNull(machine.reconcile(UUID.randomUUID(), 3, listOf(item), true, 5, false).prompt)
 }
 @Test fun lateArrivalDoesNotBackdateOrStartSilently() {
  now = start.plusSeconds(600); assertNull(check().autoStart); assertTrue(check().prompt!!.late)
 }
 @Test fun disabledAutoStillPromptsAndItemReminderWins() {
  now = start; assertNull(check(auto = false).autoStart); assertNotNull(check(auto = false).prompt)
  machine.reset(); now = start.minusSeconds(300); val customLead = item.copy(reminderMinutes = 2)
  assertNull(machine.reconcile(owner, 1, listOf(customLead), true, 5, false).prompt)
  now = start.minusSeconds(120); assertNotNull(machine.reconcile(owner, 1, listOf(customLead), true, 5, false).prompt)
 }
 @Test fun recoveryAndCompletedAndExpiredNeverStart() {
  now = start; val excluded = listOf(item.copy(category = ScheduleCategory.recovery), item.copy(status = ScheduleStatus.completed), item.copy(endAt = item.startAt), item.copy(userId = UUID.randomUUID()))
  val result = machine.reconcile(owner, 1, excluded, true, 5, false); assertNull(result.autoStart); assertNull(result.prompt)
 }
}
