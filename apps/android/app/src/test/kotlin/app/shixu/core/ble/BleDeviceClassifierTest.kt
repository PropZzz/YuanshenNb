package app.shixu.core.ble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class BleDeviceClassifierTest {

    @Test
    fun bondedNameDoesNotImplyLiveAdvertisementOrConnectability() {
        val device = BleDeviceClassifier.classify(BleRawDeviceSignals(
            address = "AA:BB:CC:DD:69:3C", deviceName = "OPPO Watch 4 Pro 693C",
            source = BleDeviceSource.BONDED,
        ))
        assertFalse(device.seenInCurrentScan)
        assertNull(device.isConnectable)
        assertFalse(device.advertisesHeartRate)
    }

    @Test
    fun liveAdvertisementKeepsConnectabilityIndependentOfBondedSource() {
        val device = BleDeviceClassifier.classify(BleRawDeviceSignals(
            address = "AA:BB:CC:DD:69:3C", deviceName = "OPPO Watch 4 Pro 693C",
            source = BleDeviceSource.BONDED, rssi = -50,
            seenInCurrentScan = true, isConnectable = false,
        ))
        assertTrue(device.seenInCurrentScan)
        assertEquals(false, device.isConnectable)
        assertEquals(BleDeviceSource.BONDED, device.source)
    }

    @Test
    fun systemMetadataCannotEraseLiveScanEvidence() {
        val live = BleDiscoveredDevice("AA:BB:CC:DD:69:3C", "OPPO Watch 4 Pro 693C", -60,
            seenInCurrentScan = true, isConnectable = true)
        val bonded = live.copy(rssi = 0, source = BleDeviceSource.BONDED,
            seenInCurrentScan = false, isConnectable = null)
        for (merged in listOf(BleDeviceClassifier.merge(live, bonded), BleDeviceClassifier.merge(bonded, live))) {
            assertTrue(merged.seenInCurrentScan)
            assertEquals(true, merged.isConnectable)
            assertEquals(BleDeviceSource.BONDED, merged.source)
        }
    }

    @Test
    fun latestAdvertisementUpdatesConnectability() {
        val live = BleDiscoveredDevice("AA:BB:CC:DD:69:3C", "OPPO Watch 4 Pro 693C", -60,
            seenInCurrentScan = true, isConnectable = true)
        val merged = BleDeviceClassifier.merge(live, live.copy(isConnectable = false))
        assertEquals(false, merged.isConnectable)
    }

    @Test
    fun resolvesRealNameFromScanRecordWhenBluetoothDeviceNameIsNull() {
        val device = BleDeviceClassifier.classify(
            BleRawDeviceSignals(
                address = "AA:BB:CC:DD:8B:2F",
                scanRecordName = "HUAWEI WATCH GT 4-8B2",
                deviceAlias = null,
                deviceName = null,
                rssi = -58,
                manufacturerCompanyIds = setOf(0x027D),
            ),
        )

        assertEquals("HUAWEI WATCH GT 4-8B2", device.name)
        assertTrue(device.hasRealName)
        assertEquals(BleDeviceCategory.SMARTWATCH, device.category)
        assertEquals("华为", device.brandHint)
        assertEquals("信号极强", device.signalLabel)
        assertTrue(device.isWearableCandidate)
    }

    @Test
    fun prefersCustomDeviceAliasOverRawDeviceName() {
        val device = BleDeviceClassifier.classify(
            BleRawDeviceSignals(
                address = "11:22:33:44:55:66",
                scanRecordName = "Forerunner 265",
                deviceAlias = "我的跑步手表",
                deviceName = "Forerunner 265",
                source = BleDeviceSource.BONDED,
                btMajorDeviceClass = BleDeviceClassifier.BT_MAJOR_WEARABLE,
                btDeviceClass = BleDeviceClassifier.BT_DEVICE_WEARABLE_WRIST_WATCH,
            ),
        )

        assertEquals("我的跑步手表", device.name)
        assertEquals(BleDeviceCategory.SMARTWATCH, device.category)
        assertEquals(BleDeviceSource.BONDED, device.source)
    }

    @Test
    fun classifiesMajorSmartwatchesBandsAndHeartRateStrapsAccurately() {
        val cases = listOf(
            Triple("Xiaomi Smart Band 9", BleDeviceCategory.FITNESS_BAND, "小米"),
            Triple("Redmi Watch 4", BleDeviceCategory.SMARTWATCH, "小米"),
            Triple("Amazfit Balance", BleDeviceCategory.SMARTWATCH, "Amazfit"),
            Triple("Garmin Forerunner 265", BleDeviceCategory.SMARTWATCH, "Garmin"),
            Triple("Polar H10 9A8B7C", BleDeviceCategory.HEART_RATE_STRAP, "Polar"),
            Triple("Polar Vantage V3", BleDeviceCategory.SMARTWATCH, "Polar"),
            Triple("Galaxy Watch6 Classic", BleDeviceCategory.SMARTWATCH, "三星"),
            Triple("Galaxy Fit3", BleDeviceCategory.FITNESS_BAND, "三星"),
            Triple("OPPO Watch X", BleDeviceCategory.SMARTWATCH, "OPPO"),
            Triple("vivo WATCH 3", BleDeviceCategory.SMARTWATCH, "vivo"),
            Triple("HONOR Band 9", BleDeviceCategory.FITNESS_BAND, "荣耀"),
            Triple("COROS PACE 3", BleDeviceCategory.SMARTWATCH, "COROS"),
            Triple("Suunto Race", BleDeviceCategory.SMARTWATCH, "Suunto"),
            Triple("HUAWEI WATCH Buds", BleDeviceCategory.SMARTWATCH, "华为"),
            Triple("Fitbit Charge 6", BleDeviceCategory.FITNESS_BAND, "Fitbit"),
            Triple("小米手环 9 Pro", BleDeviceCategory.FITNESS_BAND, "小米"),
            Triple("华为手表 GT 5", BleDeviceCategory.SMARTWATCH, "华为"),
            Triple("迈金心率带 H64", BleDeviceCategory.HEART_RATE_STRAP, "迈金"),
        )

        for ((rawName, expectedCategory, expectedBrand) in cases) {
            val classified = BleDeviceClassifier.classify(
                BleRawDeviceSignals(
                    address = "AA:BB:CC:DD:EE:FF",
                    scanRecordName = rawName,
                    rssi = -65,
                ),
            )
            assertEquals("category mismatch for $rawName", expectedCategory, classified.category)
            assertEquals("brand mismatch for $rawName", expectedBrand, classified.brandHint)
            assertTrue("expected wearable candidate for $rawName", classified.isWearableCandidate)
        }
    }

    @Test
    fun doesNotMisclassifyEarbudsOrAudioAccessoriesAsWearables() {
        val nonWearables = listOf(
            "Xiaomi Buds 4 Pro" to setOf(0x038F),
            "HUAWEI FreeBuds Pro 3" to setOf(0x027D),
            "AirPods Pro" to setOf(0x004C),
            "Galaxy Buds2 Pro" to setOf(0x0075),
        )

        for ((name, companyIds) in nonWearables) {
            val device = BleDeviceClassifier.classify(
                BleRawDeviceSignals(
                    address = "AA:BB:CC:DD:EE:01",
                    scanRecordName = name,
                    rssi = -52,
                    manufacturerCompanyIds = companyIds,
                ),
            )
            assertEquals("audio device should stay GENERIC_BLE: $name", BleDeviceCategory.GENERIC_BLE, device.category)
            assertFalse("audio device should not be wearable candidate: $name", device.isWearableCandidate)
        }
    }

    @Test
    fun parsesGapAppearanceAndStandardUuid16Safely() {
        // LTV: [len=2, type=0x01(flags), val=0x06], [len=3, type=0x19(appearance), 0xC1, 0x00 (= 0x00C1 Sports Watch)]
        val advBytes = byteArrayOf(0x02, 0x01, 0x06, 0x03, 0x19, 0xC1.toByte(), 0x00)
        assertEquals(0x00C1, BleDeviceClassifier.parseGapAppearance(advBytes))

        val truncatedBytes = byteArrayOf(0x05, 0x19, 0xC1.toByte())
        assertNull(BleDeviceClassifier.parseGapAppearance(truncatedBytes))

        assertEquals(0x180D, BleDeviceClassifier.extractStandardUuid16(BleHeartRateManager.HEART_RATE_SERVICE_UUID))
        assertEquals(0xFEE0, BleDeviceClassifier.extractStandardUuid16(UUID.fromString("0000fee0-0000-1000-8000-00805f9b34fb")))
        assertNull(BleDeviceClassifier.extractStandardUuid16(UUID.fromString("12345678-1234-5678-1234-56789abcdef0")))

        val unnamedWatch = BleDeviceClassifier.classify(
            BleRawDeviceSignals(
                address = "DE:AD:BE:EF:12:34",
                rssi = -64,
                appearance = 0x00C1,
                serviceUuids16 = setOf(0x180D),
            ),
        )
        assertEquals(BleDeviceCategory.SMARTWATCH, unnamedWatch.category)
        assertTrue(unnamedWatch.advertisesHeartRate)
        assertFalse(unnamedWatch.hasRealName)
        assertEquals("智能手表 (12:34)", unnamedWatch.name)
    }

    @Test
    fun mergesBondedDeviceWithLiveScanAndRetainsBestMetadata() {
        val bonded = BleDeviceClassifier.classify(
            BleRawDeviceSignals(
                address = "AA:11:22:33:44:55",
                deviceName = "HUAWEI WATCH GT 4",
                rssi = 0,
                source = BleDeviceSource.BONDED,
            ),
        )
        val advPacketWithoutName = BleDeviceClassifier.classify(
            BleRawDeviceSignals(
                address = "AA:11:22:33:44:55",
                rssi = -56,
                source = BleDeviceSource.BLE_SCAN,
                serviceUuids16 = setOf(0x180D),
            ),
        )

        val merged = BleDeviceClassifier.merge(bonded, advPacketWithoutName)
        assertEquals("HUAWEI WATCH GT 4", merged.name)
        assertTrue(merged.hasRealName)
        assertEquals(BleDeviceSource.BONDED, merged.source)
        assertEquals(BleDeviceCategory.SMARTWATCH, merged.category)
        assertTrue(merged.advertisesHeartRate)
        assertEquals(-56, merged.rssi)

        // 先收到匿名 0x180D 广播包，再收到含真实名称的 ScanResponse 时应纠正为真实品类
        val unnamedHrAdv = BleDeviceClassifier.classify(
            BleRawDeviceSignals(
                address = "BB:11:22:33:44:55",
                rssi = -60,
                serviceUuids16 = setOf(0x180D),
            ),
        )
        val namedScanRsp = BleDeviceClassifier.classify(
            BleRawDeviceSignals(
                address = "BB:11:22:33:44:55",
                scanRecordName = "Xiaomi Smart Band 9",
                rssi = -59,
            ),
        )
        val mergedRsp = BleDeviceClassifier.merge(unnamedHrAdv, namedScanRsp)
        assertEquals("Xiaomi Smart Band 9", mergedRsp.name)
        assertEquals(BleDeviceCategory.FITNESS_BAND, mergedRsp.category)
        assertTrue(mergedRsp.advertisesHeartRate)
    }

    @Test
    fun backfillsRealNameManufacturerModelAndBatteryFromGattCharacteristics() {
        val initial = BleDeviceClassifier.classify(
            BleRawDeviceSignals(
                address = "AA:BB:CC:DD:99:88",
                rssi = -62,
                serviceUuids16 = setOf(0x180D),
            ),
        )
        assertFalse(initial.hasRealName)

        val parsedName = BleDeviceClassifier.sanitizeGattText("WATCH GT 4\u0000\u0000".toByteArray())
        val parsedManuf = BleDeviceClassifier.sanitizeGattText("HUAWEI\u0000".toByteArray())
        val parsedModel = BleDeviceClassifier.sanitizeGattText("PNX-B19".toByteArray())
        val parsedBattery = BleDeviceClassifier.parseBatteryPercent(byteArrayOf(86))
        assertNull(BleDeviceClassifier.parseBatteryPercent(byteArrayOf(0xFF.toByte())))

        val enriched = BleDeviceClassifier.withGattMetadata(
            device = initial,
            gattName = parsedName,
            manufacturerName = parsedManuf,
            modelNumber = parsedModel,
            batteryPercent = parsedBattery,
        )

        assertEquals("WATCH GT 4", enriched.name)
        assertTrue(enriched.hasRealName)
        assertEquals(BleDeviceCategory.SMARTWATCH, enriched.category)
        assertEquals("HUAWEI", enriched.manufacturerName)
        assertEquals("PNX-B19", enriched.modelNumber)
        assertEquals(86, enriched.batteryPercent)
        assertEquals("HUAWEI · PNX-B19 · 电量 86%", enriched.hardwareSummary)
    }

    @Test
    fun ranksWearablesAboveGenericDevicesAndDropsAnonymousNoise() {
        val anonymousNoise = BleDeviceClassifier.classify(
            BleRawDeviceSignals(address = "00:00:00:00:00:01", rssi = -82),
        )
        assertFalse(BleDeviceClassifier.shouldKeepInDiscovery(anonymousNoise))

        val hrWatch = BleDeviceClassifier.classify(
            BleRawDeviceSignals(
                address = "00:00:00:00:00:02",
                scanRecordName = "Garmin Forerunner 265",
                rssi = -70,
                serviceUuids16 = setOf(0x180D),
            ),
        )
        val bondedWatch = BleDeviceClassifier.classify(
            BleRawDeviceSignals(
                address = "00:00:00:00:00:03",
                deviceName = "HUAWEI WATCH GT 4",
                rssi = 0,
                source = BleDeviceSource.BONDED,
            ),
        )
        val nearbyBand = BleDeviceClassifier.classify(
            BleRawDeviceSignals(
                address = "00:00:00:00:00:04",
                scanRecordName = "Xiaomi Smart Band 9",
                rssi = -55,
            ),
        )
        val speaker = BleDeviceClassifier.classify(
            BleRawDeviceSignals(
                address = "00:00:00:00:00:05",
                scanRecordName = "Living Room Speaker",
                rssi = -45,
            ),
        )

        val all = listOf(speaker, nearbyBand, bondedWatch, hrWatch)
        val wearableOnly = BleDeviceClassifier.sortAndFilter(all, showAllNearby = false)
        assertEquals(listOf("Garmin Forerunner 265", "HUAWEI WATCH GT 4", "Xiaomi Smart Band 9"), wearableOnly.map { it.name })

        val showAll = BleDeviceClassifier.sortAndFilter(all, showAllNearby = true)
        assertEquals(
            listOf("Garmin Forerunner 265", "HUAWEI WATCH GT 4", "Xiaomi Smart Band 9", "Living Room Speaker"),
            showAll.map { it.name },
        )
    }
}
