package app.shixu.core.ble

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/** Observes system connections only. Never scans, pairs, or opens a GATT connection. */
@Singleton
class SystemBluetoothMonitor @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    fun hasPermission(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    fun observe(): Flow<SystemBluetoothState> = callbackFlow {
        val manager = context.getSystemService(BluetoothManager::class.java)
        val adapter = manager?.adapter
        if (!hasPermission() || adapter == null) {
            trySend(SystemBluetoothState(permissionGranted = hasPermission()))
            awaitClose { }
            return@callbackFlow
        }

        val open = AtomicBoolean(true)
        val connected = ConnectedBluetoothDevices()
        val proxies = mutableMapOf<Int, BluetoothProfile>()
        val aclDevices = mutableMapOf<String, SystemBluetoothDevice>()
        val proxyLock = Any()

        fun refresh() {
            if (!open.get()) return
            val permitted = hasPermission()
            val enabled = permitted && runCatching { adapter.isEnabled }.getOrDefault(false)
            if (enabled) {
                for (profile in listOf(BluetoothProfile.GATT, BluetoothProfile.GATT_SERVER)) {
                    val devices = runCatching { manager.getConnectedDevices(profile) }.getOrDefault(emptyList())
                    connected.updateProfile(profile, devices.map { device ->
                        SystemBluetoothDevice(device.address, runCatching { device.name }.getOrNull()?.takeIf { it.isNotBlank() }
                            ?: "蓝牙设备（${device.address.takeLast(5)}）")
                    })
                }
                synchronized(proxyLock) {
                    proxies.forEach { (profile, proxy) ->
                        val devices = runCatching { proxy.connectedDevices }.getOrDefault(emptyList())
                        connected.updateProfile(profile, devices.map { device ->
                            SystemBluetoothDevice(device.address, runCatching { device.name }.getOrNull()?.takeIf { it.isNotBlank() }
                                ?: "蓝牙设备（${device.address.takeLast(5)}）")
                        })
                    }
                }
            } else {
                connected.clear()
                aclDevices.clear()
            }
            trySend(SystemBluetoothState(permitted, enabled, if (enabled) connected.snapshot() else emptyList()))
        }

        val listener = object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                synchronized(proxyLock) {
                    if (!open.get()) {
                        runCatching { adapter.closeProfileProxy(profile, proxy) }
                        return
                    }
                    proxies[profile] = proxy
                }
                refresh()
            }

            override fun onServiceDisconnected(profile: Int) {
                synchronized(proxyLock) { proxies.remove(profile) }
                connected.updateProfile(profile, emptyList())
                refresh()
            }
        }

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(receiverContext: Context, intent: Intent) {
                @Suppress("DEPRECATION")
                val device = intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)
                if (device != null && hasPermission()) runCatching {
                    when (intent.action) {
                        BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                            aclDevices.remove(device.address)
                            connected.remove(device.address)
                        }
                        BluetoothDevice.ACTION_ACL_CONNECTED, BluetoothDevice.ACTION_NAME_CHANGED -> {
                            if (intent.action == BluetoothDevice.ACTION_ACL_CONNECTED || device.address in aclDevices) {
                                aclDevices[device.address] = SystemBluetoothDevice(device.address,
                                    device.name?.takeIf { it.isNotBlank() } ?: "蓝牙设备（${device.address.takeLast(5)}）")
                            }
                        }
                    }
                    connected.updateProfile(ACL_PROFILE, aclDevices.values.toList())
                }
                if (intent.action == BluetoothAdapter.ACTION_STATE_CHANGED &&
                    intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR) != BluetoothAdapter.STATE_ON) {
                    connected.clear()
                    aclDevices.clear()
                }
                refresh()
            }
        }
        val filter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            addAction(BluetoothDevice.ACTION_NAME_CHANGED)
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(BluetoothAdapter.ACTION_CONNECTION_STATE_CHANGED)
            addAction("android.bluetooth.a2dp.profile.action.CONNECTION_STATE_CHANGED")
            addAction("android.bluetooth.headset.profile.action.CONNECTION_STATE_CHANGED")
        }
        // These platform Bluetooth actions are protected broadcasts. Bluetooth events may originate
        // from the privileged Bluetooth process, so RECEIVER_EXPORTED is required.
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
        refresh()
        listOf(BluetoothProfile.HEADSET, BluetoothProfile.A2DP).forEach { profile ->
            runCatching { adapter.getProfileProxy(context, listener, profile) }
        }

        awaitClose {
            open.set(false)
            runCatching { context.unregisterReceiver(receiver) }
            synchronized(proxyLock) {
                proxies.forEach { (profile, proxy) -> runCatching { adapter.closeProfileProxy(profile, proxy) } }
                proxies.clear()
            }
        }
    }

    private companion object { const val ACL_PROFILE = -1 }
}
