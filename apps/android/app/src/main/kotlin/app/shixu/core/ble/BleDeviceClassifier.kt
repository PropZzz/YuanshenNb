package app.shixu.core.ble

import java.util.Locale
import java.util.UUID

enum class BleDeviceCategory(val displayLabel: String) {
    SMARTWATCH("智能手表"),
    FITNESS_BAND("运动手环"),
    HEART_RATE_STRAP("心率带"),
    WEARABLE_OTHER("穿戴设备"),
    GENERIC_BLE("蓝牙设备"),
}

enum class BleDeviceSource(val badgeLabel: String?) {
    SYSTEM_CONNECTED("系统已连"),
    BONDED("已配对"),
    BLE_SCAN(null),
}

data class BleDiscoveredDevice(
    val address: String,
    val name: String,
    val rssi: Int,
    val category: BleDeviceCategory = BleDeviceCategory.GENERIC_BLE,
    val source: BleDeviceSource = BleDeviceSource.BLE_SCAN,
    val brandHint: String? = null,
    val manufacturerName: String? = null,
    val modelNumber: String? = null,
    val batteryPercent: Int? = null,
    val advertisesHeartRate: Boolean = false,
    val hasRealName: Boolean = true,
    val seenInCurrentScan: Boolean = false,
    val isConnectable: Boolean? = null,
) {
    val shortAddress: String
        get() = address.trim().takeLast(5).uppercase(Locale.ROOT)

    val isWearableCandidate: Boolean
        get() = advertisesHeartRate ||
            category != BleDeviceCategory.GENERIC_BLE ||
            source == BleDeviceSource.SYSTEM_CONNECTED

    val signalLabel: String?
        get() = when {
            rssi >= 0 -> null
            rssi >= -60 -> "信号极强"
            rssi >= -75 -> "信号良好"
            rssi >= -88 -> "信号一般"
            else -> "信号较弱"
        }

    val discoveryLabel: String
        get() = when {
            !seenInCurrentScan -> "本轮未检测到 BLE 广播"
            isConnectable == false -> "检测到 BLE 广播 · 广播标记为不可连接"
            else -> "本轮检测到 BLE 广播"
        }

    fun connectionTimeoutMessage(): String {
        val detail = when {
            !seenInCurrentScan -> "当前仅有系统设备记录，未确认该地址正在接受 BLE 连接。"
            isConnectable == false -> "本轮广播标记为不可连接。"
            else -> "本轮虽检测到广播，但设备未在时限内接受 BLE 连接。"
        }
        return "未能与 $name 建立 BLE 数据连接（超时）。${detail}已配对不代表支持心率直连；也可通过上方系统健康数据同步（需来源应用写入）。"
    }

    val hardwareSummary: String?
        get() {
            val parts = buildList {
                val brand = manufacturerName?.takeIf { it.isNotBlank() } ?: brandHint
                if (!brand.isNullOrBlank() && !name.contains(brand, ignoreCase = true)) {
                    add(brand)
                }
                val model = modelNumber?.takeIf { it.isNotBlank() }
                if (!model.isNullOrBlank() && !name.contains(model, ignoreCase = true)) {
                    add(model)
                }
                batteryPercent?.takeIf { it in 0..100 }?.let { add("电量 $it%") }
            }
            return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
        }
}

data class BleRawDeviceSignals(
    val address: String,
    val scanRecordName: String? = null,
    val deviceAlias: String? = null,
    val deviceName: String? = null,
    val rssi: Int = 0,
    val source: BleDeviceSource = BleDeviceSource.BLE_SCAN,
    val serviceUuids16: Set<Int> = emptySet(),
    val manufacturerCompanyIds: Set<Int> = emptySet(),
    val appearance: Int? = null,
    val btMajorDeviceClass: Int? = null,
    val btDeviceClass: Int? = null,
    val seenInCurrentScan: Boolean = false,
    val isConnectable: Boolean? = null,
)

/**
 * 纯 Kotlin 的蓝牙穿戴设备识别、名称解析、合并与排序器：
 * - 综合广播本地名、系统别名、蓝牙设备名、16 位服务 UUID、GAP Appearance、BluetoothClass 与厂商 Company ID；
 * - 支持识别主流智能手表、运动手环、心率带，并支持连接后按 GATT 0x2A00 / 0x2A29 / 0x2A24 / 0x2A19 回填真实名称与电量。
 */
object BleDeviceClassifier {

    const val UUID16_HEART_RATE_SERVICE = 0x180D
    const val UUID16_RUNNING_SPEED_SERVICE = 0x1814
    const val UUID16_CYCLING_SPEED_SERVICE = 0x1816
    const val UUID16_CYCLING_POWER_SERVICE = 0x1818
    const val UUID16_FITNESS_MACHINE_SERVICE = 0x1826
    const val UUID16_PHYSICAL_ACTIVITY_SERVICE = 0x183E
    const val UUID16_HUAMI_WEARABLE_A = 0xFEE0
    const val UUID16_HUAMI_WEARABLE_B = 0xFEE1
    const val UUID16_WEARABLE_SPORT = 0xFEE7
    const val UUID16_HUAWEI_WEARABLE = 0xFE86

    const val BT_MAJOR_WEARABLE = 0x0700
    const val BT_MAJOR_HEALTH = 0x0900
    const val BT_DEVICE_WEARABLE_WRIST_WATCH = 0x0704
    const val BT_DEVICE_HEALTH_PULSE_RATE = 0x0910

    private val BASE_UUID: UUID = UUID.fromString("00000000-0000-1000-8000-00805f9b34fb")
    private const val BASE_UUID_16_BIT_MASK = -0xffff00000001L // 0xFFFF0000FFFFFFFFL

    private val WEARABLE_SERVICE_UUIDS = setOf(
        UUID16_HEART_RATE_SERVICE,
        UUID16_RUNNING_SPEED_SERVICE,
        UUID16_CYCLING_SPEED_SERVICE,
        UUID16_CYCLING_POWER_SERVICE,
        UUID16_FITNESS_MACHINE_SERVICE,
        UUID16_PHYSICAL_ACTIVITY_SERVICE,
        UUID16_HUAMI_WEARABLE_A,
        UUID16_HUAMI_WEARABLE_B,
        UUID16_WEARABLE_SPORT,
        UUID16_HUAWEI_WEARABLE,
    )

    // 官方 Bluetooth SIG Assigned Numbers Company Identifiers
    private val COMPANY_ID_BRANDS = mapOf(
        0x004C to "Apple",
        0x006B to "Polar",
        0x0075 to "三星",
        0x0087 to "Garmin",
        0x009F to "Suunto",
        0x00E0 to "Google",
        0x0157 to "Amazfit / 华米",
        0x027D to "华为",
        0x038F to "小米",
        0x079A to "OPPO",
    )

    // 几乎专属于穿戴/心率硬件的厂商 Company ID
    private val WEARABLE_ONLY_COMPANY_IDS = setOf(
        0x006B, // Polar
        0x0087, // Garmin
        0x009F, // Suunto
        0x0157, // Huami / Amazfit / Mi Band
    )

    private val BRAND_NAME_PATTERNS: List<Pair<List<String>, String>> = listOf(
        listOf("huawei", "华为") to "华为",
        listOf("honor", "荣耀") to "荣耀",
        listOf("xiaomi", "mi band", "miband", "mi watch", "mi smart", "redmi", "小米", "红米") to "小米",
        listOf("amazfit", "zepp", "huami", "华米") to "Amazfit",
        listOf("garmin", "forerunner", "fenix", "epix", "venu", "instinct", "vivoactive", "vivosmart", "vivofit", "vivomove", "佳明") to "Garmin",
        listOf("polar", "博能") to "Polar",
        listOf("wahoo", "tickr") to "Wahoo",
        listOf("coros", "高驰") to "COROS",
        listOf("suunto", "颂拓") to "Suunto",
        listOf("galaxy", "samsung", "三星") to "三星",
        listOf("apple", "watchos") to "Apple",
        listOf("pixel watch", "google") to "Google",
        listOf("oppo", "oneplus") to "OPPO",
        listOf("vivo", "iqoo") to "vivo",
        listOf("ticwatch", "mobvoi", "出门问问") to "TicWatch",
        listOf("fitbit") to "Fitbit",
        listOf("whoop") to "WHOOP",
        listOf("oura") to "Oura",
        listOf("coospo", "酷思博") to "Coospo",
        listOf("magene", "迈金") to "迈金",
        listOf("igpsport", "xoss", "geoid") to "运动心率",
    )

    private val HEART_RATE_STRAP_KEYWORDS = listOf(
        "polar h",
        "h10",
        "h9",
        "h7",
        "verity",
        "oh1",
        "tickr",
        "wahoo",
        "hrm-",
        "hrm ",
        "hrmpro",
        "coospo",
        "magene",
        "igpsport",
        "xoss",
        "geoid",
        "scosche",
        "myzone",
        "heart rate",
        "heartrate",
        "hr monitor",
        "心率带",
        "心率臂带",
        "心率监测",
        "心率传感器",
    )

    private val SMARTWATCH_KEYWORDS = listOf(
        "watch",
        "手表",
        "forerunner",
        "fenix",
        "epix",
        "venu",
        "vivoactive",
        "instinct",
        "enduro",
        "marq",
        "tactix",
        "amazfit",
        "zepp",
        "gtr",
        "gts",
        "t-rex",
        "coros",
        "pace 2",
        "pace 3",
        "pace pro",
        "apex 2",
        "vertix",
        "suunto",
        "ticwatch",
        "gt 2",
        "gt 3",
        "gt 4",
        "gt 5",
        "gt runner",
        "gt2",
        "gt3",
        "gt4",
        "gt5",
        "watch fit",
        "watch d",
        "watch s",
        "vantage",
        "grit x",
        "ignite",
        "pacer",
        "garmin",
    )

    private val FITNESS_BAND_KEYWORDS = listOf(
        "band",
        "手环",
        "miband",
        "galaxy fit",
        "fitbit",
        "whoop",
        "oura",
        "ringconn",
        "ultrahuman",
        "vivosmart",
        "vivofit",
        "vivomove",
        "charge 5",
        "charge 6",
        "inspire",
        "smart ring",
        "智能戒指",
    )

    private val NON_WEARABLE_AUDIO_KEYWORDS = listOf(
        "airpods",
        "freebuds",
        "encobuds",
        "galaxy buds",
        "redmi buds",
        "xiaomi buds",
        "earbuds",
        "earphones",
        "headphone",
        "headset",
        "speaker",
        "soundbar",
        "keyboard",
        "mouse",
        "pencil",
        "printer",
        "car audio",
        "carplay",
        "耳机",
        "音箱",
        "音响",
        "车载",
        "键盘",
        "鼠标",
    )

    fun classify(signals: BleRawDeviceSignals): BleDiscoveredDevice {
        val cleanScanName = cleanDisplayName(signals.scanRecordName)
        val cleanDeviceName = cleanDisplayName(signals.deviceName)
        val cleanAlias = cleanDisplayName(signals.deviceAlias)

        val resolvedRealName = when {
            cleanAlias != null && cleanDeviceName != null && cleanAlias != cleanDeviceName -> cleanAlias
            cleanScanName != null -> cleanScanName
            cleanDeviceName != null -> cleanDeviceName
            cleanAlias != null -> cleanAlias
            else -> null
        }

        val advertisesHr = UUID16_HEART_RATE_SERVICE in signals.serviceUuids16
        val brandHint = resolveBrandHint(resolvedRealName, signals.manufacturerCompanyIds)
        val category = classifyCategory(
            name = resolvedRealName,
            serviceUuids16 = signals.serviceUuids16,
            manufacturerCompanyIds = signals.manufacturerCompanyIds,
            appearance = signals.appearance,
            btMajorDeviceClass = signals.btMajorDeviceClass,
            btDeviceClass = signals.btDeviceClass,
        )

        val shortAddr = signals.address.trim().takeLast(5).uppercase(Locale.ROOT)
        val displayName = resolvedRealName ?: buildFallbackName(
            brandHint = brandHint,
            category = category,
            advertisesHr = advertisesHr,
            shortAddress = shortAddr,
        )

        return BleDiscoveredDevice(
            address = signals.address,
            name = displayName,
            rssi = signals.rssi,
            category = category,
            source = signals.source,
            brandHint = brandHint,
            advertisesHeartRate = advertisesHr,
            hasRealName = resolvedRealName != null,
            seenInCurrentScan = signals.seenInCurrentScan,
            isConnectable = signals.isConnectable,
        )
    }

    fun merge(existing: BleDiscoveredDevice?, incoming: BleDiscoveredDevice): BleDiscoveredDevice {
        if (existing == null) return incoming

        val mergedName: String
        val mergedHasRealName: Boolean
        when {
            incoming.hasRealName && !existing.hasRealName -> {
                mergedName = incoming.name
                mergedHasRealName = true
            }
            existing.hasRealName && !incoming.hasRealName -> {
                mergedName = existing.name
                mergedHasRealName = true
            }
            incoming.hasRealName && existing.hasRealName -> {
                // 若已有系统自定义名称（来自已配对/已连）且新名称仅是更短的广播缩写，保留更完整名称
                mergedName = if (
                    existing.source != BleDeviceSource.BLE_SCAN &&
                    incoming.source == BleDeviceSource.BLE_SCAN &&
                    existing.name.length > incoming.name.length
                ) {
                    existing.name
                } else {
                    incoming.name
                }
                mergedHasRealName = true
            }
            else -> {
                mergedName = if (categorySpecificity(incoming.category) >= categorySpecificity(existing.category)) {
                    incoming.name
                } else {
                    existing.name
                }
                mergedHasRealName = false
            }
        }

        val mergedSource = if (sourcePriority(existing.source) >= sourcePriority(incoming.source)) {
            existing.source
        } else {
            incoming.source
        }

        val mergedCategory = when {
            incoming.hasRealName && !existing.hasRealName && incoming.category != BleDeviceCategory.GENERIC_BLE ->
                incoming.category
            existing.hasRealName && !incoming.hasRealName && existing.category != BleDeviceCategory.GENERIC_BLE ->
                existing.category
            categorySpecificity(incoming.category) > categorySpecificity(existing.category) ->
                incoming.category
            else ->
                existing.category
        }

        val mergedRssi = when {
            incoming.rssi < 0 -> incoming.rssi
            existing.rssi < 0 -> existing.rssi
            else -> 0
        }

        val mergedAdvertisesHr = existing.advertisesHeartRate || incoming.advertisesHeartRate
        val mergedBrand = incoming.brandHint ?: existing.brandHint

        return existing.copy(
            name = mergedName,
            rssi = mergedRssi,
            category = mergedCategory,
            source = mergedSource,
            brandHint = mergedBrand,
            manufacturerName = incoming.manufacturerName ?: existing.manufacturerName,
            modelNumber = incoming.modelNumber ?: existing.modelNumber,
            batteryPercent = incoming.batteryPercent ?: existing.batteryPercent,
            advertisesHeartRate = mergedAdvertisesHr,
            hasRealName = mergedHasRealName,
            seenInCurrentScan = existing.seenInCurrentScan || incoming.seenInCurrentScan,
            isConnectable = if (incoming.seenInCurrentScan) incoming.isConnectable else existing.isConnectable,
        )
    }

    fun withGattMetadata(
        device: BleDiscoveredDevice,
        gattName: String? = null,
        manufacturerName: String? = null,
        modelNumber: String? = null,
        batteryPercent: Int? = null,
    ): BleDiscoveredDevice {
        val cleanName = cleanDisplayName(gattName)
        val cleanManufacturer = cleanDisplayName(manufacturerName)
        val cleanModel = cleanDisplayName(modelNumber)
        val validBattery = batteryPercent?.takeIf { it in 0..100 }

        val nextName = cleanName ?: device.name
        val nextHasRealName = device.hasRealName || cleanName != null
        val combinedProbe = listOfNotNull(nextName, cleanManufacturer, cleanModel).joinToString(" ")
        val nextBrand = device.brandHint ?: resolveBrandHint(combinedProbe, emptySet())
        val inferredCategory = classifyCategory(
            name = combinedProbe.takeIf { it.isNotBlank() },
            serviceUuids16 = if (device.advertisesHeartRate) setOf(UUID16_HEART_RATE_SERVICE) else emptySet(),
            manufacturerCompanyIds = emptySet(),
            appearance = null,
            btMajorDeviceClass = null,
            btDeviceClass = null,
        )
        val hasNewNameMetadata = cleanName != null || cleanManufacturer != null || cleanModel != null
        val nextCategory = when {
            inferredCategory != BleDeviceCategory.GENERIC_BLE && (!device.hasRealName || hasNewNameMetadata) &&
                categorySpecificity(inferredCategory) >= categorySpecificity(device.category) ->
                inferredCategory
            inferredCategory != BleDeviceCategory.GENERIC_BLE && !device.hasRealName ->
                inferredCategory
            categorySpecificity(inferredCategory) > categorySpecificity(device.category) ->
                inferredCategory
            else ->
                device.category
        }

        return device.copy(
            name = nextName,
            hasRealName = nextHasRealName,
            category = nextCategory,
            brandHint = nextBrand,
            manufacturerName = cleanManufacturer ?: device.manufacturerName,
            modelNumber = cleanModel ?: device.modelNumber,
            batteryPercent = validBattery ?: device.batteryPercent,
        )
    }

    /**
     * 过滤掉既无真实名称、又无任何穿戴/心率/品牌特征的随机匿名广播包，避免扫描列表被环境噪声淹没。
     */
    fun shouldKeepInDiscovery(device: BleDiscoveredDevice): Boolean {
        if (device.isWearableCandidate) return true
        if (device.hasRealName) return true
        if (device.source != BleDeviceSource.BLE_SCAN) return true
        if (device.brandHint != null && device.rssi in -85..-1) return true
        return false
    }

    fun sortAndFilter(
        devices: List<BleDiscoveredDevice>,
        showAllNearby: Boolean,
    ): List<BleDiscoveredDevice> {
        val filtered = if (showAllNearby) {
            devices
        } else {
            devices.filter { it.isWearableCandidate }
        }
        return filtered.sortedWith(DEVICE_COMPARATOR)
    }

    /**
     * 从原始 BLE 广播字节流 (LTV AD Structures) 解析 GAP Appearance (AD Type 0x19)。
     */
    fun parseGapAppearance(scanRecordBytes: ByteArray?): Int? {
        if (scanRecordBytes == null || scanRecordBytes.isEmpty()) return null
        var index = 0
        while (index < scanRecordBytes.size) {
            val length = scanRecordBytes[index].toInt() and 0xFF
            if (length == 0) break
            val nextIndex = index + 1 + length
            if (nextIndex > scanRecordBytes.size) break
            val adType = scanRecordBytes[index + 1].toInt() and 0xFF
            if (adType == 0x19 && length >= 3) {
                val low = scanRecordBytes[index + 2].toInt() and 0xFF
                val high = scanRecordBytes[index + 3].toInt() and 0xFF
                return (high shl 8) or low
            }
            index = nextIndex
        }
        return null
    }

    /**
     * 从标准 128-bit Bluetooth SIG UUID 提取 16-bit 短 UUID（如 0000180d-... -> 0x180D）。
     */
    fun extractStandardUuid16(uuid: UUID): Int? {
        if (uuid.leastSignificantBits != BASE_UUID.leastSignificantBits) return null
        if ((uuid.mostSignificantBits and BASE_UUID_16_BIT_MASK) != BASE_UUID.mostSignificantBits) return null
        val shortId = (uuid.mostSignificantBits ushr 32) and 0xFFFFL
        return shortId.toInt()
    }

    fun sanitizeGattText(bytes: ByteArray?): String? {
        if (bytes == null || bytes.isEmpty()) return null
        val end = bytes.indexOf(0.toByte()).let { if (it >= 0) it else bytes.size }
        if (end <= 0) return null
        val text = String(bytes, 0, end, Charsets.UTF_8)
        return cleanDisplayName(text)
    }

    fun parseBatteryPercent(bytes: ByteArray?): Int? {
        if (bytes == null || bytes.isEmpty()) return null
        val value = bytes[0].toInt() and 0xFF
        return value.takeIf { it in 0..100 }
    }

    private fun cleanDisplayName(raw: String?): String? {
        if (raw == null) return null
        val cleaned = raw
            .replace("\u0000", "")
            .filter { ch -> !ch.isISOControl() }
            .trim()
        return cleaned.takeIf { it.isNotEmpty() }
    }

    private fun resolveBrandHint(name: String?, manufacturerCompanyIds: Set<Int>): String? {
        val lower = name?.lowercase(Locale.ROOT)
        if (!lower.isNullOrBlank()) {
            for ((keywords, brand) in BRAND_NAME_PATTERNS) {
                if (keywords.any { lower.contains(it) }) {
                    return brand
                }
            }
        }
        for (companyId in manufacturerCompanyIds) {
            COMPANY_ID_BRANDS[companyId]?.let { return it }
        }
        return null
    }

    private fun classifyCategory(
        name: String?,
        serviceUuids16: Set<Int>,
        manufacturerCompanyIds: Set<Int>,
        appearance: Int?,
        btMajorDeviceClass: Int?,
        btDeviceClass: Int?,
    ): BleDeviceCategory {
        val lower = name?.lowercase(Locale.ROOT).orEmpty()

        // 1. 明确的蓝牙名称关键词优先（如 "HUAWEI WATCH Buds" 应识别为手表而非耳机）
        if (lower.isNotEmpty()) {
            if (HEART_RATE_STRAP_KEYWORDS.any { lower.contains(it) }) {
                return BleDeviceCategory.HEART_RATE_STRAP
            }
            if (SMARTWATCH_KEYWORDS.any { lower.contains(it) }) {
                return BleDeviceCategory.SMARTWATCH
            }
            if (FITNESS_BAND_KEYWORDS.any { lower.contains(it) }) {
                return BleDeviceCategory.FITNESS_BAND
            }
            if (NON_WEARABLE_AUDIO_KEYWORDS.any { lower.contains(it) }) {
                return BleDeviceCategory.GENERIC_BLE
            }
        }

        // 2. BLE GAP Appearance 标准分类
        if (appearance != null) {
            when (appearance) {
                in 0x00C0..0x00C2 -> return BleDeviceCategory.SMARTWATCH
                in 0x0340..0x0341 -> return BleDeviceCategory.HEART_RATE_STRAP
                in 0x0440..0x0443 -> return BleDeviceCategory.FITNESS_BAND
                in 0x0540..0x054F -> return BleDeviceCategory.WEARABLE_OTHER
            }
        }

        // 3. Bluetooth Classic/Dual Device Class（已配对/系统已连设备常见）
        if (btDeviceClass == BT_DEVICE_WEARABLE_WRIST_WATCH) {
            return BleDeviceCategory.SMARTWATCH
        }
        if (btDeviceClass == BT_DEVICE_HEALTH_PULSE_RATE) {
            return BleDeviceCategory.HEART_RATE_STRAP
        }
        if (btMajorDeviceClass == BT_MAJOR_WEARABLE) {
            return BleDeviceCategory.WEARABLE_OTHER
        }
        if (btMajorDeviceClass == BT_MAJOR_HEALTH) {
            return BleDeviceCategory.WEARABLE_OTHER
        }

        // 4. 标准心率 / 运动穿戴 BLE Service UUID
        if (UUID16_HEART_RATE_SERVICE in serviceUuids16) {
            return BleDeviceCategory.HEART_RATE_STRAP
        }
        if (UUID16_HUAMI_WEARABLE_A in serviceUuids16 ||
            UUID16_HUAMI_WEARABLE_B in serviceUuids16 ||
            UUID16_WEARABLE_SPORT in serviceUuids16
        ) {
            return BleDeviceCategory.FITNESS_BAND
        }
        if (UUID16_HUAWEI_WEARABLE in serviceUuids16) {
            return BleDeviceCategory.SMARTWATCH
        }
        if (serviceUuids16.any { it in WEARABLE_SERVICE_UUIDS }) {
            return BleDeviceCategory.WEARABLE_OTHER
        }

        // 5. 纯穿戴厂商 Company ID
        if (0x0157 in manufacturerCompanyIds) {
            return BleDeviceCategory.FITNESS_BAND
        }
        if (manufacturerCompanyIds.any { it in WEARABLE_ONLY_COMPANY_IDS }) {
            return BleDeviceCategory.WEARABLE_OTHER
        }

        return BleDeviceCategory.GENERIC_BLE
    }

    private fun buildFallbackName(
        brandHint: String?,
        category: BleDeviceCategory,
        advertisesHr: Boolean,
        shortAddress: String,
    ): String {
        val kindLabel = when {
            category != BleDeviceCategory.GENERIC_BLE -> category.displayLabel
            advertisesHr -> "心率设备"
            else -> "蓝牙设备"
        }
        return if (!brandHint.isNullOrBlank()) {
            "$brandHint $kindLabel ($shortAddress)"
        } else {
            "$kindLabel ($shortAddress)"
        }
    }

    private fun categorySpecificity(category: BleDeviceCategory): Int = when (category) {
        BleDeviceCategory.SMARTWATCH -> 4
        BleDeviceCategory.HEART_RATE_STRAP -> 4
        BleDeviceCategory.FITNESS_BAND -> 3
        BleDeviceCategory.WEARABLE_OTHER -> 2
        BleDeviceCategory.GENERIC_BLE -> 1
    }

    private fun categorySortRank(category: BleDeviceCategory): Int = when (category) {
        BleDeviceCategory.SMARTWATCH -> 5
        BleDeviceCategory.HEART_RATE_STRAP -> 5
        BleDeviceCategory.FITNESS_BAND -> 4
        BleDeviceCategory.WEARABLE_OTHER -> 3
        BleDeviceCategory.GENERIC_BLE -> 1
    }

    private fun sourcePriority(source: BleDeviceSource): Int = when (source) {
        BleDeviceSource.SYSTEM_CONNECTED -> 3
        BleDeviceSource.BONDED -> 2
        BleDeviceSource.BLE_SCAN -> 1
    }

    private val DEVICE_COMPARATOR = Comparator<BleDiscoveredDevice> { a, b ->
        // 1. 广播标准心率服务 0x180D 最优先
        val hrCmp = b.advertisesHeartRate.compareTo(a.advertisesHeartRate)
        if (hrCmp != 0) return@Comparator hrCmp

        // 2. 设备品类优先（手表/心率带 > 手环 > 其他穿戴 > 普通蓝牙）
        val catCmp = categorySortRank(b.category).compareTo(categorySortRank(a.category))
        if (catCmp != 0) return@Comparator catCmp

        // 3. 系统已连 > 已配对 > 普通扫描
        val srcCmp = sourcePriority(b.source).compareTo(sourcePriority(a.source))
        if (srcCmp != 0) return@Comparator srcCmp

        // 4. 有真实设备名称优先于匿名回退名
        val nameFlagCmp = b.hasRealName.compareTo(a.hasRealName)
        if (nameFlagCmp != 0) return@Comparator nameFlagCmp

        // 5. 信号更强优先（未测得 live RSSI 的已配对设备按 -75 dBm 参与排序）
        val rssiA = if (a.rssi < 0) a.rssi else -75
        val rssiB = if (b.rssi < 0) b.rssi else -75
        val rssiCmp = rssiB.compareTo(rssiA)
        if (rssiCmp != 0) return@Comparator rssiCmp

        // 6. 名称字典序稳定排序
        a.name.lowercase(Locale.ROOT).compareTo(b.name.lowercase(Locale.ROOT))
    }
}
