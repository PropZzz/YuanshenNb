package app.shixu.core.ble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class BleConnectionTransitionsTest {
    private val device = BleDiscoveredDevice("AA:BB:CC:DD:69:3C", "OPPO Watch 4 Pro 693C", 0)

    @Test
    fun subscriptionAcknowledgementLeavesConnectingWithoutWaitingForFirstPacket() {
        val result = BleConnectionState.Connecting(device).onHeartRateSubscriptionResult(device, true)
        assertTrue(result is BleConnectionState.Streaming)
        result as BleConnectionState.Streaming
        assertEquals(device, result.device)
        assertNull(result.hrBpm)
        assertNull(result.lastPacketAtEpochMs)
        assertEquals(0, result.uploadedWindowsCount)
    }

    @Test
    fun subscriptionFailureStillReportsEstablishedLink() {
        val result = BleConnectionState.Connecting(device).onHeartRateSubscriptionResult(device, false)
        assertTrue(result is BleConnectionState.Connected)
        assertTrue((result as BleConnectionState.Connected).note!!.contains("启用心率通知失败"))
    }

    @Test
    fun acknowledgementAfterFirstPacketKeepsMeasurementsAndUploadCounters() {
        val streaming = BleConnectionState.Streaming(device, 72, 44.0, 8, 1, 3, 1234L)
        assertSame(streaming, streaming.onHeartRateSubscriptionResult(device, true))
    }

    @Test
    fun connectedSubscriptionDoesNotInventHeartRateOrUploadSuccess() {
        val result = BleConnectionState.Connected(device).onHeartRateSubscriptionResult(device, true)
        assertTrue(result is BleConnectionState.Streaming)
        assertNull((result as BleConnectionState.Streaming).hrBpm)
        assertEquals(0, result.uploadedWindowsCount)
    }

    @Test
    fun lateAcknowledgementDoesNotReviveDisconnectedState() {
        val disconnected = BleConnectionState.Disconnected("已断开")
        assertSame(disconnected, disconnected.onHeartRateSubscriptionResult(device, true))
    }
}
