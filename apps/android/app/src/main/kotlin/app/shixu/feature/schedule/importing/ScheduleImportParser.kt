package app.shixu.feature.schedule.importing

import app.shixu.core.network.ShixuJson
import app.shixu.core.network.generated.models.CognitiveLoad
import app.shixu.core.network.generated.models.CreateScheduleItemRequest
import app.shixu.core.network.generated.models.Flexibility
import app.shixu.core.network.generated.models.ScheduleCategory
import app.shixu.core.network.generated.models.SchedulePresentation
import app.shixu.core.network.generated.models.SchedulePresentation.AttributeTag
import app.shixu.feature.schedule.appearance
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.time.DateTimeException
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

internal const val IMPORT_FILE_LIMIT = 5 * 1024 * 1024
private const val IMPORT_ROW_LIMIT = 2_000

internal data class ImportEntry(
    val id: Int,
    val title: String,
    val request: CreateScheduleItemRequest? = null,
    val error: String? = null,
)

internal object ScheduleImportParser {
    private val titleKeys = listOf("日程名称", "日程标题", "标题", "名称", "主题", "课程名称", "title", "summary", "name", "subject")
    private val dateKeys = listOf("日期", "开始日期", "日程日期", "上课日期", "date", "day", "startdate")
    private val startKeys = listOf("开始时间", "开始日期时间", "开始时刻", "start", "startat", "starttime", "dtstart")
    private val endKeys = listOf("结束时间", "结束日期时间", "结束时刻", "end", "endat", "endtime", "dtend")
    private val endDateKeys = listOf("结束日期", "enddate")
    private val durationKeys = listOf("时长", "时长分钟", "时长（分钟）", "duration", "durationminutes", "minutes")
    private val noteKeys = listOf("备注", "说明", "notes", "description", "note")
    private val tagKeys = listOf("属性标签", "标签", "分类", "category", "tag", "categories")
    private val locationKeys = listOf("地点", "教室", "location")
    private val teacherKeys = listOf("教师", "老师", "teacher")
    private val datePattern = Regex("""^(\d{4})[-/.年](\d{1,2})[-/.月](\d{1,2})日?$""")
    private val combinedPattern = Regex("""^(\d{4}[-/.年]\d{1,2}[-/.月]\d{1,2}日?)[T\s]+(.+)$""")
    private val timePattern = Regex("""^(\d{1,2})[:：](\d{2})(?:[:：](\d{2}))?$""")
    private val icsTimePattern = Regex("""^(\d{8})(?:T(\d{4})(\d{2})?(Z)?)?$""", RegexOption.IGNORE_CASE)
    private val timeZonePattern = Regex("""(?:^|;)TZID=(?:"([^"]+)"|([^;]+))""", RegexOption.IGNORE_CASE)
    private val escapedIcs = Regex("""\\([nN,;\\])""")

    fun parse(fileName: String, bytes: ByteArray, zone: ZoneId): List<ImportEntry> {
        require(bytes.isNotEmpty() && bytes.size <= IMPORT_FILE_LIMIT) { "请选择不超过 5 MB 的非空文件" }
        val extension = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        require(extension in setOf("csv", "tsv", "txt", "ics", "json")) { "请选择 CSV、TSV、TXT、ICS 或 JSON 文件" }
        val text = decode(bytes).removePrefix("\uFEFF")
        return when (extension) {
            "ics" -> parseIcs(text, zone)
            "json" -> parseJson(text, zone)
            else -> parseTable(text, extension, zone)
        }
    }

    private fun decode(bytes: ByteArray): String {
        if (bytes.size >= 2) {
            val first = bytes[0].toInt() and 0xFF
            val second = bytes[1].toInt() and 0xFF
            if (first == 0xFF && second == 0xFE || first == 0xFE && second == 0xFF) {
                return bytes.toString(Charsets.UTF_16)
            }
        }
        return try {
            decodeStrict(bytes, Charsets.UTF_8)
        } catch (_: CharacterCodingException) {
            try {
                decodeStrict(bytes, Charset.forName("GB18030"))
            } catch (_: CharacterCodingException) {
                throw IllegalArgumentException("无法识别文件编码，请另存为 UTF-8")
            }
        }
    }

    private fun decodeStrict(bytes: ByteArray, charset: Charset): String = charset.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
        .decode(ByteBuffer.wrap(bytes)).toString()

    private fun parseTable(text: String, extension: String, zone: ZoneId): List<ImportEntry> {
        val header = text.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()
        val separator = if (extension == "tsv") '\t' else listOf(',', '\t', ';').maxBy { delimiter -> header.count { it == delimiter } }
        return parseRows(readDelimited(text, separator), zone)
    }

    fun parseWorksheet(table: List<List<String>>, zone: ZoneId): List<ImportEntry> {
        val header = table.take(16).indexOfFirst { hasRequiredHeaders(it.map(::normalizeHeader)) }
        require(header >= 0) { "工作表中找不到“日程名称”和“开始时间”列" }
        return parseRows(table.drop(header), zone)
    }

    private fun parseRows(table: List<List<String>>, zone: ZoneId): List<ImportEntry> {
        require(table.size >= 2) { "文件需要一行表头和至少一条日程" }
        require(table.size <= IMPORT_ROW_LIMIT + 1) { "每次最多导入 2000 条日程，请分批导入" }
        val fields = table.first().map(::normalizeHeader)
        require(hasRequiredHeaders(fields)) {
            "表头至少需要“日程名称”和“开始时间”"
        }
        return table.drop(1).mapIndexed { index, row ->
            readRecord(index, fields.zip(row).toMap(), zone)
        }
    }

    private fun hasRequiredHeaders(fields: List<String>): Boolean =
        titleKeys.any { normalizeHeader(it) in fields } && startKeys.any { normalizeHeader(it) in fields }

    private fun readDelimited(text: String, separator: Char): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        val row = mutableListOf<String>()
        val field = StringBuilder()
        var inQuotes = false
        var index = 0
        fun finishField() {
            require(row.size < 64) { "文件最多支持 64 列" }
            row.add(field.toString().trim())
            field.clear()
        }
        fun finishRow() {
            finishField()
            if (row.any { it.isNotBlank() }) {
                require(rows.size < IMPORT_ROW_LIMIT + 1) { "每个文件最多 2000 条日程，请分批导入" }
                rows.add(row.toList())
            }
            row.clear()
        }
        while (index < text.length) {
            val char = text[index++]
            when {
                char == '"' && inQuotes && text.getOrNull(index) == '"' -> { field.append('"'); index++ }
                char == '"' && (inQuotes || field.isEmpty()) -> inQuotes = !inQuotes
                char == separator && !inQuotes -> finishField()
                (char == '\n' || char == '\r') && !inQuotes -> {
                    if (char == '\r' && text.getOrNull(index) == '\n') index++
                    finishRow()
                }
                else -> field.append(char)
            }
        }
        require(!inQuotes) { "文件中有未闭合的引号" }
        finishRow()
        return rows
    }

    private fun parseJson(text: String, zone: ZoneId): List<ImportEntry> {
        val root = runCatching { ShixuJson.json.parseToJsonElement(text) }
            .getOrElse { throw IllegalArgumentException("JSON 格式无效") }
        val entries = when (root) {
            is JsonArray -> root
            is JsonObject -> listOf("events", "schedules", "items", "data").firstNotNullOfOrNull { root[it] as? JsonArray }
            else -> null
        } ?: throw IllegalArgumentException("JSON 需要包含日程数组")
        require(entries.size in 1..IMPORT_ROW_LIMIT) { "JSON 需要包含 1 至 2000 条日程" }
        return entries.mapIndexed { index, value ->
            val record = value as? JsonObject
                ?: return@mapIndexed ImportEntry(index, "第 ${index + 1} 条", error = "此条日程需要包含字段")
            val fields = record.mapKeys { normalizeHeader(it.key) }.mapValues { (_, item) ->
                (item as? JsonPrimitive)?.contentOrNull.orEmpty()
            }
            val error = when {
                fields["status"].equals("cancelled", true) -> "此事件已取消"
                !fields["rrule"].isNullOrBlank() || fields["repeat"]?.let { it.isNotBlank() && !it.equals("none", true) } == true -> "请先展开重复事件"
                else -> null
            }
            if (error == null) readRecord(index, fields, zone)
            else ImportEntry(index, readField(fields, titleKeys).ifBlank { "第 ${index + 1} 条" }, error = error)
        }
    }

    private fun readRecord(index: Int, fields: Map<String, String>, zone: ZoneId): ImportEntry {
        fun get(keys: List<String>) = readField(fields, keys)
        val title = get(titleKeys)
        return entry(index, title) {
            val start = parseMoment(get(startKeys), get(dateKeys), zone)
            val endText = get(endKeys)
            val endDate = get(endDateKeys)
            val end = if (endText.isBlank()) {
                val duration = get(durationKeys).ifBlank { "60" }.toLongOrNull()
                require(duration != null && duration in 1..10_080) { "时长需要是 1 至 10080 分钟的整数" }
                start.plusMinutes(duration)
            } else {
                val localStartDate = start.atZoneSameInstant(zone).toLocalDate()
                val rawEnd = parseMoment(endText, endDate.ifBlank { localStartDate.toString() }, zone)
                if (endDate.isBlank() && timePattern.matches(endText) && rawEnd.toInstant() <= start.toInstant()) {
                    parseMoment(endText, localStartDate.plusDays(1).toString(), zone)
                } else rawEnd
            }
            payload(title, start, end, notes(get(noteKeys), get(locationKeys), get(teacherKeys)), get(tagKeys))
        }
    }

    private data class IcsProperty(val header: String, val value: String)

    private fun parseIcs(text: String, zone: ZoneId): List<ImportEntry> {
        val rows = mutableListOf<ImportEntry>()
        var event: MutableMap<String, IcsProperty>? = null
        var nested = 0
        text.replace(Regex("""\r?\n[ \t]"""), "").lineSequence().forEach { raw ->
            val line = raw.trimEnd('\r')
            when {
                line.equals("BEGIN:VEVENT", true) -> {
                    require(event == null) { "ICS 事件嵌套错误" }
                    event = mutableMapOf()
                }
                line.equals("END:VEVENT", true) -> {
                    val current = requireNotNull(event) { "ICS 事件结束标记不匹配" }
                    require(nested == 0) { "ICS 事件内部标记不匹配" }
                    require(rows.size < IMPORT_ROW_LIMIT) { "每个文件最多 2000 条日程，请分批导入" }
                    rows.add(readIcsEvent(rows.size, current, zone))
                    event = null
                }
                event == null -> Unit
                line.startsWith("BEGIN:", true) -> nested++
                line.startsWith("END:", true) -> nested = (nested - 1).coerceAtLeast(0)
                nested == 0 && ':' in line -> {
                    val header = line.substringBefore(':')
                    val key = header.substringBefore(';').uppercase(Locale.ROOT)
                    event?.putIfAbsent(key, IcsProperty(header, line.substringAfter(':')))
                }
            }
        }
        require(event == null) { "ICS 文件缺少 END:VEVENT" }
        require(rows.isNotEmpty()) { "ICS 文件没有可读取的事件" }
        return rows
    }

    private fun readIcsEvent(index: Int, event: Map<String, IcsProperty>, zone: ZoneId): ImportEntry {
        val title = unescapeIcs(event["SUMMARY"]?.value.orEmpty())
        return entry(index, title) {
            require(listOf("RRULE", "RDATE", "EXDATE", "RECURRENCE-ID").none(event::containsKey)) { "请先展开重复事件" }
            require(!event["STATUS"]?.value.equals("CANCELLED", true)) { "此事件已取消" }
            val start = icsMoment(requireNotNull(event["DTSTART"]) { "缺少开始时间" }, zone)
            val end = event["DTEND"]?.let { icsMoment(it, zone) } ?: event["DURATION"]?.value?.let {
                start.plus(Duration.parse(it))
            } ?: throw IllegalArgumentException("ICS 事件缺少结束时间或时长")
            val description = unescapeIcs(event["DESCRIPTION"]?.value.orEmpty())
            val location = unescapeIcs(event["LOCATION"]?.value.orEmpty())
            payload(title, start, end, notes(description, location, ""), unescapeIcs(event["CATEGORIES"]?.value.orEmpty()))
        }
    }

    private fun icsMoment(property: IcsProperty, fallback: ZoneId): OffsetDateTime {
        val match = requireNotNull(icsTimePattern.matchEntire(property.value.trim())) { "ICS 日期时间格式无效" }
        val (date, clock, seconds, utc) = match.destructured
        val day = LocalDate.parse(date, DateTimeFormatter.BASIC_ISO_DATE)
        val local = day.atTime(if (clock.isEmpty()) LocalTime.MIDNIGHT else {
            LocalTime.of(clock.take(2).toInt(), clock.takeLast(2).toInt(), seconds.toIntOrNull() ?: 0)
        })
        if (utc.isNotEmpty()) return local.atOffset(ZoneOffset.UTC)
        val zoneName = timeZonePattern.find(property.header)?.groupValues?.drop(1)?.firstOrNull { it.isNotBlank() }
        return localMoment(local, zoneName?.let(ZoneId::of) ?: fallback)
    }

    private fun unescapeIcs(value: String) = escapedIcs.replace(value) { match ->
        match.groupValues[1].let { if (it.equals("n", true)) "\n" else it }
    }

    private fun entry(index: Int, title: String, parse: () -> CreateScheduleItemRequest): ImportEntry {
        val label = title.ifBlank { "第 ${index + 1} 条" }
        return try {
            ImportEntry(index, label, request = parse())
        } catch (_: DateTimeException) {
            ImportEntry(index, label, error = "日期、时间或时区无效")
        } catch (error: IllegalArgumentException) {
            ImportEntry(index, label, error = error.message ?: "无法读取此条日程")
        } catch (_: ArithmeticException) {
            ImportEntry(index, label, error = "时间超出范围")
        }
    }

    private fun parseMoment(value: String, day: String, zone: ZoneId): OffsetDateTime {
        runCatching { OffsetDateTime.parse(value) }.getOrNull()?.let { return it }
        val combined = combinedPattern.matchEntire(value)
        val date = combined?.groupValues?.get(1) ?: day
        val time = combined?.groupValues?.get(2) ?: value
        val d = requireNotNull(datePattern.matchEntire(date)) { "请提供 YYYY-MM-DD 日期" }
        val t = requireNotNull(timePattern.matchEntire(time)) { "时间应为 HH:mm 或带时区的完整时间" }
        val local = LocalDateTime.of(
            LocalDate.of(d.groupValues[1].toInt(), d.groupValues[2].toInt(), d.groupValues[3].toInt()),
            LocalTime.of(t.groupValues[1].toInt(), t.groupValues[2].toInt(), t.groupValues[3].toIntOrNull() ?: 0),
        )
        return localMoment(local, zone)
    }

    private fun localMoment(local: LocalDateTime, zone: ZoneId): OffsetDateTime {
        val offsets = zone.rules.getValidOffsets(local)
        require(offsets.size == 1) { "该本地时刻处于时钟切换区间，请提供 UTC 或偏移时间" }
        return local.atOffset(offsets.single())
    }

    private fun payload(title: String, start: OffsetDateTime, end: OffsetDateTime, notes: String, tag: String): CreateScheduleItemRequest {
        require(title.isNotBlank()) { "缺少日程名称" }
        require(title.codePointCount(0, title.length) <= 200) { "日程名称不能超过 200 字" }
        require(start.year in 1..9999 && end.year in 1..9999) { "请使用 0001 至 9999 年间的日期" }
        require(end.toInstant() > start.toInstant()) { "结束时间需要晚于开始时间" }
        val attribute = AttributeTag.entries.firstOrNull { it.value == tag || it.appearance.label == tag }
        val directCategory = ScheduleCategory.decode(tag) ?: when (tag) {
            "深度工作", "深度专注" -> ScheduleCategory.deep_work
            "协同会议" -> ScheduleCategory.meeting
            "恢复缓冲" -> ScheduleCategory.recovery
            "日常事务", "常规事务" -> ScheduleCategory.routine
            "紧急任务" -> ScheduleCategory.urgent
            else -> null
        }
        val category = when (attribute) {
            AttributeTag.review, AttributeTag.collaboration, AttributeTag.meeting -> ScheduleCategory.meeting
            AttributeTag.coding, AttributeTag.research, AttributeTag.study, AttributeTag.homework,
            AttributeTag.exam, AttributeTag.project -> ScheduleCategory.deep_work
            AttributeTag.recovery -> ScheduleCategory.recovery
            AttributeTag.routine -> ScheduleCategory.routine
            null -> directCategory ?: ScheduleCategory.routine
        }
        val description = listOfNotNull(notes.takeIf { it.isNotBlank() }, tag.takeIf {
            it.isNotBlank() && attribute == null && directCategory == null
        }?.let { "原属性标签：$it" }).joinToString("\n")
        require(description.codePointCount(0, description.length) <= 4000) { "备注不能超过 4000 字" }
        return CreateScheduleItemRequest(
            category = category,
            cognitiveLoad = CognitiveLoad.medium,
            endAt = end,
            flexibility = Flexibility.hard_locked,
            startAt = start,
            title = title,
            notes = description.ifBlank { null },
            presentation = attribute?.let { SchedulePresentation(attributeTag = it) },
        )
    }

    private fun notes(note: String, location: String, teacher: String) = listOfNotNull(
        note.takeIf { it.isNotBlank() },
        location.takeIf { it.isNotBlank() }?.let { "地点：$it" },
        teacher.takeIf { it.isNotBlank() }?.let { "教师：$it" },
    ).joinToString("\n")

    private fun normalizeHeader(value: String) = value.lowercase(Locale.ROOT).replace(Regex("""[\s_\-（）()]"""), "")

    private fun readField(fields: Map<String, String>, keys: List<String>): String =
        keys.firstNotNullOfOrNull { fields[normalizeHeader(it)]?.trim()?.takeIf(String::isNotEmpty) }.orEmpty()
}
