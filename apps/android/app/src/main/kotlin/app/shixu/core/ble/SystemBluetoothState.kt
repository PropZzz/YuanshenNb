package app.shixu.core.ble

data class SystemBluetoothDevice(val address: String, val name: String)
data class SystemBluetoothState(
    val permissionGranted: Boolean = false,
    val enabled: Boolean = false,
    val devices: List<SystemBluetoothDevice> = emptyList(),
)

internal class ConnectedBluetoothDevices {
    private val profiles = mutableMapOf<Int, List<SystemBluetoothDevice>>()

    @Synchronized
    fun updateProfile(profile: Int, devices: List<SystemBluetoothDevice>) {
        profiles[profile] = devices
    }

    @Synchronized
    fun snapshot(): List<SystemBluetoothDevice> = profiles.values.flatten()
        .distinctBy { it.address }
        .sortedWith(compareBy({ it.name }, { it.address }))

    @Synchronized
    fun remove(address: String) {
        profiles.replaceAll { _, devices -> devices.filterNot { it.address == address } }
    }

    @Synchronized
    fun clear() {
        profiles.clear()
    }
}
