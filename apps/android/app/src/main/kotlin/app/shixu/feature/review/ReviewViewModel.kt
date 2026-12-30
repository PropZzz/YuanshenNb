package app.shixu.feature.review

import androidx.lifecycle.ViewModel
import app.shixu.core.data.AuthRepository
import app.shixu.core.network.ApiResult
import app.shixu.core.network.ShixuWebSocketManager
import app.shixu.core.network.WsEvent
import app.shixu.core.network.generated.apis.ReviewApi
import app.shixu.core.network.generated.models.ReviewSummaryResponse
import app.shixu.core.network.safeApiCall
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.transform
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import javax.inject.Inject

internal const val MAX_REVIEW_DAYS = 62L

internal enum class ReviewPeriod { WEEK, MONTH, CUSTOM }

internal data class ReviewWindow(val from: LocalDate, val to: LocalDate) {
    fun matches(summary: ReviewSummaryResponse, timezone: String) =
        summary.from == from && summary.to == to && summary.timezone == timezone
    val dayCount: Long get() = ChronoUnit.DAYS.between(from, to) + 1
    val isValid: Boolean get() = dayCount in 1..MAX_REVIEW_DAYS && from.year >= 1 && to.year <= 9999

    companion object {
        fun week(anchor: LocalDate): ReviewWindow {
            val monday = anchor.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            return ReviewWindow(monday, monday.plusDays(6))
        }

        fun month(anchor: LocalDate): ReviewWindow {
            val month = YearMonth.from(anchor)
            return ReviewWindow(month.atDay(1), month.atEndOfMonth())
        }
    }
}

internal sealed interface ReviewLoad {
    data object Loading : ReviewLoad
    data class Finished(val result: ApiResult<ReviewSummaryResponse>) : ReviewLoad
}

@HiltViewModel
internal class ReviewViewModel @Inject constructor(
    authRepository: AuthRepository,
    private val api: ReviewApi,
    private val socket: ShixuWebSocketManager,
) : ViewModel() {
    val session = authRepository.sessionState
    private val refreshes = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    fun refresh() {
        refreshes.tryEmit(Unit)
    }

    fun observe(window: ReviewWindow): Flow<ReviewLoad> {
        val changes = socket.events.filter { event ->
            event is WsEvent.ScheduleUpdated || event is WsEvent.EnergyUpdated ||
                event is WsEvent.WorkspaceMeetingConfirmed || event is WsEvent.WorkspaceMeetingCancelled ||
                event is WsEvent.WorkspaceMeetingResponded
        }.map { Unit }
        return merge(refreshes, socket.connectedSignal, changes)
            .onStart { emit(Unit) }
            .conflate()
            .transform {
                emit(ReviewLoad.Loading)
                emit(ReviewLoad.Finished(safeApiCall { api.getReviewSummary(window.from, window.to) }))
            }
    }
}
