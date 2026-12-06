package app.shixu.feature.capture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptureMediaPolicyTest {
    @Test fun `native WAV only AI does not advertise phone M4A recording`() {
        val capabilities = app.shixu.core.network.generated.models.AICaptureCapabilitiesResponse(app.shixu.core.network.generated.models.AICaptureCapabilitiesResponse.ConfigSource.system_default, true, 3, 3145728, 60, 3145728,
            app.shixu.core.network.generated.models.AICaptureCapabilitiesResponse.Provider.openai_compat, listOf("audio/wav", "audio/mpeg"), true, true, true, true)
        org.junit.Assert.assertNull(capabilities.phoneAudioMime())
        assertEquals("audio/mp4", capabilities.copy(supportedAudioMimeTypes = listOf("audio/mp4")).phoneAudioMime())
    }
    @Test fun `large portrait and landscape images preserve ratio within 1280 pixels`() {
        assertEquals(1280 to 640, captureImageSize(4000, 2000))
        assertEquals(640 to 1280, captureImageSize(2000, 4000))
        assertEquals(600 to 400, captureImageSize(600, 400))
        assertTrue(captureImageSize(1, 20000).first >= 1)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `invalid image dimensions are rejected`() { captureImageSize(0, 12) }
}
