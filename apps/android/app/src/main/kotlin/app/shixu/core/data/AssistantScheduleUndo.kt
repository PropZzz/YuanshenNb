package app.shixu.core.data

import app.shixu.core.network.ApiResult
import app.shixu.core.network.generated.models.ScheduleItemListResponse
import app.shixu.core.network.generated.models.ScheduleStatus
import java.time.OffsetDateTime
import java.util.UUID

/** Never infer deletion from a range miss: the schedule may have moved. */
internal suspend fun undoCreatedAssistantSchedule(
    id: UUID, owner: UUID, start: OffsetDateTime?, end: OffsetDateTime?, exactVersion: String?,
    isCurrent: () -> Boolean,
    list: suspend (OffsetDateTime, OffsetDateTime) -> ApiResult<ScheduleItemListResponse>,
    delete: suspend (UUID, OffsetDateTime) -> ApiResult<Unit>,
    refresh: suspend () -> ApiResult<*>,
): ApiResult<Unit> {
    fun changed() = ApiResult.HttpError(401, null, "账户会话已切换，请重新打开助手")
    if (!isCurrent()) return changed()
    val version = exactVersion?.let { runCatching { OffsetDateTime.parse(it) }.getOrNull() }
    if (start != null && end != null) {
        val result = list(start.minusDays(1), end.plusDays(1))
        if (!isCurrent()) return changed()
        when (result) {
            is ApiResult.Success -> {
                val owned = result.data.items.firstOrNull { it.id == id && it.userId == owner }
                if (owned?.status == ScheduleStatus.cancelled) {
                    refresh()
                    return if (isCurrent()) ApiResult.Success(Unit) else changed()
                }
                // A current version cannot prove the item was unchanged since creation.
                if (version == null) return ApiResult.HttpError(409, null, "缺少本次执行的原始日程版本，请到日历核对后处理")
            }
            is ApiResult.HttpError -> return result
            is ApiResult.NetworkError -> return result
        }
    }
    val expected = version ?: return ApiResult.HttpError(409, null, "缺少日程版本，请在日历核对后删除")
    if (!isCurrent()) return changed()
    val result = delete(id, expected)
    if (!isCurrent()) return changed()
    if (result is ApiResult.HttpError && result.httpCode == 404) {
        refresh()
        return if (isCurrent()) ApiResult.Success(Unit) else changed()
    }
    return result
}
