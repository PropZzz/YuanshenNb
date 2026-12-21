package app.shixu.core.ble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemBluetoothStateTest {
    private val watch = SystemBluetoothDevice("AA:BB:CC:DD:69:3C", "OPPO Watch 4 Pro 693C")
    private val headset = SystemBluetoothDevice("AA:BB:CC:DD:12:34", "我的耳机")

    @Test fun mergesConnectedProfilesWithoutDuplicatingOrRenamingTheWatch() {
        val devices = ConnectedBluetoothDevices()
        devices.updateProfile(1, listOf(watch))
        devices.updateProfile(2, listOf(watch, headset))
        assertEquals(setOf(watch, headset), devices.snapshot().toSet())
        assertEquals(2, devices.snapshot().size)
    }

    @Test fun aProfileDisconnectDoesNotRemoveAnotherConnectedProfile() {
        val devices = ConnectedBluetoothDevices()
        devices.updateProfile(1, listOf(watch))
        devices.updateProfile(2, listOf(watch))
        devices.updateProfile(1, emptyList())
        assertEquals(listOf(watch), devices.snapshot())
        devices.remove(watch.address)
        assertTrue(devices.snapshot().isEmpty())
    }

    @Test fun clearingBluetoothStateDoesNotRestoreStaleAclDevices() {
        val devices = ConnectedBluetoothDevices()
        devices.updateProfile(-1, listOf(watch))
        devices.updateProfile(2, listOf(headset))
        devices.clear()
        assertTrue(devices.snapshot().isEmpty())
        devices.updateProfile(2, listOf(headset))
        assertEquals(listOf(headset), devices.snapshot())
    }
}
