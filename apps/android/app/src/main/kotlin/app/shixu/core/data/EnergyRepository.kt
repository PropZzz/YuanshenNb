package app.shixu.core.data

import app.shixu.core.datastore.SyncPreferencesStore
import app.shixu.core.network.ApiResult
import app.shixu.core.network.ErrorMessageMapper
import app.shixu.core.network.ShixuJson
import app.shixu.core.network.generated.apis.BiometricsApi
import app.shixu.core.network.generated.apis.EnergyApi
import app.shixu.core.network.generated.models.EnergyProfileDTO
import app.shixu.core.network.generated.models.EnergyTodayResponse
import app.shixu.core.network.generated.models.ReplayScenario
import app.shixu.core.network.generated.models.ReplaySeedRequest
import app.shixu.core.network.generated.models.ReplaySeedResponse
import app.shixu.core.network.generated.models.UpdateEnergyProfileRequest
import app.shixu.core.network.safeApiCall
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

internal data class EnergyScope(val owner: String, val epoch: Long, val day: LocalDate, val timezone: String) {
    fun accepts(value: EnergyTodayResponse) =
        value.localDay == day && value.timezone == timezone
}

@Singleton
class EnergyRepository internal constructor(
    private val energyApi: EnergyApi,
    private val biometricsApi: BiometricsApi,
    private val syncPreferencesStore: SyncPreferencesStore,
    private val scope: () -> EnergyScope?,
) {
    @Inject
    constructor(api: EnergyApi, biometrics: BiometricsApi, store: SyncPreferencesStore, auth: AuthRepository) :
        this(api, biometrics, store, {
            (auth.sessionState.value as? AppSessionState.Authenticated)?.user?.let { user ->
                val zone = kotlin.runCatching { ZoneId.of(user.timezone) }.getOrNull() ?: return@let null
                EnergyScope(user.id.toString(), auth.sessionEpoch.value, LocalDate.now(zone), zone.id)
            }
        }) {
        auth.onSessionInvalidated(::clear)
    }

    private var generation = 0L
    private var loadedScope: EnergyScope? = null
    private val _refreshing = MutableStateFlow(false)
    val refreshing = _refreshing.asStateFlow()
    internal fun currentScope() = scope()

    private val _todayEnergy = MutableStateFlow<EnergyTodayResponse?>(null)
    val todayEnergy: StateFlow<EnergyTodayResponse?> = _todayEnergy.asStateFlow()

    private val _energyProfile = MutableStateFlow<EnergyProfileDTO?>(null)
    val energyProfile: StateFlow<EnergyProfileDTO?> = _energyProfile.asStateFlow()

    private val _isOfflineSnapshot = MutableStateFlow(false)
    val isOfflineSnapshot: StateFlow<Boolean> = _isOfflineSnapshot.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    suspend fun hydrateFromCache() {
        val owner = scope() ?: return
        val token = synchronized(this) {
            if (loadedScope == owner && _todayEnergy.value != null) return
            generation
        }
        val cached = syncPreferencesStore.readMetadata()
        if (cached.cachedEnergyOwner != owner.owner) return
        val raw = cached.cachedEnergyJson ?: return
        val decoded = runCatching { ShixuJson.json.decodeFromString<EnergyTodayResponse>(raw) }.getOrNull() ?: return
        synchronized(this) {
            if (token != generation || owner != scope() || !owner.accepts(decoded)) return
            loadedScope = owner
            _todayEnergy.value = decoded
            _isOfflineSnapshot.value = true
        }
    }

    private suspend fun publish(energy: EnergyTodayResponse, owner: EnergyScope, request: Long? = null) {
        val token = synchronized(this) {
            if (owner != scope() || !owner.accepts(energy) || (request != null && request != generation)) return
            if (request == null) {
                if (loadedScope == owner && _todayEnergy.value?.computedAt?.isAfter(energy.computedAt) == true) return
                ++generation
            }
            loadedScope = owner
            _todayEnergy.value = energy
            _isOfflineSnapshot.value = false
            _lastError.value = null
            _refreshing.value = false
            generation
        }
        try {
            syncPreferencesStore.saveCachedEnergyJson(ShixuJson.json.encodeToString(energy), owner.owner) {
                synchronized(this) { generation == token && owner == scope() }
            }
        } catch (_: java.io.IOException) {
            synchronized(this) {
                if (generation == token && owner == scope()) _lastError.value = "精力已更新，未能保存离线副本。"
            }
        }
    }

    internal suspend fun acceptSyncedEnergy(energy: EnergyTodayResponse, owner: EnergyScope) =
        publish(energy, owner)

    private fun expired() = ApiResult.NetworkError(IllegalStateException("账号或日期已变化，请刷新"), false)

    suspend fun fetchEnergyForDay(day: LocalDate): ApiResult<EnergyTodayResponse> {
        val owner = scope() ?: return expired()
        val result = safeApiCall { energyApi.getTodayEnergy(day) }
        if (owner != scope() || (result is ApiResult.Success && !owner.copy(day = day).accepts(result.data))) return expired()
        return result
    }

    suspend fun fetchTodayEnergy(): ApiResult<EnergyTodayResponse> {
        val owner = scope() ?: return expired()
        val token = synchronized(this) {
            if (loadedScope != owner) {
                _todayEnergy.value = null
                _isOfflineSnapshot.value = false
            }
            _lastError.value = null
            _refreshing.value = true
            ++generation
        }
        try {
            hydrateFromCache()
            if (!synchronized(this) { token == generation && owner == scope() }) return expired()
            val result = safeApiCall { energyApi.getTodayEnergy(null) }
            synchronized(this) {
                if (token != generation || owner != scope()) return expired()
                if (result is ApiResult.Success && !owner.accepts(result.data)) {
                    _lastError.value = "返回的日期或时区与当前账号不符，请重试。"
                    return expired()
                }
                when (result) {
                    is ApiResult.HttpError -> _lastError.value = ErrorMessageMapper.messageFor(result)
                    is ApiResult.NetworkError -> {
                        _isOfflineSnapshot.value = _todayEnergy.value != null
                        _lastError.value = ErrorMessageMapper.messageFor(result)
                    }
                    is ApiResult.Success -> Unit
                }
            }
            if (result is ApiResult.Success) publish(result.data, owner, token)
            return result
        } finally {
            synchronized(this) { if (token == generation) _refreshing.value = false }
        }
    }

    suspend fun fetchEnergyProfile(): ApiResult<EnergyProfileDTO> {
        val owner = scope() ?: return expired()
        val result = safeApiCall { energyApi.getEnergyProfile() }
        if (result is ApiResult.Success) {
            synchronized(this) {
                if (owner != scope() || result.data.userId.toString() != owner.owner) return expired()
                if (_energyProfile.value?.updatedAt?.isAfter(result.data.updatedAt) == true) return expired()
                _energyProfile.value = result.data
            }
        }
        return result
    }

    suspend fun updateEnergyProfile(request: UpdateEnergyProfileRequest): ApiResult<EnergyProfileDTO> {
        val owner = scope() ?: return expired()
        val result = safeApiCall { energyApi.updateEnergyProfile(request) }
        if (result is ApiResult.Success) {
            synchronized(this) {
                if (owner != scope() || result.data.userId.toString() != owner.owner) return expired()
                if (_energyProfile.value?.updatedAt?.isAfter(result.data.updatedAt) == true) return expired()
                _energyProfile.value = result.data
            }
            fetchTodayEnergy()
        }
        return result
    }

    suspend fun seedReplay(scenario: ReplayScenario, day: LocalDate? = null): ApiResult<ReplaySeedResponse> {
        val owner = scope() ?: return expired()
        val result = safeApiCall {
            biometricsApi.seedBiometricReplay(
                ReplaySeedRequest(
                    scenario = scenario,
                    day = day,
                ),
            )
        }
        if (result is ApiResult.Success) {
            if (owner != scope()) return expired()
            acceptSyncedEnergy(result.data.latestEnergy, owner)
        }
        return result
    }

    @Synchronized
    fun clear() {
        generation++
        loadedScope = null
        _refreshing.value = false
        _todayEnergy.value = null
        _energyProfile.value = null
        _isOfflineSnapshot.value = false
        _lastError.value = null
    }
}
