package app.shixu.feature.assistant

import java.time.*
import java.util.UUID
import java.time.format.DateTimeFormatter
import java.util.Locale

object AssistantTimeFormatter {
    private val dayFormat = DateTimeFormatter.ofPattern("M月d日 E", Locale.SIMPLIFIED_CHINESE)
    private val clockFormat = DateTimeFormatter.ofPattern("HH:mm", Locale.SIMPLIFIED_CHINESE)
    fun point(value: OffsetDateTime, zone: ZoneId): String = value.atZoneSameInstant(zone).let { "${dayFormat.format(it)} ${clockFormat.format(it)}" }
    fun range(start: OffsetDateTime, end: OffsetDateTime, zone: ZoneId): String {
        val from = start.atZoneSameInstant(zone)
        val to = end.atZoneSameInstant(zone)
        return if (from.toLocalDate() == to.toLocalDate()) "${dayFormat.format(from)} ${clockFormat.format(from)}–${clockFormat.format(to)}"
        else "${point(start, zone)} – ${point(end, zone)}"
    }
    fun selected(date: LocalDate, time: LocalTime, zone: ZoneId, preferred: ZoneOffset? = null): OffsetDateTime? {
        val local = date.atTime(time)
        val offsets = zone.rules.getValidOffsets(local)
        if (offsets.isEmpty()) return null
        return local.atOffset(preferred?.takeIf { it in offsets } ?: offsets.first())
    }
    fun editSelection(initial: OffsetDateTime, date: LocalDate, time: LocalTime, zone: ZoneId): OffsetDateTime? =
        selected(date, time, zone, initial.atZoneSameInstant(zone).offset)?.withOffsetSameInstant(initial.offset)
}
fun assistantWorkspaceName(id: UUID?, names: Map<UUID, String>): String = names[id]?.takeIf { it.isNotBlank() } ?: "当前团队工作区"
