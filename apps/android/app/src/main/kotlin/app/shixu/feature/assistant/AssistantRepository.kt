package app.shixu.feature.assistant

import app.shixu.core.data.ScheduleRepository
import app.shixu.core.data.AssistantInvalidation
import app.shixu.core.data.RealtimeSyncCoordinator
import app.shixu.core.data.WorkspaceRepository
import app.shixu.core.network.*
import app.shixu.core.network.generated.apis.AssistantApi
import app.shixu.core.network.generated.models.*
import app.shixu.feature.capture.CaptureSession
import app.shixu.feature.capture.QuickCaptureRepository
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

interface AssistantDataSource {
    fun streamDevice(id: UUID, request: AssistantSendMessageRequest, model: DeviceModel): Flow<AssistantStreamEvent> =
        error("当前版本不支持本机调度")
    val accounts: Flow<CaptureSession?>
    val assistantInvalidations: Flow<AssistantInvalidation> get() = kotlinx.coroutines.flow.emptyFlow()
    val workspaceNames: Flow<Map<UUID, String>> get() = kotlinx.coroutines.flow.flowOf(emptyMap())
    suspend fun capabilities(): ApiResult<AICaptureCapabilitiesResponse>
    suspend fun sessions(): ApiResult<AssistantSessionListResponse>
    suspend fun createSession(): ApiResult<AssistantSessionDTO>
    suspend fun deleteSession(id: UUID): ApiResult<Unit>
    suspend fun renameSession(id: UUID, request: AssistantRenameSessionRequest): ApiResult<AssistantSessionDTO> = ApiResult.HttpError(503, null, "重命名暂不可用")
    suspend fun preferences(): ApiResult<AssistantPreferencesDTO> = ApiResult.Success(AssistantPreferencesDTO(emptyList(), java.time.OffsetDateTime.ofInstant(java.time.Instant.EPOCH, java.time.ZoneOffset.UTC), false))
    suspend fun savePreferences(request: AssistantPreferencesRequest): ApiResult<AssistantPreferencesDTO> = ApiResult.HttpError(503, null, "偏好保存暂不可用")
    suspend fun reviewDraft(request: AICaptureParseRequest): ApiResult<AICaptureParseResponse> = ApiResult.HttpError(503, null, "日程复核暂不可用")
    suspend fun messages(id: UUID): ApiResult<AssistantMessageListResponse>
    suspend fun send(id: UUID, request: AssistantSendMessageRequest): ApiResult<AssistantSendMessageResponse>
    fun streamMessage(id: UUID, request: AssistantSendMessageRequest): Flow<AssistantStreamEvent> = flow {
        when (val result = send(id, request)) {
            is ApiResult.Success -> emit(AssistantStreamEvent(AssistantStreamPayload(response = result.data), AssistantStreamEvent.Type.done))
            else -> throw AssistantStreamException(result)
        }
    }
    suspend fun mark(session: UUID, message: UUID, proposal: UUID, request: AssistantUpdateProposalRequest): ApiResult<AssistantActionProposal>
    suspend fun execute(command: AssistantCommand, key: String): ApiResult<UUID>
    suspend fun executeBatch(command: AssistantCommand, key: String): ApiResult<UUID> = execute(command, key)
    fun appliedVersion(resourceId: UUID): String? = null
    suspend fun refreshSchedules(): ApiResult<Unit> = ApiResult.Success(Unit)
    suspend fun revert(proposal: AssistantActionProposal, resourceId: UUID, expectedUpdatedAt: String? = null): ApiResult<Unit> = ApiResult.HttpError(409, null, "此操作无法撤销")
    suspend fun providers(): ApiResult<AIProviderListResponse>
    suspend fun saveProvider(id: UUID?, request: AIProviderConfigRequest): ApiResult<AIProviderConfigDTO>
    suspend fun deleteProvider(id: UUID): ApiResult<Unit>
    suspend fun activateProvider(id: UUID?): ApiResult<Unit>
    suspend fun testProvider(request: AIProviderTestRequest): ApiResult<AIProviderTestResponse>
}

@Singleton
class AssistantRepository internal constructor(
    private val api: AssistantApi,
    override val accounts: Flow<CaptureSession?>,
    private val loadCapabilities: suspend () -> ApiResult<AICaptureCapabilitiesResponse>,
    override val workspaceNames: Flow<Map<UUID, String>> = kotlinx.coroutines.flow.flowOf(emptyMap()),
    private val messageStream: ((UUID, AssistantSendMessageRequest) -> Flow<AssistantStreamEvent>)? = null,
    private val refreshScheduleCache: suspend () -> ApiResult<Unit> = { ApiResult.Success(Unit) },
    private val undoCommand: suspend (AssistantActionProposal, UUID, String?) -> ApiResult<Unit> = { _, _, _ -> ApiResult.HttpError(409, null, "此操作无法撤销") },
    private val executeBatchCommand: (suspend (AssistantCommand, String, Boolean) -> ApiResult<UUID>)? = null,
    private val versionForResource: (UUID) -> String? = { null },
    override val assistantInvalidations: Flow<AssistantInvalidation> = kotlinx.coroutines.flow.emptyFlow(),
    private val reviewCapture: suspend (AICaptureParseRequest) -> ApiResult<AICaptureParseResponse> = { ApiResult.HttpError(503, null, "日程复核暂不可用") },
    private val deviceStream: AssistantStreamClient? = null,
    private val executeCommand: suspend (AssistantCommand, String) -> ApiResult<UUID>,
) : AssistantDataSource {
    @Inject constructor(api: AssistantApi, capture: QuickCaptureRepository, schedules: ScheduleRepository, workspaces: WorkspaceRepository, stream: AssistantStreamClient, realtime: RealtimeSyncCoordinator) : this(
        api, capture.sessions, { capture.capabilities() }, workspaces.cachedWorkspaceNames, stream::streamMessage,
        { schedules.refreshRollingWindow().mapSuccess { Unit } },
        { proposal, resource, version -> when (proposal.kind) {
            AssistantActionProposal.Kind.create_schedule -> schedules.undoAssistantCreate(resource, proposal.createDraft?.startAt, proposal.createDraft?.endAt, version)
            AssistantActionProposal.Kind.apply_rescue -> schedules.undoRescueSnapshot(resource).mapSuccess { Unit }
            else -> ApiResult.HttpError(409, null, "此提案不支持撤销")
        } }, { command, key, strict -> executeBusinessCommand(schedules, workspaces, command, key, refreshAfterSave = false, requireConflictFree = strict) }, schedules::createdItemVersion, realtime.assistantInvalidations, capture::parse, stream,
        { command, key -> executeBusinessCommand(schedules, workspaces, command, key) },
    )
    override suspend fun capabilities() = loadCapabilities()
    override suspend fun sessions() = safeApiCall { api.listAssistantSessions() }
    override suspend fun createSession() = safeApiCall { api.createAssistantSession(AssistantCreateSessionRequest()) }
    override suspend fun deleteSession(id: UUID) = safeUnitApiCall { api.deleteAssistantSession(id.toString()) }
    override suspend fun renameSession(id: UUID, request: AssistantRenameSessionRequest) = safeApiCall { api.renameAssistantSession(id.toString(), request) }
    override suspend fun preferences() = safeApiCall { api.getAssistantPreferences() }
    override suspend fun savePreferences(request: AssistantPreferencesRequest) = safeApiCall { api.updateAssistantPreferences(request) }
    override suspend fun reviewDraft(request: AICaptureParseRequest) = reviewCapture(request)
    override suspend fun messages(id: UUID) = safeApiCall { api.listAssistantMessages(id.toString()) }
    override suspend fun send(id: UUID, request: AssistantSendMessageRequest) = safeApiCall { api.sendAssistantMessage(id.toString(), request) }
    override fun streamDevice(id: UUID, request: AssistantSendMessageRequest, model: DeviceModel) =
        requireNotNull(deviceStream).streamDevice(id, request, model)
    override fun streamMessage(id: UUID, request: AssistantSendMessageRequest) = messageStream?.invoke(id, request) ?: super.streamMessage(id, request)
    override suspend fun mark(session: UUID, message: UUID, proposal: UUID, request: AssistantUpdateProposalRequest) =
        safeApiCall { api.updateAssistantProposal(session.toString(), message.toString(), proposal.toString(), request) }
    override suspend fun providers() = safeApiCall { api.listAIProviders() }
    override suspend fun saveProvider(id: UUID?, request: AIProviderConfigRequest) = safeApiCall {
        if (id == null) api.createAIProvider(request) else api.updateAIProvider(id.toString(), request)
    }
    override suspend fun deleteProvider(id: UUID) = safeUnitApiCall { api.deleteAIProvider(id.toString()) }
    override suspend fun activateProvider(id: UUID?) = safeUnitApiCall { if (id == null) api.useSystemAIProvider() else api.activateAIProvider(id.toString()) }
    override suspend fun testProvider(request: AIProviderTestRequest) = safeApiCall { api.testAIProvider(request) }
    override suspend fun executeBatch(command: AssistantCommand, key: String) = executeBatchCommand?.invoke(command, key, true) ?: execute(command, key)
    override fun appliedVersion(resourceId: UUID) = versionForResource(resourceId)
    override suspend fun refreshSchedules() = refreshScheduleCache()
    override suspend fun revert(proposal: AssistantActionProposal, resourceId: UUID, expectedUpdatedAt: String?) = undoCommand(proposal, resourceId, expectedUpdatedAt)
    override suspend fun execute(command: AssistantCommand, key: String): ApiResult<UUID> = executeCommand(command, key)
}

private suspend fun executeBusinessCommand(schedules: ScheduleRepository, workspaces: WorkspaceRepository, command: AssistantCommand, key: String, refreshAfterSave: Boolean = true, requireConflictFree: Boolean = false): ApiResult<UUID> = when (command) {
        is AssistantCommand.Create -> schedules.createItem(command.request, refreshAfterSave = refreshAfterSave, idempotencyKey = key, requireConflictFree = requireConflictFree || command.request.allowOverlap != true).mapSuccess { it.item.id }
        is AssistantCommand.Update -> schedules.updateItem(command.id, command.request, command.expectedUpdatedAt, refreshAfterSave, requireConflictFree || command.request.allowOverlap != true).mapSuccess { it.item.id }
        is AssistantCommand.Rescue -> schedules.applyRescueOption(
            day = command.options.day, baselineVersion = command.options.baselineVersion, strategy = command.plan.strategy,
            triggerReason = command.request.triggerReason, urgentTask = command.request.urgentTask,
            expectedOptionHash = command.plan.optionHash, idempotencyKey = key,
        ).mapSuccess { it.snapshotId }
        is AssistantCommand.Meeting -> workspaces.confirmMeeting(command.workspaceId, command.request, key).mapSuccess { it.proposal.id }
}

internal inline fun <A, B> ApiResult<A>.mapSuccess(block: (A) -> B): ApiResult<B> = when (this) {
    is ApiResult.Success -> ApiResult.Success(block(data))
    is ApiResult.HttpError -> this
    is ApiResult.NetworkError -> this
}
internal fun ApiResult<*>.failureMessage(): String? = when (this) {
    is ApiResult.HttpError -> ErrorMessageMapper.messageFor(this)
    is ApiResult.NetworkError -> ErrorMessageMapper.messageFor(this)
    is ApiResult.Success -> null
}

@Module @InstallIn(SingletonComponent::class)
object AssistantModule {
    @Provides fun assistantDataSource(repository: AssistantRepository): AssistantDataSource = repository
    @Provides fun receipts(store: PersistentActionReceiptStore): ActionReceiptStore = store
}
