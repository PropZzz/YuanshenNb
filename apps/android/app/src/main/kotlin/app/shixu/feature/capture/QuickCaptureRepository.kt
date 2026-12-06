package app.shixu.feature.capture

import app.shixu.core.data.AppSessionState
import app.shixu.core.data.AuthRepository
import app.shixu.core.data.ScheduleRepository
import app.shixu.core.network.ApiResult
import app.shixu.core.network.generated.apis.ScheduleApi
import app.shixu.core.network.generated.models.*
import app.shixu.core.network.safeApiCall
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

data class CaptureSession(val key: String, val zone: ZoneId)

interface CaptureDataSource {
    val sessions: Flow<CaptureSession?>
    suspend fun capabilities(): ApiResult<AICaptureCapabilitiesResponse>
    suspend fun parse(request: AICaptureParseRequest): ApiResult<AICaptureParseResponse>
    suspend fun create(request: CreateScheduleItemRequest): ApiResult<Unit>
}

@Singleton
class QuickCaptureRepository internal constructor(
    private val api: ScheduleApi,
    override val sessions: Flow<CaptureSession?>,
    private val createSchedule: suspend (CreateScheduleItemRequest) -> ApiResult<Unit>,
) : CaptureDataSource {
    @Inject constructor(api: ScheduleApi, schedules: ScheduleRepository, auth: AuthRepository) : this(
        api,
        combine(auth.sessionState, auth.sessionEpoch) { session, epoch ->
            (session as? AppSessionState.Authenticated)?.let {
                CaptureSession("${it.user.id}:$epoch", kotlin.runCatching { ZoneId.of(it.user.timezone) }.getOrDefault(ZoneId.systemDefault()))
            }
        },
        { request -> when (val result = schedules.createItem(request)) {
            is ApiResult.Success -> ApiResult.Success(Unit) // Reconciles Room and alarms.
            is ApiResult.HttpError -> result
            is ApiResult.NetworkError -> result
        } },
    )
    override suspend fun capabilities() = safeApiCall { api.getCaptureCapabilities() }
    override suspend fun parse(request: AICaptureParseRequest) = safeApiCall { api.parseCapture(request) }
    override suspend fun create(request: CreateScheduleItemRequest) = createSchedule(request)
}

@Module
@InstallIn(SingletonComponent::class)
object CaptureModule {
    @Provides fun dataSource(repository: QuickCaptureRepository): CaptureDataSource = repository
}
