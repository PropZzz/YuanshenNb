package app.shixu.feature.schedule.importing

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.shixu.core.data.AppSessionState
import app.shixu.core.data.AuthRepository
import app.shixu.core.data.ScheduleRepository
import app.shixu.core.network.ApiResult
import app.shixu.core.network.ErrorMessageMapper
import app.shixu.core.network.generated.models.CreateScheduleItemRequest
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID
import javax.inject.Inject

internal enum class ImportStatus { READY, INVALID, DUPLICATE, SAVED, FAILED, UNCERTAIN }

internal data class ImportRow(
    val entry: ImportEntry,
    val status: ImportStatus = if (entry.request == null) ImportStatus.INVALID else ImportStatus.READY,
    val message: String? = entry.error,
) {
    val canSelect: Boolean
        get() = status == ImportStatus.READY || status == ImportStatus.FAILED
}

internal data class ScheduleImportState(
    val fileName: String? = null,
    val sheetNames: List<String> = emptyList(),
    val selectedSheet: Int? = null,
    val zone: ZoneId = ZoneId.systemDefault(),
    val rows: List<ImportRow> = emptyList(),
    val selection: Set<Int> = emptySet(),
    val reading: Boolean = false,
    val checking: Boolean = false,
    val submitting: Boolean = false,
    val error: String? = null,
)

internal data class ImportKey(val title: String, val start: Instant, val end: Instant)

internal fun CreateScheduleItemRequest.importKey() = ImportKey(title, startAt.toInstant(), endAt.toInstant())

internal fun markImportDuplicates(rows: List<ImportRow>, existing: Set<ImportKey> = emptySet()): List<ImportRow> {
    val seen = existing.toMutableSet()
    return rows.map { row ->
        val key = row.entry.request?.importKey()
        if (key != null && !seen.add(key)) row.copy(status = ImportStatus.DUPLICATE, message = "重复日程，已跳过") else row
    }
}

@HiltViewModel
internal class ScheduleImportViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val authRepository: AuthRepository,
    private val scheduleRepository: ScheduleRepository,
) : ViewModel() {
    private val mutableState = MutableStateFlow(ScheduleImportState())
    val state = mutableState.asStateFlow()
    private var operation: Job? = null
    private var workbook: ScheduleWorkbook? = null

    private data class SheetPreview(val index: Int, val entries: List<ImportEntry>, val error: String? = null)

    private data class OpenedFile(
        val name: String,
        val entries: List<ImportEntry>,
        val workbook: ScheduleWorkbook? = null,
        val selectedSheet: Int? = null,
        val error: String? = null,
    )

    init {
        viewModelScope.launch {
            authRepository.sessionState.map { (it as? AppSessionState.Authenticated)?.user?.id }
                .distinctUntilChanged().drop(1).collect {
                    operation?.cancel()
                    workbook = null
                    mutableState.value = ScheduleImportState()
                }
        }
    }

    fun readFile(uri: Uri) {
        if (state.value.submitting) return
        val account = account() ?: return
        val zone = runCatching { ZoneId.of(account.user.timezone) }.getOrDefault(ZoneId.systemDefault())
        operation?.cancel()
        workbook = null
        mutableState.value = ScheduleImportState(zone = zone, reading = true)
        operation = viewModelScope.launch {
            try {
                val opened = withContext(Dispatchers.IO) {
                    val label = fileName(uri)
                    val bytes = readLimited(uri)
                    if (label.endsWith(".xlsx", ignoreCase = true)) {
                        val book = ScheduleWorkbook.open(bytes)
                        val preview = initialWorksheet(book, zone)
                        OpenedFile(label, preview.entries, book, preview.index, preview.error)
                    } else {
                        OpenedFile(label, ScheduleImportParser.parse(label, bytes, zone))
                    }
                }
                if (account()?.user?.id != account.user.id) return@launch
                workbook = opened.workbook
                val base = ScheduleImportState(
                    fileName = opened.name,
                    sheetNames = opened.workbook?.sheetNames.orEmpty(),
                    selectedSheet = opened.selectedSheet,
                    zone = zone,
                )
                showPreview(base, opened.entries, opened.error, account.user.id)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                if (account()?.user?.id == account.user.id) {
                    mutableState.value = ScheduleImportState(zone = zone, error = error.message ?: "暂时无法读取该文件")
                }
            }
        }
    }

    fun selectSheet(index: Int) {
        val book = workbook ?: return
        val owner = account()?.user?.id ?: return
        val current = state.value
        if (current.submitting || current.reading || current.checking || current.selectedSheet == index || index !in book.sheetNames.indices) return
        val base = current.copy(selectedSheet = index, rows = emptyList(), selection = emptySet(), error = null)
        mutableState.value = base.copy(reading = true)
        operation = viewModelScope.launch {
            val preview = withContext(Dispatchers.IO) { parseWorksheet(book, index, base.zone) }
            showPreview(base, preview.entries, preview.error, owner)
        }
    }

    private fun initialWorksheet(book: ScheduleWorkbook, zone: ZoneId): SheetPreview {
        var fallback: SheetPreview? = null
        for (index in book.sheetNames.indices) {
            val preview = parseWorksheet(book, index, zone)
            if (preview.entries.any { it.request != null }) return preview
            if (fallback == null || fallback.entries.isEmpty() && preview.entries.isNotEmpty()) fallback = preview
        }
        return requireNotNull(fallback)
    }

    private fun parseWorksheet(book: ScheduleWorkbook, index: Int, zone: ZoneId): SheetPreview = try {
        SheetPreview(index, ScheduleImportParser.parseWorksheet(book.readSheet(index), zone))
    } catch (error: Exception) {
        SheetPreview(index, emptyList(), error.message ?: "暂时无法读取该工作表")
    }

    private suspend fun showPreview(base: ScheduleImportState, entries: List<ImportEntry>, error: String?, owner: UUID) {
        if (account()?.user?.id != owner) return
        val rows = markImportDuplicates(entries.map { ImportRow(it) })
        if (error != null || rows.none { it.canSelect }) {
            mutableState.value = base.copy(rows = rows, error = error)
            return
        }
        mutableState.value = base.copy(rows = rows, checking = true)
        val checked = existingKeys(rows.mapNotNull { it.entry.request }, owner)
        if (account()?.user?.id != owner) return
        val next = if (checked is ApiResult.Success) markImportDuplicates(rows, checked.data) else rows
        mutableState.value = base.copy(
            rows = next,
            selection = next.filter { it.canSelect }.mapTo(mutableSetOf()) { it.entry.id },
            error = if (checked is ApiResult.Success) null else "暂时无法核对服务端重复项，确认导入时会重新检查",
        )
    }

    fun select(id: Int, checked: Boolean) {
        mutableState.update { current ->
            if (current.submitting || current.checking || current.rows.none { it.entry.id == id && it.canSelect }) current
            else current.copy(selection = if (checked) current.selection + id else current.selection - id)
        }
    }

    fun selectAll(checked: Boolean) {
        mutableState.update { current ->
            if (current.submitting || current.checking) current
            else current.copy(selection = if (checked) current.rows.filter { it.canSelect }.mapTo(mutableSetOf()) { it.entry.id } else emptySet())
        }
    }

    fun confirm(onChanged: () -> Unit) {
        val account = account() ?: return
        val current = state.value
        if (current.submitting || current.reading || current.checking) return
        val selected = current.rows.filter { it.canSelect && it.entry.id in current.selection }
        if (selected.isEmpty()) return
        mutableState.update { it.copy(submitting = true, error = null) }
        operation = viewModelScope.launch {
            var shouldRefresh = false
            try {
                val checked = existingKeys(selected.mapNotNull { it.entry.request }, account.user.id)
                if (checked !is ApiResult.Success) {
                    mutableState.update { it.copy(error = "无法核对服务端日程，确认联网后重试") }
                    return@launch
                }
                val duplicates = checked.data.toMutableSet()
                for (row in selected) {
                    if (account()?.user?.id != account.user.id) break
                    val request = requireNotNull(row.entry.request)
                    val key = request.importKey()
                    var accessRejected = false
                    val result = if (key in duplicates) {
                        row.copy(status = ImportStatus.DUPLICATE, message = "服务端已有相同日程，已跳过")
                    } else {
                        when (val response = scheduleRepository.createItem(request, refreshAfterSave = false)) {
                            is ApiResult.Success -> {
                                shouldRefresh = true
                                duplicates += key
                                row.copy(status = ImportStatus.SAVED, message = "已导入")
                            }
                            is ApiResult.HttpError -> if (response.httpCode >= 500) {
                                shouldRefresh = true
                                row.copy(status = ImportStatus.UNCERTAIN, message = "服务端结果待核对")
                            } else {
                                accessRejected = response.httpCode == 401 || response.httpCode == 403
                                row.copy(status = ImportStatus.FAILED, message = ErrorMessageMapper.messageFor(response))
                            }
                            is ApiResult.NetworkError -> {
                                shouldRefresh = true
                                row.copy(status = ImportStatus.UNCERTAIN, message = "连接中断，结果待核对")
                            }
                        }
                    }
                    mark(result)
                    if (result.status == ImportStatus.UNCERTAIN) {
                        mutableState.update { it.copy(error = "导入已暂停。联网后重新选择文件，核对待确认的条目") }
                        break
                    }
                    if (accessRejected) {
                        mutableState.update { it.copy(error = "账户暂时无法保存日程，导入已暂停") }
                        break
                    }
                }
            } finally {
                if (account()?.user?.id == account.user.id) {
                    mutableState.update { it.copy(submitting = false) }
                    if (shouldRefresh) {
                        viewModelScope.launch { scheduleRepository.refreshRollingWindow() }
                        onChanged()
                    }
                }
            }
        }
    }

    fun dismiss() {
        if (state.value.submitting) return
        operation?.cancel()
        workbook = null
        mutableState.value = ScheduleImportState()
    }

    private fun mark(row: ImportRow) {
        mutableState.update { current ->
            current.copy(
                rows = current.rows.map { if (it.entry.id == row.entry.id) row else it },
                selection = current.selection - row.entry.id,
            )
        }
    }

    private suspend fun existingKeys(requests: List<CreateScheduleItemRequest>, owner: UUID): ApiResult<Set<ImportKey>> {
        val wanted = requests.mapTo(mutableSetOf()) { it.importKey() }
        if (wanted.isEmpty()) return ApiResult.Success(emptySet())
        val matches = mutableSetOf<ImportKey>()
        var checkedUntil = Instant.MIN
        for (start in wanted.map { it.start }.distinct().sorted()) {
            if (start < checkedUntil) continue
            if (account()?.user?.id != owner) throw CancellationException()
            val from = start.atOffset(ZoneOffset.UTC)
            val to = from.plusDays(31)
            checkedUntil = to.toInstant()
            when (val result = scheduleRepository.listCalendarItems(from, to)) {
                is ApiResult.Success -> result.data.items.forEach { item ->
                    val key = ImportKey(item.title, item.startAt.toInstant(), item.endAt.toInstant())
                    if (key in wanted) matches += key
                }
                is ApiResult.HttpError -> return result
                is ApiResult.NetworkError -> return result
            }
        }
        return ApiResult.Success(matches)
    }

    private fun account() = authRepository.sessionState.value as? AppSessionState.Authenticated

    private fun fileName(uri: Uri): String =
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        } ?: uri.lastPathSegment.orEmpty()

    private fun readLimited(uri: Uri): ByteArray {
        val input = requireNotNull(context.contentResolver.openInputStream(uri)) { "无法打开该文件" }
        return input.use {
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(16_384)
            while (true) {
                val count = it.read(buffer)
                if (count < 0) break
                require(out.size() + count <= IMPORT_FILE_LIMIT) { "文件超过 5 MB，请分批导入" }
                out.write(buffer, 0, count)
            }
            out.toByteArray()
        }
    }
}
