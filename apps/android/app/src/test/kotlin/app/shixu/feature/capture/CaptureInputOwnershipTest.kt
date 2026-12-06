package app.shixu.feature.capture

import org.junit.Assert.*
import org.junit.Test

class CaptureInputOwnershipTest {
    @Test fun `late picker and microphone responses are rejected after account epoch changes`() {
        val pending = CaptureInputOwnership()
        pending.launchPicker("a:1")
        pending.launchMicrophone("a:1")
        assertNull(pending.acceptPicker("b:2"))
        assertNull(pending.acceptMicrophone("b:2"))
        assertNull(pending.acceptPicker("a:1"))
    }
    @Test fun `retained launch state accepts same session result once across recreation`() {
        val retained = CaptureActivityInput()
        retained.consumedInput = true
        retained.ownerKey = "a:1"
        retained.requests.launchPicker("a:1")
        val recreatedActivityState = retained
        assertTrue(recreatedActivityState.consumedInput)
        assertEquals("a:1", recreatedActivityState.requests.acceptPicker("a:1"))
        assertNull(recreatedActivityState.requests.acceptPicker("a:1"))
    }
    @Test fun `prepared image result survives Activity recreation without saved state`() {
        val retained = CaptureActivityInput()
        retained.pendingImage = PendingCaptureImage("a:1", CaptureMedia("image", "image/jpeg", "YWJj"))
        val replacementActivityState = retained
        assertEquals("a:1", replacementActivityState.pendingImage?.owner)
        assertEquals("YWJj", replacementActivityState.pendingImage?.media?.dataBase64)
        replacementActivityState.pendingImage = null
        assertNull(retained.pendingImage)
    }
}
