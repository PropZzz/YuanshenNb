package app.shixu.core.network.generated.apis

import app.shixu.core.network.generated.infrastructure.CollectionFormats.*
import retrofit2.http.*
import retrofit2.Response
import okhttp3.RequestBody
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

import app.shixu.core.network.generated.models.CreateGoalRequest
import app.shixu.core.network.generated.models.CreateMicrotaskRequest
import app.shixu.core.network.generated.models.CreateMicrotasksBatchRequest
import app.shixu.core.network.generated.models.CreateMoodEntryRequest
import app.shixu.core.network.generated.models.GoalDTO
import app.shixu.core.network.generated.models.GoalDecomposeCommitRequest
import app.shixu.core.network.generated.models.GoalDecomposeCommitResponse
import app.shixu.core.network.generated.models.GoalDecomposePreviewRequest
import app.shixu.core.network.generated.models.GoalDecomposePreviewResponse
import app.shixu.core.network.generated.models.GoalListResponse
import app.shixu.core.network.generated.models.MicrotaskDTO
import app.shixu.core.network.generated.models.MicrotaskListResponse
import app.shixu.core.network.generated.models.MoodEntryDTO
import app.shixu.core.network.generated.models.MoodEntryListResponse
import app.shixu.core.network.generated.models.ProblemDetail
import app.shixu.core.network.generated.models.UpdateGoalRequest
import app.shixu.core.network.generated.models.UpdateMicrotaskRequest

interface PlanningApi {
    /**
     * POST api/v1/goals/{id}/decompose/commit
     * 单事务确认目标拆解并联动更新步骤、微任务与智能日历
     *
     * Responses:
     *  - 201: Created
     *  - 401: Unauthorized
     *  - 404: Not Found
     *  - 409: Conflict
     *  - 422: Unprocessable Entity
     *  - 500: Internal Server Error
     *
     * @param id
     * @param goalDecomposeCommitRequest
     * @param idempotencyKey  (optional)
     * @return [GoalDecomposeCommitResponse]
     */
    @POST("api/v1/goals/{id}/decompose/commit")
    suspend fun commitGoalDecomposition(@Path("id") id: java.util.UUID, @Body goalDecomposeCommitRequest: GoalDecomposeCommitRequest, @Header("Idempotency-Key") idempotencyKey: kotlin.String? = null): Response<GoalDecomposeCommitResponse>

    /**
     * POST api/v1/goals
     * 创建个人目标
     *
     * Responses:
     *  - 201: Created
     *  - 401: Unauthorized
     *  - 404: Not Found
     *  - 422: Unprocessable Entity
     *  - 500: Internal Server Error
     *
     * @param createGoalRequest
     * @return [GoalDTO]
     */
    @POST("api/v1/goals")
    suspend fun createGoal(@Body createGoalRequest: CreateGoalRequest): Response<GoalDTO>

    /**
     * POST api/v1/microtasks
     * 创建个人微任务
     *
     * Responses:
     *  - 201: Created
     *  - 401: Unauthorized
     *  - 404: Not Found
     *  - 422: Unprocessable Entity
     *  - 500: Internal Server Error
     *
     * @param createMicrotaskRequest
     * @return [MicrotaskDTO]
     */
    @POST("api/v1/microtasks")
    suspend fun createMicrotask(@Body createMicrotaskRequest: CreateMicrotaskRequest): Response<MicrotaskDTO>

    /**
     * POST api/v1/microtasks/batch
     * 单事务批量创建微任务
     *
     * Responses:
     *  - 201: Created
     *  - 401: Unauthorized
     *  - 404: Not Found
     *  - 422: Unprocessable Entity
     *  - 500: Internal Server Error
     *
     * @param createMicrotasksBatchRequest
     * @return [MicrotaskListResponse]
     */
    @POST("api/v1/microtasks/batch")
    suspend fun createMicrotasksBatch(@Body createMicrotasksBatchRequest: CreateMicrotasksBatchRequest): Response<MicrotaskListResponse>

    /**
     * POST api/v1/mood/entries
     * 记录心境；不影响生理精力计算
     *
     * Responses:
     *  - 201: Created
     *  - 401: Unauthorized
     *  - 404: Not Found
     *  - 422: Unprocessable Entity
     *  - 500: Internal Server Error
     *
     * @param createMoodEntryRequest
     * @return [MoodEntryDTO]
     */
    @POST("api/v1/mood/entries")
    suspend fun createMoodEntry(@Body createMoodEntryRequest: CreateMoodEntryRequest): Response<MoodEntryDTO>

    /**
     * DELETE api/v1/goals/{id}
     * 删除目标并保留其微任务
     *
     * Responses:
     *  - 204: No Content
     *  - 401: Unauthorized
     *  - 404: Not Found
     *  - 422: Unprocessable Entity
     *  - 500: Internal Server Error
     *
     * @param id
     * @return [Unit]
     */
    @DELETE("api/v1/goals/{id}")
    suspend fun deleteGoal(@Path("id") id: java.util.UUID): Response<Unit>

    /**
     * DELETE api/v1/microtasks/{id}
     * 删除个人微任务
     *
     * Responses:
     *  - 204: No Content
     *  - 401: Unauthorized
     *  - 404: Not Found
     *  - 422: Unprocessable Entity
     *  - 500: Internal Server Error
     *
     * @param id
     * @return [Unit]
     */
    @DELETE("api/v1/microtasks/{id}")
    suspend fun deleteMicrotask(@Path("id") id: java.util.UUID): Response<Unit>

    /**
     * DELETE api/v1/mood/entries/{id}
     * 删除个人心境记录
     *
     * Responses:
     *  - 204: No Content
     *  - 401: Unauthorized
     *  - 404: Not Found
     *  - 422: Unprocessable Entity
     *  - 500: Internal Server Error
     *
     * @param id
     * @return [Unit]
     */
    @DELETE("api/v1/mood/entries/{id}")
    suspend fun deleteMoodEntry(@Path("id") id: java.util.UUID): Response<Unit>

    /**
     * GET api/v1/goals
     * 查询当前用户目标
     *
     * Responses:
     *  - 200: OK
     *  - 401: Unauthorized
     *  - 404: Not Found
     *  - 422: Unprocessable Entity
     *  - 500: Internal Server Error
     *
     * @return [GoalListResponse]
     */
    @GET("api/v1/goals")
    suspend fun listGoals(): Response<GoalListResponse>

    /**
     * GET api/v1/microtasks
     * 查询当前用户微任务
     *
     * Responses:
     *  - 200: OK
     *  - 401: Unauthorized
     *  - 404: Not Found
     *  - 422: Unprocessable Entity
     *  - 500: Internal Server Error
     *
     * @param includeArchived  (optional, default to true)
     * @return [MicrotaskListResponse]
     */
    @GET("api/v1/microtasks")
    suspend fun listMicrotasks(@Query("includeArchived") includeArchived: kotlin.Boolean? = true): Response<MicrotaskListResponse>

    /**
     * GET api/v1/mood/entries
     * 按记录时间倒序查询心境日记
     *
     * Responses:
     *  - 200: OK
     *  - 401: Unauthorized
     *  - 404: Not Found
     *  - 422: Unprocessable Entity
     *  - 500: Internal Server Error
     *
     * @param from  (optional)
     * @param to  (optional)
     * @param limit  (optional, default to 100L)
     * @param cursor 上一页响应的 nextCursor；分页时保留相同 from、to 与 limit (optional)
     * @return [MoodEntryListResponse]
     */
    @GET("api/v1/mood/entries")
    suspend fun listMoodEntries(@Query("from") from: java.time.OffsetDateTime? = null, @Query("to") to: java.time.OffsetDateTime? = null, @Query("limit") limit: kotlin.Long? = 100L, @Query("cursor") cursor: kotlin.String? = null): Response<MoodEntryListResponse>

    /**
     * POST api/v1/goals/{id}/decompose/preview
     * 结合大模型与精力曲线智能拆解目标并自动预排期（不写库）
     *
     * Responses:
     *  - 200: OK
     *  - 401: Unauthorized
     *  - 404: Not Found
     *  - 422: Unprocessable Entity
     *  - 500: Internal Server Error
     *
     * @param id
     * @param goalDecomposePreviewRequest
     * @return [GoalDecomposePreviewResponse]
     */
    @POST("api/v1/goals/{id}/decompose/preview")
    suspend fun previewGoalDecomposition(@Path("id") id: java.util.UUID, @Body goalDecomposePreviewRequest: GoalDecomposePreviewRequest): Response<GoalDecomposePreviewResponse>

    /**
     * PATCH api/v1/goals/{id}
     * 更新个人目标
     *
     * Responses:
     *  - 200: OK
     *  - 401: Unauthorized
     *  - 404: Not Found
     *  - 422: Unprocessable Entity
     *  - 500: Internal Server Error
     *
     * @param id
     * @param updateGoalRequest
     * @return [GoalDTO]
     */
    @PATCH("api/v1/goals/{id}")
    suspend fun updateGoal(@Path("id") id: java.util.UUID, @Body updateGoalRequest: UpdateGoalRequest): Response<GoalDTO>

    /**
     * PATCH api/v1/microtasks/{id}
     * 更新个人微任务
     *
     * Responses:
     *  - 200: OK
     *  - 401: Unauthorized
     *  - 404: Not Found
     *  - 422: Unprocessable Entity
     *  - 500: Internal Server Error
     *
     * @param id
     * @param updateMicrotaskRequest
     * @return [MicrotaskDTO]
     */
    @PATCH("api/v1/microtasks/{id}")
    suspend fun updateMicrotask(@Path("id") id: java.util.UUID, @Body updateMicrotaskRequest: UpdateMicrotaskRequest): Response<MicrotaskDTO>

}
