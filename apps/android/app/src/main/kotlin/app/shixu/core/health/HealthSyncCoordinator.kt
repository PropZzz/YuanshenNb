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
import java.time.Instant
import java.time.temporal.ChronoUnit
import javax.inject.Inject
import javax.inject.Singleton

data class HealthSyncReport(
    val sdkStatus: HealthConnectSdkStatus,
    val grantedPermissions: Set<String>,
    val missingPermissionLabels: List<String>,
    val enqueuedCount: Int,
    val flushResult: BiometricFlushResult,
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
            gateway.getGrantedPermissions()
        } else {
            emptySet()
        }
        val missing = HealthConnectPermissions.missingPermissionLabels(granted)
        val pending = uploadQueue.pendingCount()
        val report = HealthSyncReport(
            sdkStatus = status,
            grantedPermissions = granted,
            missingPermissionLabels = missing,
            enqueuedCount = 0,
            flushResult = if (pending == 0) BiometricFlushResult.Empty else BiometricFlushResult.RetryableFailure("待同步 $pending 条", pending),
            usedFallback48h = false,
            syncedAtEpochMs = clock().toEpochMilli(),
            summary = buildStatusSummary(status, granted, missing, pending),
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
        var usedFallback48h = false
        var updatedToken = metadata.healthConnectChangesToken
        var initialSynced = metadata.initialHistorySynced

        if (status == HealthConnectSdkStatus.AVAILABLE && granted.isNotEmpty()) {
            if (!metadata.initialHistorySynced || metadata.healthConnectChangesToken.isNullOrBlank()) {
                val start14d = now.minus(INITIAL_BASELINE_DAYS, ChronoUnit.DAYS)
                val records = runCatching {
                    gateway.readRecordsInRange(start14d, now, granted)
                }.getOrDefault(emptyList())
                enqueuedCount += uploadQueue.enqueue(records)
                updatedToken = gateway.getChangesToken(granted)
                initialSynced = true
            } else {
                when (val changes = runCatching {
                    gateway.getChanges(metadata.healthConnectChangesToken!!, granted)
                }.getOrElse { HealthChangesResult.TokenExpired }) {
                    is HealthChangesResult.Success -> {
                        enqueuedCount += uploadQueue.enqueue(changes.samples)
                        updatedToken = changes.nextToken
                    }

                    HealthChangesResult.TokenExpired -> {
                        usedFallback48h = true
                        val start48h = now.minus(EXPIRED_FALLBACK_HOURS, ChronoUnit.HOURS)
                        val fallbackRecords = runCatching {
                            gateway.readRecordsInRange(start48h, now, granted)
                        }.getOrDefault(emptyList())
                        enqueuedCount += uploadQueue.enqueue(fallbackRecords)
                        updatedToken = gateway.getChangesToken(granted)
                    }
                }
            }
        }

        val hasCredentials = !tokenStore.accessToken().isNullOrBlank() || !tokenStore.refreshToken().isNullOrBlank()
        val flushResult = if (hasCredentials) {
            uploadQueue.flushPending()
        } else {
            BiometricFlushResult.Unauthenticated
        }

        if (flushResult is BiometricFlushResult.Success && flushResult.latestEnergy != null) {
            syncPreferencesStore.saveCachedEnergyJson(ShixuJson.json.encodeToString(flushResult.latestEnergy))
            _latestSyncedEnergy.tryEmit(flushResult.latestEnergy)
        }

        val summary = buildSyncSummary(
            status = status,
            granted = granted,
            missing = missing,
            enqueuedCount = enqueuedCount,
            flushResult = flushResult,
            usedFallback48h = usedFallback48h,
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
            enqueuedCount = enqueuedCount,
            flushResult = flushResult,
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
        pending > 0 -> "健康数据已连接，有 $pending 条记录待同步"
        else -> "健康数据已连接"
    }

    private fun buildSyncSummary(
        status: HealthConnectSdkStatus,
        granted: Set<String>,
        missing: List<String>,
        enqueuedCount: Int,
        flushResult: BiometricFlushResult,
        usedFallback48h: Boolean,
    ): String {
        if (status != HealthConnectSdkStatus.AVAILABLE) return "系统健康服务暂不可用"
        if (granted.isEmpty()) return "尚未开启健康数据权限"
        val syncPart = when (flushResult) {
            BiometricFlushResult.Empty -> if (enqueuedCount > 0) "已读取最新健康数据" else "已是最新状态"
            BiometricFlushResult.Unauthenticated -> "请先登录后再同步"
            is BiometricFlushResult.Success -> "已同步健康数据"
            is BiometricFlushResult.RetryableFailure -> "暂存本地，将在联网后自动同步"
        }
        val missingPart = if (missing.isNotEmpty()) "（未开启：${missing.joinToString("、")}）" else ""
        return "$syncPart$missingPart"
    }

    private companion object {
        const val INITIAL_BASELINE_DAYS = 14L
        const val EXPIRED_FALLBACK_HOURS = 48L
    }
}
