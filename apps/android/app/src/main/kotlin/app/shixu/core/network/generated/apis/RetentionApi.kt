package app.shixu.core.network.generated.apis

import app.shixu.core.network.generated.infrastructure.CollectionFormats.*
import retrofit2.http.*
import retrofit2.Response
import okhttp3.RequestBody
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

import app.shixu.core.network.generated.models.ProblemDetail
import app.shixu.core.network.generated.models.PurgeRetentionRequest
import app.shixu.core.network.generated.models.PurgeRetentionResult
import app.shixu.core.network.generated.models.RetentionPolicyDTO
import app.shixu.core.network.generated.models.UpdateRetentionRequest

interface RetentionApi {
    /**
     * GET api/v1/retention
     * 查询生理数据保留策略与待清理规模
     *
     * Responses:
     *  - 200: OK
     *  - 401: Unauthorized
     *  - 422: Unprocessable Entity
     *  - 500: Internal Server Error
     *
     * @return [RetentionPolicyDTO]
     */
    @GET("api/v1/retention")
    suspend fun getRetention(): Response<RetentionPolicyDTO>

    /**
     * POST api/v1/retention/purge
     * 立即清理超期的原始生理样本
     *
     * Responses:
     *  - 200: OK
     *  - 401: Unauthorized
     *  - 422: Unprocessable Entity
     *  - 500: Internal Server Error
     *
     * @param purgeRetentionRequest
     * @return [PurgeRetentionResult]
     */
    @POST("api/v1/retention/purge")
    suspend fun purgeRetention(@Body purgeRetentionRequest: PurgeRetentionRequest): Response<PurgeRetentionResult>

    /**
     * PUT api/v1/retention
     * 设置生理数据保留期限
     *
     * Responses:
     *  - 200: OK
     *  - 401: Unauthorized
     *  - 422: Unprocessable Entity
     *  - 500: Internal Server Error
     *
     * @param updateRetentionRequest
     * @return [RetentionPolicyDTO]
     */
    @PUT("api/v1/retention")
    suspend fun updateRetention(@Body updateRetentionRequest: UpdateRetentionRequest): Response<RetentionPolicyDTO>

}
