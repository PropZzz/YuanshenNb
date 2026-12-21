package app.shixu.core.health

import app.shixu.core.datastore.SyncPreferencesStore
import app.shixu.core.network.ShixuJson
import app.shixu.core.network.TokenStore
import app.shixu.core.network.generated.models.EnergyTodayResponse
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.Instant
import java.time.temporal.ChronoUnit
import javax.inject.Inject
import javax.inject.Singleton

data class HealthSyncReport(
    val sdkStatus: HealthConnectSdkStatus,
    val grantedPermissions: Set<String>,
    val missingPermissionLabels: List<String>,
    /** Number of mapped samples returned by Health Connect during this sync. */
    val recordsReadCount: Int,
    val readAttempted: Boolean,
    val pendingQueueCount: Int,
    val uploadAttempted: Boolean,
    val enqueuedCount: Int,
    val flushResult: BiometricFlushResult,
    val uploadedCount: Int,
    val sourceAppNames: List<String>,
    val readError: String?,
    val usedFallback48h: Boolean,
    val syncedAtEpochMs: Long,
    val summary: String,
)

/**
 * 统一编排 Health Connect 首次 14 天基线回拉、ChangesToken 增量拉取、Token 过期 48h 兜底重拉及 Room 离线队列批量上报。
 */
@Singleton
class HealthSyncCoordinator @Inject constructor(
    private val gateway: HealthConnectGateway,
    private val sourceNameResolver: HealthConnectSourceNameResolver,
    private val uploadQueue: BiometricUploadQueue,
    private val syncPreferencesStore: SyncPreferencesStore,
    private val tokenStore: TokenStore,
    private val clock: () -> Instant,
) {
    private val syncMutex = Mutex()

    private val _lastSyncReport = MutableStateFlow<HealthSyncReport?>(null)
    val lastSyncReport: StateFlow<HealthSyncReport?> = _lastSyncReport.asStateFlow()

    private val _latestSyncedEnergy = MutableSharedFlow<EnergyTodayResponse>(extraBufferCapacity = 4)
    val latestSyncedEnergy: SharedFlow<EnergyTodayResponse> = _latestSyncedEnergy.asSharedFlow()

    suspend fun onPermissionsUpdated() {
        // 当用户新授予缺失的 Health Connect 权限后，清除旧 token 以便下次同步自动补拉对应类型 14 天基线
        syncPreferencesStore.clearHealthChangesToken()
    }

    suspend fun refreshStatusOnly(): HealthSyncReport {
        val status = gateway.sdkStatus()
        val granted = if (status == HealthConnectSdkStatus.AVAILABLE) {
            gateway.getGrantedPermissions().intersect(HealthConnectPermissions.REQUIRED_PERMISSIONS)
        } else {
            emptySet()
        }
        val missing = HealthConnectPermissions.missingPermissionLabels(granted)
        val pending = uploadQueue.pendingCount()
        val previous = _lastSyncReport.value
        val report = HealthSyncReport(
            sdkStatus = status,
            grantedPermissions = granted,
            missingPermissionLabels = missing,
            recordsReadCount = previous?.recordsReadCount ?: 0,
            readAttempted = previous?.readAttempted ?: false,
            pendingQueueCount = pending,
            enqueuedCount = previous?.enqueuedCount ?: 0,
            uploadAttempted = previous?.uploadAttempted ?: false,
            flushResult = previous?.flushResult ?: BiometricFlushResult.Empty,
            uploadedCount = previous?.uploadedCount ?: 0,
            sourceAppNames = previous?.sourceAppNames.orEmpty(),
            readError = previous?.readError,
            usedFallback48h = previous?.usedFallback48h ?: false,
            syncedAtEpochMs = previous?.syncedAtEpochMs ?: clock().toEpochMilli(),
            summary = previous?.summary ?: buildStatusSummary(status, granted, missing, pending),
        )
        _lastSyncReport.value = report
        return report
    }

    suspend fun syncNow(): HealthSyncReport = syncMutex.withLock {
        val now = clock()
        val status = gateway.sdkStatus()
        val granted = if (status == HealthConnectSdkStatus.AVAILABLE) {
            gateway.getGrantedPermissions().intersect(HealthConnectPermissions.REQUIRED_PERMISSIONS)
        } else {
            emptySet()
        }
        val missing = HealthConnectPermissions.missingPermissionLabels(granted)

        var metadata = syncPreferencesStore.readMetadata()
        var enqueuedCount = 0
        var recordsReadCount = 0
        var readAttempted = false
        val sourcePackages = mutableSetOf<String>()
        var readError: String? = null
        var usedFallback48h = false
        var updatedToken = metadata.healthConnectChangesToken
        var initialSynced = metadata.initialHistorySynced

        if (status == HealthConnectSdkStatus.AVAILABLE && granted.isNotEmpty()) {
            if (!metadata.initialHistorySynced || metadata.healthConnectChangesToken.isNullOrBlank()) {
                readAttempted = true
                val start14d = now.minus(INITIAL_BASELINE_DAYS, ChronoUnit.DAYS)
                val records = runCatching {
                    gateway.readRecordsInRange(start14d, now, granted)
                }
                if (records.isFailure) {
                    readError = records.exceptionOrNull()?.message ?: "读取健康记录失败"
                } else {
                    val samples = records.getOrThrow()
                    recordsReadCount = samples.size
                    sourcePackages += samples.mapNotNull(::originPackage)
                    val enqueueResult = runCatching { uploadQueue.enqueue(samples) }
                    if (enqueueResult.isFailure) {
                        readError = "加入本地上传队列失败：${enqueueResult.exceptionOrNull()?.message ?: "未知错误"}"
                    } else {
                        enqueuedCount += enqueueResult.getOrThrow()
                        val tokenResult = runCatching { gateway.getChangesToken(granted) }
                        when {
                            tokenResult.isFailure -> readError = "获取变更令牌失败：${tokenResult.exceptionOrNull()?.message ?: "未知错误"}"
                            tokenResult.getOrNull().isNullOrBlank() -> readError = "获取变更令牌失败：系统未返回令牌"
                            else -> {
                                updatedToken = tokenResult.getOrThrow()
                                initialSynced = true
                            }
                        }
                    }
                }
            } else {
                readAttempted = true
                when (val changes = runCatching {
                    gateway.getChanges(metadata.healthConnectChangesToken!!, granted)
                }.getOrElse { HealthChangesResult.Failure(it.message ?: "读取健康变更失败") }) {
                    is HealthChangesResult.Success -> {
                        recordsReadCount += changes.samples.size
                        sourcePackages += changes.samples.mapNotNull(::originPackage)
                        val enqueueResult = runCatching { uploadQueue.enqueue(changes.samples) }
                        if (enqueueResult.isFailure) {
                            readError = "加入本地上传队列失败：${enqueueResult.exceptionOrNull()?.message ?: "未知错误"}"
                        } else {
                            enqueuedCount += enqueueResult.getOrThrow()
                            updatedToken = changes.nextToken
                        }
                    }

                    HealthChangesResult.TokenExpired -> {
                        usedFallback48h = true
                        val start48h = now.minus(EXPIRED_FALLBACK_HOURS, ChronoUnit.HOURS)
                        val fallbackRecords = runCatching {
                            gateway.readRecordsInRange(start48h, now, granted)
                        }
                        if (fallbackRecords.isFailure) {
                            readError = fallbackRecords.exceptionOrNull()?.message ?: "回补健康记录失败"
                        } else {
                            val samples = fallbackRecords.getOrThrow()
                            recordsReadCount = samples.size
                            sourcePackages += samples.mapNotNull(::originPackage)
                            val enqueueResult = runCatching { uploadQueue.enqueue(samples) }
                            if (enqueueResult.isFailure) {
                                readError = "加入本地上传队列失败：${enqueueResult.exceptionOrNull()?.message ?: "未知错误"}"
                            } else {
                                enqueuedCount += enqueueResult.getOrThrow()
                                val tokenResult = runCatching { gateway.getChangesToken(granted) }
                                when {
                                    tokenResult.isFailure -> readError = "获取变更令牌失败：${tokenResult.exceptionOrNull()?.message ?: "未知错误"}"
                                    tokenResult.getOrNull().isNullOrBlank() -> readError = "获取变更令牌失败：系统未返回令牌"
                                    else -> updatedToken = tokenResult.getOrThrow()
                                }
                            }
                        }
                    }

                    is HealthChangesResult.Failure -> readError = changes.message
                }
            }
        }

        val hasCredentials = !tokenStore.accessToken().isNullOrBlank() || !tokenStore.refreshToken().isNullOrBlank()
        val uploadAttempted = hasCredentials && uploadQueue.pendingCount() > 0
        val flushResult = if (hasCredentials) {
            uploadQueue.flushPending()
        } else {
            BiometricFlushResult.Unauthenticated
        }

        if (flushResult is BiometricFlushResult.Success && flushResult.latestEnergy != null) {
            syncPreferencesStore.saveCachedEnergyJson(ShixuJson.json.encodeToString(flushResult.latestEnergy))
            _latestSyncedEnergy.tryEmit(flushResult.latestEnergy)
        }

        val pendingQueueCount = uploadQueue.pendingCount()
        val summary = buildSyncSummary(
            status = status,
            granted = granted,
            missing = missing,
            enqueuedCount = enqueuedCount,
            flushResult = flushResult,
            usedFallback48h = usedFallback48h,
            recordsReadCount = recordsReadCount,
            readError = readError,
        )

        syncPreferencesStore.updateHealthConnectSync(
            changesToken = updatedToken,
            initialHistorySynced = initialSynced,
            syncedAtEpochMs = now.toEpochMilli(),
            summary = summary,
        )

        val report = HealthSyncReport(
            sdkStatus = status,
            grantedPermissions = granted,
            missingPermissionLabels = missing,
            recordsReadCount = recordsReadCount,
            readAttempted = readAttempted,
            pendingQueueCount = pendingQueueCount,
            uploadAttempted = uploadAttempted,
            enqueuedCount = enqueuedCount,
            flushResult = flushResult,
            uploadedCount = (flushResult as? BiometricFlushResult.Success)?.let { it.acceptedCount + it.deduplicatedCount } ?: 0,
            sourceAppNames = sourceNameResolver.resolve(sourcePackages),
            readError = readError,
            usedFallback48h = usedFallback48h,
            syncedAtEpochMs = now.toEpochMilli(),
            summary = summary,
        )
        _lastSyncReport.value = report
        return@withLock report
    }

    private fun buildStatusSummary(
        status: HealthConnectSdkStatus,
        granted: Set<String>,
        missing: List<String>,
        pending: Int,
    ): String = when {
        status == HealthConnectSdkStatus.UNAVAILABLE -> "系统健康服务暂不可用，可连接蓝牙心率设备"
        status == HealthConnectSdkStatus.UPDATE_REQUIRED -> "系统健康服务需要更新后使用"
        granted.isEmpty() -> "尚未开启健康数据读取权限"
        missing.isNotEmpty() -> "已开启 ${granted.size}/5 项权限（未开启：${missing.joinToString("、")}）"
        pending > 0 -> "健康服务可用，已授权 ${granted.size}/5 项；$pending 条待上传"
        else -> "健康服务可用，已授权 ${granted.size}/5 项；尚未执行读取"
    }

    private fun buildSyncSummary(
        status: HealthConnectSdkStatus,
        granted: Set<String>,
        missing: List<String>,
        enqueuedCount: Int,
        flushResult: BiometricFlushResult,
        usedFallback48h: Boolean,
        recordsReadCount: Int,
        readError: String?,
    ): String {
        if (status != HealthConnectSdkStatus.AVAILABLE) return "系统健康服务暂不可用"
        if (granted.isEmpty()) return "尚未开启健康数据权限"
        if (readError != null) {
            val uploadSummary = when (flushResult) {
                BiometricFlushResult.Empty -> "队列没有可上传样本"
                BiometricFlushResult.Unauthenticated -> "未登录，队列未上传"
                is BiometricFlushResult.Success -> "队列上传确认 ${flushResult.acceptedCount + flushResult.deduplicatedCount} 条"
                is BiometricFlushResult.RetryableFailure -> "队列仍有 ${flushResult.remainingPendingCount} 条待上传"
            }
            return "健康数据读取流程失败：$readError；$uploadSummary"
        }
        val syncPart = when (flushResult) {
            BiometricFlushResult.Empty -> if (recordsReadCount > 0) "读取成功，读到 $recordsReadCount 条样本，队列已清空" else "读取成功，当前时间范围内没有新记录"
            BiometricFlushResult.Unauthenticated -> "请先登录后再同步"
            is BiometricFlushResult.Success -> "已读到 $recordsReadCount 条样本，本次新增入队 $enqueuedCount 条，队列上传确认 ${flushResult.acceptedCount + flushResult.deduplicatedCount} 条"
            is BiometricFlushResult.RetryableFailure -> "已读到 $recordsReadCount 条样本，本次新增入队 $enqueuedCount 条；${flushResult.remainingPendingCount} 条待上传"
        }
        val missingPart = if (missing.isNotEmpty()) "（未开启：${missing.joinToString("、")}）" else ""
        return "$syncPart$missingPart"
    }

    private fun originPackage(entity: app.shixu.core.database.PendingBiometricEntity): String? =
        runCatching {
            ShixuJson.json.parseToJsonElement(entity.metadataJson ?: "")
                .jsonObject["origin"]?.jsonPrimitive?.content
        }.getOrNull()?.takeIf(String::isNotBlank)

    private companion object {
        const val INITIAL_BASELINE_DAYS = 14L
        const val EXPIRED_FALLBACK_HOURS = 48L
    }
}
