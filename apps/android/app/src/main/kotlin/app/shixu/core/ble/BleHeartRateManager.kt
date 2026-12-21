package app.shixu.core.ble

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import app.shixu.core.database.PendingBiometricEntity
import app.shixu.core.datastore.SyncPreferencesStore
import app.shixu.core.health.BiometricFlushResult
import app.shixu.core.health.BiometricUploadQueue
import app.shixu.core.network.ShixuJson
import app.shixu.core.network.generated.models.EnergyTodayResponse
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import java.time.Instant
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

sealed interface BleConnectionState {
    data class Disconnected(val message: String? = null) : BleConnectionState
    data class Scanning(
        val devices: List<BleDiscoveredDevice>,
        val isScanning: Boolean = true,
        val statusHint: String? = null,
    ) : BleConnectionState

    data class Connecting(val device: BleDiscoveredDevice) : BleConnectionState
    data class Connected(
        val device: BleDiscoveredDevice,
        val note: String? = null,
    ) : BleConnectionState

    data class Streaming(
        val device: BleDiscoveredDevice,
        val hrBpm: Int?,
        val latestRmssdMs: Double?,
        val validRrCount: Int,
        val rejectedRrCount: Int,
        val uploadedWindowsCount: Int,
        val lastPacketAtEpochMs: Long?,
    ) : BleConnectionState
}

/**
 * 原生 BLE 蓝牙手表/心率设备识别、连接与采集管道：
 * - 双源发现：同时识别系统已连接/已配对的手表与附近 BLE 广播设备，并融合广播名/别名/UUID/Appearance/厂商 ID 识别真实名称与品类；
 * - 连接后按序串行读取 GAP 名称 (0x2A00)、厂商 (0x2A29)、型号 (0x2A24) 与电量 (0x2A19)；
 * - 若设备支持标准心率服务 (0x180D / 0x2A37)，实时采集心率与 RR 间期并按 60s 窗口批量补传；
 * - 若手表未开启标准心率广播，仍保持稳定连接并展示真实设备名称、型号与电量，并清晰提示如何开启心率广播或使用系统健康数据同步。
 */
@Singleton
class BleHeartRateManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val uploadQueue: BiometricUploadQueue,
    private val syncPreferencesStore: SyncPreferencesStore,
    private val clock: () -> Instant,
) {
    private sealed interface GattOp {
        data class EnableHrNotify(
            val characteristic: BluetoothGattCharacteristic,
            val descriptor: BluetoothGattDescriptor,
            val enableValue: ByteArray,
        ) : GattOp

        data class ReadCharacteristic(
            val characteristic: BluetoothGattCharacteristic,
        ) : GattOp
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow<BleConnectionState>(BleConnectionState.Disconnected())
    val state: StateFlow<BleConnectionState> = _state.asStateFlow()

    private val _latestEnergyFromBle = MutableSharedFlow<EnergyTodayResponse>(extraBufferCapacity = 4)
    val latestEnergyFromBle: SharedFlow<EnergyTodayResponse> = _latestEnergyFromBle.asSharedFlow()

    private val discoveredMap = LinkedHashMap<String, Pair<BluetoothDevice, BleDiscoveredDevice>>()
    private val gattOpLock = Any()
    private val gattOpQueue = ArrayDeque<GattOp>()
    private var gattOpInFlight = false
    private var currentGattOp: GattOp? = null
    private var gattOpTimeoutJob: Job? = null

    private var scanTimeoutJob: Job? = null
    private var connectTimeoutJob: Job? = null
    private var serviceDiscoveryTimeoutJob: Job? = null
    private var reconnectJob: Job? = null
    @Volatile
    private var activeScanCallback: ScanCallback? = null
    private var activeScanHint: String? = null
    private var lastScanEmitMs: Long = 0L
    private var activeGatt: BluetoothGatt? = null
    private var activeDevice: BleDiscoveredDevice? = null
    private var aggregator: RrWindowAggregator? = null
    private var uploadedWindowsCount = 0
    private var reconnectAttempt = 0

    @Volatile
    private var userInitiatedDisconnect = false

    fun requiredRuntimePermissions(): Array<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }

    fun hasPermissions(): Boolean = requiredRuntimePermissions().all { perm ->
        ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
    }

    fun isBluetoothEnabled(): Boolean {
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
        return adapter?.isEnabled == true
    }

    fun reportPermissionDenied() {
        val hint = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            "未授予「附近设备」蓝牙权限，请在系统设置中允许后重新搜索手表"
        } else {
            "未授予定位权限（Android 11 及以下扫描蓝牙设备必需），请在系统设置中允许后重试"
        }
        _state.value = BleConnectionState.Disconnected(hint)
    }

    @SuppressLint("MissingPermission")
    fun startScan() {
        if (!hasPermissions()) {
            _state.value = BleConnectionState.Disconnected("请先授予蓝牙扫描与连接权限")
            return
        }
        val bluetoothManager = context.getSystemService(BluetoothManager::class.java)
        val adapter = bluetoothManager?.adapter
        if (adapter == null || !adapter.isEnabled) {
            _state.value = BleConnectionState.Disconnected("请先开启手机蓝牙")
            return
        }

        val locationHint = if (isLocationRequiredAndDisabled()) {
            "系统定位未开启，可能无法搜索到未配对的新设备；已配对的手表仍可直接点击连接"
        } else {
            null
        }

        stopScanInternal(keepDiscovered = false, resetToDisconnected = false)
        synchronized(discoveredMap) {
            discoveredMap.clear()
            seedSystemDevicesLocked(bluetoothManager, adapter)
        }
        activeScanHint = locationHint
        lastScanEmitMs = System.currentTimeMillis()

        val initialDevices = snapshotSortedDevices()
        Log.i(LOG_TAG, "scan_start systemRecords=${initialDevices.size}")
        val scanner = adapter.bluetoothLeScanner
        if (scanner == null) {
            if (initialDevices.isNotEmpty()) {
                _state.value = BleConnectionState.Scanning(
                    devices = initialDevices,
                    isScanning = false,
                    statusHint = "当前设备不支持主动低功耗扫描，已列出系统已配对设备",
                )
            } else {
                _state.value = BleConnectionState.Disconnected("当前设备不支持蓝牙设备搜索")
            }
            return
        }

        _state.value = BleConnectionState.Scanning(
            devices = initialDevices,
            isScanning = true,
            statusHint = locationHint,
        )

        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()

        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                handleScanResult(result)
            }

            override fun onBatchScanResults(results: MutableList<ScanResult>) {
                results.forEach(::handleScanResult)
            }

            override fun onScanFailed(errorCode: Int) {
                Log.w(LOG_TAG, "scan_failed code=$errorCode")
                activeScanCallback = null
                scanTimeoutJob?.cancel()
                scanTimeoutJob = null
                val current = snapshotSortedDevices()
                if (current.isNotEmpty()) {
                    _state.value = BleConnectionState.Scanning(
                        devices = current,
                        isScanning = false,
                        statusHint = "附近蓝牙扫描受限（错误码 $errorCode），已显示系统已配对设备",
                    )
                } else {
                    _state.value = BleConnectionState.Disconnected("蓝牙搜索失败，请稍后重试")
                }
            }
        }

        activeScanCallback = callback
        runCatching {
            // 不使用 0x180D 单一硬件过滤，确保华为/小米/Amazfit/三星/Garmin 等智能手表均能被识别
            scanner.startScan(null, settings, callback)
        }.onFailure {
            Log.w(LOG_TAG, "scan_start_failed", it)
            activeScanCallback = null
            if (initialDevices.isNotEmpty()) {
                _state.value = BleConnectionState.Scanning(
                    devices = initialDevices,
                    isScanning = false,
                    statusHint = "无法启动附近蓝牙扫描，已显示已配对设备",
                )
            } else {
                _state.value = BleConnectionState.Disconnected("无法搜索蓝牙设备，请检查蓝牙是否开启")
            }
            return
        }

        scanTimeoutJob?.cancel()
        scanTimeoutJob = scope.launch {
            delay(SCAN_DURATION_MS)
            stopScanInternal(keepDiscovered = true, resetToDisconnected = true)
        }
    }

    fun stopScan() {
        stopScanInternal(keepDiscovered = true, resetToDisconnected = true)
    }

    fun dismissScanResults() {
        stopScanInternal(keepDiscovered = false, resetToDisconnected = true)
        if (_state.value is BleConnectionState.Scanning) {
            _state.value = BleConnectionState.Disconnected()
        }
    }

    @SuppressLint("MissingPermission")
    fun connectTo(address: String, fallbackName: String? = null) {
        if (!hasPermissions()) {
            _state.value = BleConnectionState.Disconnected("缺少蓝牙连接权限")
            return
        }
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
        if (adapter == null || !adapter.isEnabled) {
            _state.value = BleConnectionState.Disconnected("请先开启手机蓝牙")
            return
        }
        val entry = synchronized(discoveredMap) { discoveredMap[address] }
        val btDevice = entry?.first ?: runCatching { adapter.getRemoteDevice(address) }.getOrNull()
        if (btDevice == null) {
            _state.value = BleConnectionState.Disconnected("未找到目标蓝牙设备，请重新搜索")
            return
        }
        val deviceInfo = entry?.second ?: buildDeviceFromBluetoothDevice(
            device = btDevice,
            source = if (isBonded(btDevice)) BleDeviceSource.BONDED else BleDeviceSource.BLE_SCAN,
            fallbackName = fallbackName,
        )

        stopScanInternal(keepDiscovered = true, resetToDisconnected = false)
        reconnectJob?.cancel()
        closeGattInternal()

        userInitiatedDisconnect = false
        reconnectAttempt = 0
        activeDevice = deviceInfo
        uploadedWindowsCount = 0
        aggregator = RrWindowAggregator(
            deviceIdentifier = deviceInfo.address,
            deviceName = deviceInfo.name,
            nowMsProvider = { clock().toEpochMilli() },
        )
        _state.value = BleConnectionState.Connecting(deviceInfo)
        scope.launch {
            syncPreferencesStore.updateLastBleDevice(deviceInfo.address, deviceInfo.name)
        }
        openGattConnection(btDevice, deviceInfo)
    }

    fun recheckHeartRateService() {
        val current = _state.value
        val dev = when (current) {
            is BleConnectionState.Connected -> current.device
            is BleConnectionState.Streaming -> current.device
            else -> activeDevice
        } ?: return
        connectTo(dev.address, dev.name)
    }

    @SuppressLint("MissingPermission")
    fun disconnect() {
        userInitiatedDisconnect = true
        reconnectJob?.cancel()
        stopScanInternal(keepDiscovered = false, resetToDisconnected = false)
        val remaining = aggregator?.flushCurrentWindow().orEmpty()
        closeGattInternal()
        activeDevice = null
        _state.value = BleConnectionState.Disconnected("已断开连接")
        if (remaining.isNotEmpty()) {
            scope.launch { enqueueAndFlush(remaining) }
        }
    }

    @SuppressLint("MissingPermission")
    private fun openGattConnection(btDevice: BluetoothDevice, deviceInfo: BleDiscoveredDevice) {
        val transport = if (btDevice.type == BluetoothDevice.DEVICE_TYPE_CLASSIC) {
            BluetoothDevice.TRANSPORT_AUTO
        } else {
            BluetoothDevice.TRANSPORT_LE
        }
        Log.i(LOG_TAG, "connect_start device=${deviceInfo.name} source=${deviceInfo.source} " +
            "liveAdvertisement=${deviceInfo.seenInCurrentScan} connectable=${deviceInfo.isConnectable} transport=$transport")
        val gatt = runCatching {
            btDevice.connectGatt(context, false, gattCallback, transport)
        }.onFailure { Log.w(LOG_TAG, "connect_start_failed", it) }.getOrNull()
        if (gatt == null) {
            _state.value = BleConnectionState.Disconnected("无法建立与 ${deviceInfo.name} 的蓝牙连接，请稍后重试")
            return
        }
        activeGatt = gatt
        connectTimeoutJob?.cancel()
        connectTimeoutJob = scope.launch {
            delay(CONNECT_TIMEOUT_MS)
            if (activeGatt === gatt && _state.value is BleConnectionState.Connecting) {
                Log.w(LOG_TAG, "connect_timeout stage=gatt_connect elapsedMs=$CONNECT_TIMEOUT_MS device=${deviceInfo.name}")
                closeGattInternal()
                _state.value = BleConnectionState.Disconnected(
                    (activeDevice ?: deviceInfo).connectionTimeoutMessage(),
                )
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun seedSystemDevicesLocked(
        bluetoothManager: BluetoothManager,
        adapter: android.bluetooth.BluetoothAdapter,
    ) {
        val connectedDevices = runCatching {
            bluetoothManager.getConnectedDevices(BluetoothProfile.GATT)
        }.getOrDefault(emptyList())

        for (device in connectedDevices) {
            val address = device.address ?: continue
            val item = buildDeviceFromBluetoothDevice(
                device = device,
                source = BleDeviceSource.SYSTEM_CONNECTED,
            )
            discoveredMap[address] = device to BleDeviceClassifier.merge(discoveredMap[address]?.second, item)
        }

        val bondedDevices = runCatching { adapter.bondedDevices.orEmpty() }.getOrDefault(emptySet())
        for (device in bondedDevices) {
            val address = device.address ?: continue
            val item = buildDeviceFromBluetoothDevice(
                device = device,
                source = BleDeviceSource.BONDED,
            )
            val isClassicOnly = runCatching { device.type == BluetoothDevice.DEVICE_TYPE_CLASSIC }.getOrDefault(false)
            if (isClassicOnly && item.category == BleDeviceCategory.GENERIC_BLE) {
                continue
            }
            discoveredMap[address] = device to BleDeviceClassifier.merge(discoveredMap[address]?.second, item)
        }
    }

    @SuppressLint("MissingPermission")
    private fun handleScanResult(result: ScanResult) {
        if (activeScanCallback == null) return
        val device = result.device ?: return
        val address = device.address ?: return
        val record = result.scanRecord

        val uuid16Set = buildSet {
            record?.serviceUuids?.forEach { parcelUuid ->
                BleDeviceClassifier.extractStandardUuid16(parcelUuid.uuid)?.let(::add)
            }
        }
        val companyIds = buildSet {
            val msd = record?.manufacturerSpecificData
            if (msd != null) {
                for (i in 0 until msd.size()) {
                    add(msd.keyAt(i))
                }
            }
        }
        val appearance = BleDeviceClassifier.parseGapAppearance(record?.bytes)
        val btClass = runCatching { device.bluetoothClass }.getOrNull()

        val signals = BleRawDeviceSignals(
            address = address,
            scanRecordName = record?.deviceName,
            deviceAlias = safeDeviceAlias(device),
            deviceName = safeDeviceName(device),
            rssi = result.rssi,
            source = if (isBonded(device)) BleDeviceSource.BONDED else BleDeviceSource.BLE_SCAN,
            serviceUuids16 = uuid16Set,
            manufacturerCompanyIds = companyIds,
            appearance = appearance,
            btMajorDeviceClass = btClass?.majorDeviceClass,
            btDeviceClass = btClass?.deviceClass,
            seenInCurrentScan = true,
            isConnectable = result.isConnectable,
        )

        val classified = BleDeviceClassifier.classify(signals)
        if (!BleDeviceClassifier.shouldKeepInDiscovery(classified)) {
            return
        }

        var shouldEmitNow = false
        val updatedSnapshot: List<BleDiscoveredDevice>?
        synchronized(discoveredMap) {
            val existing = discoveredMap[address]?.second
            val merged = BleDeviceClassifier.merge(existing, classified)
            discoveredMap[address] = device to merged

            val nowMs = System.currentTimeMillis()
            val structurallyChanged = existing == null ||
                existing.name != merged.name ||
                existing.category != merged.category ||
                existing.advertisesHeartRate != merged.advertisesHeartRate ||
                existing.source != merged.source ||
                existing.seenInCurrentScan != merged.seenInCurrentScan ||
                existing.isConnectable != merged.isConnectable
            if (existing?.seenInCurrentScan != true && merged.source != BleDeviceSource.BLE_SCAN) {
                Log.i(LOG_TAG, "scan_known_device device=${merged.name} connectable=${merged.isConnectable} hrService=${merged.advertisesHeartRate}")
            }
            if (structurallyChanged || (nowMs - lastScanEmitMs) >= SCAN_EMIT_THROTTLE_MS) {
                lastScanEmitMs = nowMs
                shouldEmitNow = true
                updatedSnapshot = BleDeviceClassifier.sortAndFilter(
                    devices = discoveredMap.values.map { it.second },
                    showAllNearby = true,
                )
            } else {
                updatedSnapshot = null
            }
        }

        if (shouldEmitNow && updatedSnapshot != null && _state.value is BleConnectionState.Scanning) {
            _state.value = BleConnectionState.Scanning(
                devices = updatedSnapshot,
                isScanning = activeScanCallback != null,
                statusHint = activeScanHint,
            )
        }
    }

    @SuppressLint("MissingPermission")
    private fun buildDeviceFromBluetoothDevice(
        device: BluetoothDevice,
        source: BleDeviceSource,
        fallbackName: String? = null,
    ): BleDiscoveredDevice {
        val btClass = runCatching { device.bluetoothClass }.getOrNull()
        return BleDeviceClassifier.classify(
            BleRawDeviceSignals(
                address = device.address.orEmpty(),
                scanRecordName = fallbackName,
                deviceAlias = safeDeviceAlias(device),
                deviceName = safeDeviceName(device),
                rssi = 0,
                source = source,
                btMajorDeviceClass = btClass?.majorDeviceClass,
                btDeviceClass = btClass?.deviceClass,
            ),
        )
    }

    private fun snapshotSortedDevices(): List<BleDiscoveredDevice> = synchronized(discoveredMap) {
        BleDeviceClassifier.sortAndFilter(
            devices = discoveredMap.values.map { it.second },
            showAllNearby = true,
        )
    }

    private fun isLocationRequiredAndDisabled(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) return false
        val lm = context.getSystemService(LocationManager::class.java) ?: return false
        return !LocationManagerCompat.isLocationEnabled(lm)
    }

    @SuppressLint("MissingPermission")
    private fun isBonded(device: BluetoothDevice): Boolean =
        hasPermissions() && runCatching { device.bondState == BluetoothDevice.BOND_BONDED }.getOrDefault(false)

    @SuppressLint("MissingPermission")
    private fun stopScanInternal(keepDiscovered: Boolean, resetToDisconnected: Boolean) {
        scanTimeoutJob?.cancel()
        scanTimeoutJob = null
        val cb = activeScanCallback
        activeScanCallback = null
        if (cb != null) {
            val devices = snapshotSortedDevices()
            Log.i(LOG_TAG, "scan_finished total=${devices.size} live=${devices.count { it.seenInCurrentScan }} " +
                "systemOnly=${devices.count { !it.seenInCurrentScan }}")
            val scanner = context.getSystemService(BluetoothManager::class.java)?.adapter?.bluetoothLeScanner
            if (hasPermissions() && scanner != null) {
                runCatching { scanner.stopScan(cb) }
            }
        }

        if (_state.value is BleConnectionState.Scanning) {
            val found = snapshotSortedDevices()
            if (keepDiscovered && found.isNotEmpty()) {
                _state.value = BleConnectionState.Scanning(
                    devices = found,
                    isScanning = false,
                    statusHint = activeScanHint,
                )
            } else if (resetToDisconnected) {
                _state.value = BleConnectionState.Disconnected(
                    activeScanHint ?: if (found.isEmpty()) {
                        "附近未发现可连接的蓝牙手表或心率设备，请确认手表已开启蓝牙并靠近手机"
                    } else {
                        null
                    },
                )
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun closeGattInternal() {
        connectTimeoutJob?.cancel()
        connectTimeoutJob = null
        serviceDiscoveryTimeoutJob?.cancel()
        serviceDiscoveryTimeoutJob = null
        synchronized(gattOpLock) {
            gattOpTimeoutJob?.cancel()
            gattOpTimeoutJob = null
            gattOpQueue.clear()
            gattOpInFlight = false
            currentGattOp = null
        }
        val gatt = activeGatt ?: return
        activeGatt = null
        if (hasPermissions()) {
            runCatching { gatt.disconnect() }
            runCatching { gatt.close() }
        }
    }

    @SuppressLint("MissingPermission")
    private fun safeDeviceName(device: BluetoothDevice): String? =
        if (hasPermissions()) runCatching { device.name }.getOrNull() else null

    @SuppressLint("MissingPermission")
    private fun safeDeviceAlias(device: BluetoothDevice): String? =
        if (hasPermissions() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { device.alias }.getOrNull()
        } else {
            null
        }

    private val gattCallback = object : BluetoothGattCallback() {
        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (activeGatt !== gatt) {
                runCatching { gatt.close() }
                return
            }
            Log.i(LOG_TAG, "gatt_state status=$status newState=$newState")
            connectTimeoutJob?.cancel()
            connectTimeoutJob = null

            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                reconnectAttempt = 0
                if (hasPermissions()) {
                    val started = runCatching { gatt.discoverServices() }.getOrDefault(false)
                    if (!started) {
                        closeGattInternal()
                        _state.value = BleConnectionState.Disconnected("读取设备服务失败，请重试")
                    } else {
                        serviceDiscoveryTimeoutJob?.cancel()
                        serviceDiscoveryTimeoutJob = scope.launch {
                            delay(SERVICE_DISCOVERY_TIMEOUT_MS)
                            if (activeGatt === gatt && _state.value is BleConnectionState.Connecting) {
                                Log.w(LOG_TAG, "connect_timeout stage=service_discovery elapsedMs=$SERVICE_DISCOVERY_TIMEOUT_MS")
                                closeGattInternal()
                                _state.value = BleConnectionState.Disconnected("读取手表服务超时，请重新连接")
                            }
                        }
                    }
                }
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                synchronized(gattOpLock) {
                    gattOpTimeoutJob?.cancel()
                    gattOpTimeoutJob = null
                    gattOpQueue.clear()
                    gattOpInFlight = false
                }
                runCatching { gatt.close() }
                if (activeGatt === gatt) {
                    activeGatt = null
                }
                val remaining = aggregator?.flushCurrentWindow().orEmpty()
                if (remaining.isNotEmpty()) {
                    scope.launch { enqueueAndFlush(remaining) }
                }
                if (!userInitiatedDisconnect) {
                    scheduleReconnectOrFallback(status)
                }
            }
        }

        @SuppressLint("MissingPermission")
        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (activeGatt !== gatt) return
            Log.i(LOG_TAG, "services_discovered status=$status")
            serviceDiscoveryTimeoutJob?.cancel()
            serviceDiscoveryTimeoutJob = null
            if (status != BluetoothGatt.GATT_SUCCESS) {
                closeGattInternal()
                _state.value = BleConnectionState.Disconnected("连接设备失败，请重试")
                return
            }
            if (!hasPermissions()) return

            val hrChar = gatt.getService(HEART_RATE_SERVICE_UUID)
                ?.getCharacteristic(HEART_RATE_MEASUREMENT_CHAR_UUID)

            val currentDev = activeDevice ?: return
            val updatedDev = if (hrChar != null && !currentDev.advertisesHeartRate) {
                currentDev.copy(advertisesHeartRate = true)
            } else {
                currentDev
            }
            activeDevice = updatedDev
            Log.i(LOG_TAG, "services_ready hrService=${hrChar != null}")

            val ops = mutableListOf<GattOp>()
            if (hrChar != null) {
                val supportsNotify = hrChar.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0
                val supportsIndicate = hrChar.properties and BluetoothGattCharacteristic.PROPERTY_INDICATE != 0
                val cccd = hrChar.getDescriptor(CCCD_UUID)
                val enableValue = when {
                    supportsNotify -> BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                    supportsIndicate -> BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
                    else -> null
                }
                val locallyEnabled = runCatching { gatt.setCharacteristicNotification(hrChar, true) }.getOrDefault(false)
                if (cccd != null && enableValue != null && locallyEnabled) {
                    _state.value = BleConnectionState.Connected(updatedDev, "BLE 已连接，正在启用心率通知")
                    ops += GattOp.EnableHrNotify(hrChar, cccd, enableValue)
                } else {
                    _state.value = BleConnectionState.Connected(
                        updatedDev,
                        "已连接手表，但无法启用心率通知；请检查设备是否支持心率通知并重新连接",
                    )
                }
            } else {
                _state.value = BleConnectionState.Connected(
                    device = updatedDev,
                    note = NO_HR_SERVICE_NOTE,
                )
            }

            // 串行读取标准设备名称、厂商、型号与电量，确保界面展示真实手表信息
            listOf(
                GENERIC_ACCESS_SERVICE_UUID to DEVICE_NAME_CHAR_UUID,
                DEVICE_INFO_SERVICE_UUID to MANUFACTURER_NAME_CHAR_UUID,
                DEVICE_INFO_SERVICE_UUID to MODEL_NUMBER_CHAR_UUID,
                BATTERY_SERVICE_UUID to BATTERY_LEVEL_CHAR_UUID,
            ).forEach { (serviceUuid, charUuid) ->
                val ch = gatt.getService(serviceUuid)?.getCharacteristic(charUuid)
                if (ch != null && (ch.properties and BluetoothGattCharacteristic.PROPERTY_READ) != 0) {
                    ops += GattOp.ReadCharacteristic(ch)
                }
            }

            synchronized(gattOpLock) {
                gattOpTimeoutJob?.cancel()
                gattOpQueue.clear()
                gattOpQueue.addAll(ops)
                gattOpInFlight = false
            }
            drainNextGattOp(gatt)
        }

        override fun onDescriptorWrite(
            gatt: BluetoothGatt,
            descriptor: BluetoothGattDescriptor,
            status: Int,
        ) {
            if (activeGatt !== gatt) return
            if (descriptor.uuid == CCCD_UUID && descriptor.characteristic.uuid == HEART_RATE_MEASUREMENT_CHAR_UUID) {
                Log.i(LOG_TAG, "hr_subscription_result status=$status")
                activeDevice?.let { device ->
                    _state.value = _state.value.onHeartRateSubscriptionResult(device, status == BluetoothGatt.GATT_SUCCESS)
                }
            }
            completeCurrentGattOp(gatt, failed = status != BluetoothGatt.GATT_SUCCESS)
        }

        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
            status: Int,
        ) {
            if (activeGatt !== gatt) return
            if (status == BluetoothGatt.GATT_SUCCESS) {
                handleMetadataCharacteristic(characteristic.uuid, value)
            }
            completeCurrentGattOp(gatt)
        }

        @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int,
        ) {
            if (activeGatt !== gatt) return
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    characteristic.value?.let { handleMetadataCharacteristic(characteristic.uuid, it) }
                }
                completeCurrentGattOp(gatt)
            }
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
        ) {
            if (activeGatt !== gatt) return
            if (characteristic.uuid == HEART_RATE_MEASUREMENT_CHAR_UUID) {
                handleHeartRatePayload(value)
            }
        }

        @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
        ) {
            if (activeGatt !== gatt) return
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU &&
                characteristic.uuid == HEART_RATE_MEASUREMENT_CHAR_UUID
            ) {
                characteristic.value?.let(::handleHeartRatePayload)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun drainNextGattOp(gatt: BluetoothGatt) {
        if (activeGatt !== gatt || !hasPermissions()) return
        val nextOp: GattOp = synchronized(gattOpLock) {
            if (gattOpInFlight || gattOpQueue.isEmpty()) return
            gattOpInFlight = true
            gattOpQueue.removeFirst().also { currentGattOp = it }
        }

        val dispatched = when (nextOp) {
            is GattOp.EnableHrNotify -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    runCatching {
                        gatt.writeDescriptor(nextOp.descriptor, nextOp.enableValue) == BluetoothStatusCodes.SUCCESS
                    }.getOrDefault(false)
                } else {
                    runCatching {
                        @Suppress("DEPRECATION")
                        nextOp.descriptor.value = nextOp.enableValue
                        @Suppress("DEPRECATION")
                        gatt.writeDescriptor(nextOp.descriptor)
                    }.getOrDefault(false)
                }
            }

            is GattOp.ReadCharacteristic -> {
                runCatching { gatt.readCharacteristic(nextOp.characteristic) }.getOrDefault(false)
            }
        }

        if (!dispatched) {
            completeCurrentGattOp(gatt, failed = true)
            return
        }

        synchronized(gattOpLock) {
            gattOpTimeoutJob?.cancel()
            gattOpTimeoutJob = scope.launch {
                delay(GATT_OP_TIMEOUT_MS)
                completeCurrentGattOp(gatt, failed = true)
            }
        }
    }

    private fun completeCurrentGattOp(gatt: BluetoothGatt, failed: Boolean = false) {
        val (shouldContinue, notifyFailed) = synchronized(gattOpLock) {
            if (!gattOpInFlight) return
            gattOpTimeoutJob?.cancel()
            gattOpTimeoutJob = null
            gattOpInFlight = false
            val failedNotify = failed && currentGattOp is GattOp.EnableHrNotify
            currentGattOp = null
            gattOpQueue.isNotEmpty() to failedNotify
        }
        if (notifyFailed) activeDevice?.let {
            _state.value = BleConnectionState.Connected(it, "已连接手表，但启用心率通知失败；请重新连接后重试")
        }
        if (shouldContinue && activeGatt === gatt) {
            drainNextGattOp(gatt)
        }
    }

    private fun handleMetadataCharacteristic(uuid: UUID, value: ByteArray) {
        when (uuid) {
            DEVICE_NAME_CHAR_UUID -> {
                val parsed = BleDeviceClassifier.sanitizeGattText(value) ?: return
                applyDeviceMetadata(gattName = parsed)
            }

            MANUFACTURER_NAME_CHAR_UUID -> {
                val parsed = BleDeviceClassifier.sanitizeGattText(value) ?: return
                applyDeviceMetadata(manufacturerName = parsed)
            }

            MODEL_NUMBER_CHAR_UUID -> {
                val parsed = BleDeviceClassifier.sanitizeGattText(value) ?: return
                applyDeviceMetadata(modelNumber = parsed)
            }

            BATTERY_LEVEL_CHAR_UUID -> {
                val parsed = BleDeviceClassifier.parseBatteryPercent(value) ?: return
                applyDeviceMetadata(batteryPercent = parsed)
            }
        }
    }

    private fun applyDeviceMetadata(
        gattName: String? = null,
        manufacturerName: String? = null,
        modelNumber: String? = null,
        batteryPercent: Int? = null,
    ) {
        val previous = activeDevice ?: return
        val updated = BleDeviceClassifier.withGattMetadata(
            device = previous,
            gattName = gattName,
            manufacturerName = manufacturerName,
            modelNumber = modelNumber,
            batteryPercent = batteryPercent,
        )
        activeDevice = updated
        synchronized(discoveredMap) {
            val pair = discoveredMap[updated.address]
            if (pair != null) {
                discoveredMap[updated.address] = pair.first to BleDeviceClassifier.merge(pair.second, updated)
            }
        }
        if (updated.name != previous.name) {
            aggregator?.updateDeviceName(updated.name)
            scope.launch {
                syncPreferencesStore.updateLastBleDevice(updated.address, updated.name)
            }
        }
        when (val current = _state.value) {
            is BleConnectionState.Streaming -> _state.value = current.copy(device = updated)
            is BleConnectionState.Connected -> _state.value = current.copy(device = updated)
            is BleConnectionState.Connecting -> _state.value = current.copy(device = updated)
            else -> Unit
        }
    }

    private fun handleHeartRatePayload(payload: ByteArray) {
        val parsed = HeartRateMeasurementParser.parse(payload) ?: return
        val agg = aggregator ?: return
        val dev = activeDevice ?: return
        val now = clock()

        val closedWindowSamples = agg.addMeasurement(parsed, now.epochSecond)
        _state.value = BleConnectionState.Streaming(
            device = dev,
            hrBpm = parsed.heartRateBpm,
            latestRmssdMs = agg.latestRmssdMs,
            validRrCount = agg.totalValidRrCount,
            rejectedRrCount = agg.totalRejectedRrCount,
            uploadedWindowsCount = uploadedWindowsCount,
            lastPacketAtEpochMs = now.toEpochMilli(),
        )

        if (closedWindowSamples.isNotEmpty()) {
            scope.launch {
                enqueueAndFlush(closedWindowSamples)
            }
        }
    }

    private suspend fun enqueueAndFlush(samples: List<PendingBiometricEntity>) {
        uploadQueue.enqueue(samples)
        val result = uploadQueue.flushPending()
        if (result is BiometricFlushResult.Success) {
            uploadedWindowsCount++
            val current = _state.value
            if (current is BleConnectionState.Streaming) {
                _state.value = current.copy(uploadedWindowsCount = uploadedWindowsCount)
            }
            if (result.latestEnergy != null) {
                syncPreferencesStore.saveCachedEnergyJson(ShixuJson.json.encodeToString(result.latestEnergy))
                _latestEnergyFromBle.tryEmit(result.latestEnergy)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun scheduleReconnectOrFallback(status: Int) {
        val dev = activeDevice
        if (dev == null || reconnectAttempt >= RECONNECT_DELAYS_MS.size || !hasPermissions() || !isBluetoothEnabled()) {
            val detail = if (status == GATT_ERROR_133) {
                "与 ${dev?.name ?: "手表"} 连接被系统中断，请确认手表靠近手机后重试"
            } else {
                "蓝牙连接已断开，请重新连接"
            }
            _state.value = BleConnectionState.Disconnected(detail)
            return
        }

        val delayMs = RECONNECT_DELAYS_MS[reconnectAttempt]
        reconnectAttempt++
        _state.value = BleConnectionState.Connecting(dev)
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            delay(delayMs)
            val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
            val btDevice = runCatching { adapter?.getRemoteDevice(dev.address) }.getOrNull()
            if (btDevice == null || userInitiatedDisconnect || !hasPermissions() || adapter?.isEnabled != true) {
                _state.value = BleConnectionState.Disconnected("重连失败，请重试")
                return@launch
            }
            openGattConnection(btDevice, dev)
        }
    }

    companion object {
        private const val LOG_TAG = "ShixuBle"
        val GENERIC_ACCESS_SERVICE_UUID: UUID = UUID.fromString("00001800-0000-1000-8000-00805f9b34fb")
        val DEVICE_NAME_CHAR_UUID: UUID = UUID.fromString("00002a00-0000-1000-8000-00805f9b34fb")

        val DEVICE_INFO_SERVICE_UUID: UUID = UUID.fromString("0000180a-0000-1000-8000-00805f9b34fb")
        val MANUFACTURER_NAME_CHAR_UUID: UUID = UUID.fromString("00002a29-0000-1000-8000-00805f9b34fb")
        val MODEL_NUMBER_CHAR_UUID: UUID = UUID.fromString("00002a24-0000-1000-8000-00805f9b34fb")

        val HEART_RATE_SERVICE_UUID: UUID = UUID.fromString("0000180d-0000-1000-8000-00805f9b34fb")
        val HEART_RATE_MEASUREMENT_CHAR_UUID: UUID = UUID.fromString("00002a37-0000-1000-8000-00805f9b34fb")

        val BATTERY_SERVICE_UUID: UUID = UUID.fromString("0000180f-0000-1000-8000-00805f9b34fb")
        val BATTERY_LEVEL_CHAR_UUID: UUID = UUID.fromString("00002a19-0000-1000-8000-00805f9b34fb")

        val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

        private const val SCAN_DURATION_MS = 15_000L
        private const val CONNECT_TIMEOUT_MS = 15_000L
        private const val SERVICE_DISCOVERY_TIMEOUT_MS = 10_000L
        private const val GATT_OP_TIMEOUT_MS = 3_000L
        private const val SCAN_EMIT_THROTTLE_MS = 750L
        private const val GATT_ERROR_133 = 133
        private val RECONNECT_DELAYS_MS = longArrayOf(2_000L, 5_000L, 15_000L)

        private const val NO_HR_SERVICE_NOTE =
            "已连接手表并读取设备信息，但未检测到标准蓝牙心率广播（0x180D）。请在手表端开启「心率广播」后点击重新检测，或通过上方「系统健康数据」同步睡眠与心率。"
    }
}
