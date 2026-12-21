package app.shixu.core.ble

import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Test

class BleGattUuidsTest {
    @Test
    fun standardServicesAndCharacteristicsUseBluetoothAssignedNumbers() {
        val expected = mapOf(
            BleHeartRateManager.GENERIC_ACCESS_SERVICE_UUID to "00001800-0000-1000-8000-00805f9b34fb",
            BleHeartRateManager.DEVICE_NAME_CHAR_UUID to "00002a00-0000-1000-8000-00805f9b34fb",
            BleHeartRateManager.DEVICE_INFO_SERVICE_UUID to "0000180a-0000-1000-8000-00805f9b34fb",
            BleHeartRateManager.MANUFACTURER_NAME_CHAR_UUID to "00002a29-0000-1000-8000-00805f9b34fb",
            BleHeartRateManager.MODEL_NUMBER_CHAR_UUID to "00002a24-0000-1000-8000-00805f9b34fb",
            BleHeartRateManager.HEART_RATE_SERVICE_UUID to "0000180d-0000-1000-8000-00805f9b34fb",
            BleHeartRateManager.HEART_RATE_MEASUREMENT_CHAR_UUID to "00002a37-0000-1000-8000-00805f9b34fb",
            BleHeartRateManager.BATTERY_SERVICE_UUID to "0000180f-0000-1000-8000-00805f9b34fb",
            BleHeartRateManager.BATTERY_LEVEL_CHAR_UUID to "00002a19-0000-1000-8000-00805f9b34fb",
            BleHeartRateManager.CCCD_UUID to "00002902-0000-1000-8000-00805f9b34fb",
        )
        assertEquals("Every attribute must have a distinct UUID", 10, expected.size)
        expected.forEach { (actual, assignedUuid) -> assertEquals(UUID.fromString(assignedUuid), actual) }
    }

    @Test
    fun advertisedAssignedUuidsAreRecognized() {
        assertEquals(0x180D, BleDeviceClassifier.extractStandardUuid16(UUID.fromString("0000180d-0000-1000-8000-00805f9b34fb")))
        assertEquals(0xFEE0, BleDeviceClassifier.extractStandardUuid16(UUID.fromString("0000fee0-0000-1000-8000-00805f9b34fb")))
    }
}
