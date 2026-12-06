package app.shixu.core.network.generated.apis

import app.shixu.core.network.generated.infrastructure.CollectionFormats.*
import retrofit2.http.*
import retrofit2.Response
import okhttp3.RequestBody
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

import app.shixu.core.network.generated.models.FocusSessionDTO
import app.shixu.core.network.generated.models.FocusSessionListResponse
import app.shixu.core.network.generated.models.ProblemDetail
import app.shixu.core.network.generated.models.RecordFocusSessionRequest
import app.shixu.core.network.generated.models.UpdateUserPreferencesRequest
import app.shixu.core.network.generated.models.UserPreferencesDTO

interface FocusApi {
    /**
     * GET api/v1/auth/preferences
     * Get cloud workbench preferences, or safe unsaved defaults
     *
     * Responses:
     *  - 200: OK
     *  - 401: Unauthorized
     *  - 422: Unprocessable Entity
     *  - 500: Internal Server Error
     *
     * @return [UserPreferencesDTO]
     */
    @GET("api/v1/auth/preferences")
    suspend fun getUserPreferences(): Response<UserPreferencesDTO>

    /**
     * GET api/v1/focus/sessions
     * List current user&#39;s measured focus segments by startedAt, newest first
     *
     * Responses:
     *  - 200: OK
     *  - 401: Unauthorized
     *  - 422: Unprocessable Entity
     *  - 500: Internal Server Error
     *
     * @param from Inclusive startedAt lower bound (optional)
     * @param to Exclusive startedAt upper bound; must be later than from when both are supplied (optional)
     * @param limit  (optional, default to 100L)
     * @return [FocusSessionListResponse]
     */
    @GET("api/v1/focus/sessions")
    suspend fun listFocusSessions(@Query("from") from: java.time.OffsetDateTime? = null, @Query("to") to: java.time.OffsetDateTime? = null, @Query("limit") limit: kotlin.Long? = 100L): Response<FocusSessionListResponse>

    /**
     * POST api/v1/focus/sessions
     * Record a measured focus segment with optional user-scoped idempotency
     *
     * Responses:
     *  - 201: Created
     *  - 401: Unauthorized
     *  - 409: Conflict
     *  - 422: Unprocessable Entity
     *  - 500: Internal Server Error
     *
     * @param recordFocusSessionRequest
     * @param idempotencyKey Optional user-scoped retry key; identical payload returns the original record with 201, different payload returns 409 (optional)
     * @return [FocusSessionDTO]
     */
    @POST("api/v1/focus/sessions")
    suspend fun recordFocusSession(@Body recordFocusSessionRequest: RecordFocusSessionRequest, @Header("Idempotency-Key") idempotencyKey: kotlin.String? = null): Response<FocusSessionDTO>

    /**
     * PUT api/v1/auth/preferences
     * Replace all current user&#39;s cloud workbench preferences
     *
     * Responses:
     *  - 200: OK
     *  - 401: Unauthorized
     *  - 422: Unprocessable Entity
     *  - 500: Internal Server Error
     *
     * @param updateUserPreferencesRequest
     * @return [UserPreferencesDTO]
     */
    @PUT("api/v1/auth/preferences")
    suspend fun updateUserPreferences(@Body updateUserPreferencesRequest: UpdateUserPreferencesRequest): Response<UserPreferencesDTO>

}
