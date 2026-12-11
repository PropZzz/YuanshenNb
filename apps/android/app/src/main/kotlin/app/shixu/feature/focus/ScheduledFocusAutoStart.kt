package app.shixu.feature.focus

import app.shixu.core.network.generated.models.ScheduleCategory
import app.shixu.core.network.generated.models.ScheduleItemDTO
import app.shixu.core.network.generated.models.ScheduleStatus
import java.time.Instant
import java.util.UUID

data class UpcomingAutoStartPrompt(
 val item: ScheduleItemDTO,
 val remainingSeconds: Long,
 val late: Boolean,
 val lateMinutes: Long,
 val conflict: Boolean,
 val error: String? = null,
)

/** Memory only, scoped to one authenticated user and login epoch. No schedule solving. */
internal class ScheduledFocusAutoStart(private val clock: () -> Instant) {
 private enum class Status { PROMPTED, STARTING, AUTO_STARTED, SKIPPED, FAILED }
 private data class Entry(val status: Status, val conflict: Boolean = false, val error: String? = null)
 data class Decision(val prompt: UpcomingAutoStartPrompt? = null, val autoStart: ScheduleItemDTO? = null)
 private var identity: Pair<UUID?, Long>? = null
 private val records = mutableMapOf<String, Entry>()
 private val seenBeforeStart = mutableSetOf<String>()
 private fun key(item: ScheduleItemDTO) = item.id.toString() + ":" + item.startAt.toInstant()
 fun reset() { identity = null; records.clear(); seenBeforeStart.clear() }
 fun skip(item: ScheduleItemDTO) { records[key(item)] = Entry(Status.SKIPPED) }
 fun started(item: ScheduleItemDTO) { records[key(item)] = Entry(Status.AUTO_STARTED) }
 fun failed(item: ScheduleItemDTO, error: String) { records[key(item)] = Entry(Status.FAILED, error = error) }
 fun claim(item: ScheduleItemDTO): Boolean {
  if (records.values.any { it.status == Status.STARTING }) return false
  records[key(item)] = Entry(Status.STARTING); return true
 }
 fun reconcile(owner: UUID?, epoch: Long, items: List<ScheduleItemDTO>, auto: Boolean, leadMinutes: Long, busy: Boolean): Decision {
  val current = owner to epoch
  if (identity != current) { reset(); identity = current }
  if (owner == null) return Decision()
  val now = clock()
  val candidates = items.filter { it.userId == owner && it.category != ScheduleCategory.recovery &&
   (it.status == ScheduleStatus.planned || it.status == ScheduleStatus.in_progress) &&
   it.endAt.toInstant().isAfter(it.startAt.toInstant()) && it.endAt.toInstant().isAfter(now)
  }.sortedWith(compareBy<ScheduleItemDTO> { it.startAt.toInstant() }.thenBy { it.id })
  var prompt: UpcomingAutoStartPrompt? = null
  for (item in candidates) {
   val key = key(item); val start = item.startAt.toInstant(); var entry = records[key]
   if (now.isBefore(start)) seenBeforeStart.add(key)
   if (entry != null && entry.status !in listOf(Status.PROMPTED, Status.FAILED)) continue
   val lead = if (item.reminderMinutes > 0) item.reminderMinutes else leadMinutes.coerceIn(1, 30)
   if (now.isBefore(start.minusSeconds(lead * 60))) continue
   if (busy && entry?.status != Status.FAILED) { entry = Entry(Status.PROMPTED, conflict = true); records[key] = entry }
   val lateness = now.toEpochMilli() - start.toEpochMilli()
   if (lateness >= 0 && auto && !busy && entry?.conflict != true && entry?.status != Status.FAILED &&
    (lateness <= 60000 || key in seenBeforeStart) && claim(item)) return Decision(autoStart = item)
   if (entry == null) { entry = Entry(Status.PROMPTED); records[key] = entry }
   if (prompt == null) prompt = UpcomingAutoStartPrompt(item, ((start.toEpochMilli() - now.toEpochMilli() + 999) / 1000).coerceAtLeast(0), lateness > 60000, (lateness / 60000).coerceAtLeast(0), busy || entry.conflict, entry.error)
  }
  return Decision(prompt)
 }
}
