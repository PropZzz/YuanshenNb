package app.shixu.core.ble

/** A subscription acknowledgement can precede the first heart-rate packet. */
internal fun BleConnectionState.onHeartRateSubscriptionResult(
    device: BleDiscoveredDevice,
    succeeded: Boolean,
): BleConnectionState {
    // The first packet can arrive before the descriptor-write callback. Preserve its data.
    if (this !is BleConnectionState.Connecting && this !is BleConnectionState.Connected) return this
    return if (succeeded) {
        BleConnectionState.Streaming(
            device = device,
            hrBpm = null,
            latestRmssdMs = null,
            validRrCount = 0,
            rejectedRrCount = 0,
            uploadedWindowsCount = 0,
            lastPacketAtEpochMs = null,
        )
    } else {
        BleConnectionState.Connected(device, "已连接手表，但启用心率通知失败；请重新连接后重试")
    }
}
