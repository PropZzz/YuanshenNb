package app.shixu.core.network.generated.apis

import app.shixu.core.network.generated.infrastructure.CollectionFormats.*
import retrofit2.http.*
import retrofit2.Response
import okhttp3.RequestBody
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

import app.shixu.core.network.generated.models.ProblemDetail
import app.shixu.core.network.generated.models.ReviewSummaryResponse

interface ReviewApi {
    /**
     * GET api/v1/review/summary
     * 按用户本地日期汇总最多 62 天的日程、已存精力、全量救援审计与真实穿戴同步诊断
     * 
     * Responses:
     *  - 200: OK
     *  - 401: Unauthorized
     *  - 422: Unprocessable Entity
     *  - 500: Internal Server Error
     *
     * @param from 用户本地起始日期 YYYY-MM-DD；闭区间最多 62 个自然日
     * @param to 用户本地结束日期 YYYY-MM-DD（含当日），不得早于 from
     * @return [ReviewSummaryResponse]
     */
    @GET("api/v1/review/summary")
    suspend fun getReviewSummary(@Query("from") from: java.time.LocalDate, @Query("to") to: java.time.LocalDate): Response<ReviewSummaryResponse>

}
