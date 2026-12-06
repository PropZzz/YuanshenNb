package app.shixu.feature.capture

import app.shixu.core.network.ApiResult
import app.shixu.core.network.generated.apis.ScheduleApi
import app.shixu.core.network.generated.models.*
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import retrofit2.Response
import java.lang.reflect.Proxy
import java.time.OffsetDateTime
import java.time.ZoneId

class QuickCaptureRepositoryTest {
    @Test fun `parse uses generated ScheduleApi and never creates until explicitly confirmed`() = runTest {
        var parsed: AICaptureParseRequest? = null
        var created: CreateScheduleItemRequest? = null
        val api = Proxy.newProxyInstance(ScheduleApi::class.java.classLoader, arrayOf(ScheduleApi::class.java)) { _, method, args ->
            when (method.name) {
                "getCaptureCapabilities" -> Response.success(AICaptureCapabilitiesResponse(AICaptureCapabilitiesResponse.ConfigSource.none, false, 3, 3145728, 60, 3145728, AICaptureCapabilitiesResponse.Provider.disabled, emptyList(), false, false, false, false))
                "parseCapture" -> { parsed = args[0] as AICaptureParseRequest; Response.success(AICaptureParseResponse(listOf(draft()), "转写", emptyList())) }
                else -> error("Unexpected API operation ${method.name}")
            }
        } as ScheduleApi
        val repository = QuickCaptureRepository(api, flowOf(CaptureSession("owner:1", ZoneId.of("UTC")))) { request ->
            created = request
            ApiResult.Success(Unit)
        }
        assertFalse((repository.capabilities() as ApiResult.Success).data.enabled)
        val request = AICaptureParseRequest(OffsetDateTime.parse("2026-12-06T10:00Z"), "UTC", previousDrafts = listOf(draft()), text = "改到明天")
        assertTrue(repository.parse(request) is ApiResult.Success)
        assertEquals(request, parsed)
        assertNull(created)
        val confirmed = CaptureCard(draft()).createRequest()
        assertTrue(repository.create(confirmed) is ApiResult.Success)
        assertEquals(confirmed, created)
    }
}
