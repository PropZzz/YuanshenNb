package app.shixu.core.network.generated.apis

import app.shixu.core.network.generated.infrastructure.CollectionFormats.*
import retrofit2.http.*
import retrofit2.Response
import okhttp3.RequestBody
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

import app.shixu.core.network.generated.models.AIProviderConfigDTO
import app.shixu.core.network.generated.models.AIProviderConfigRequest
import app.shixu.core.network.generated.models.AIProviderListResponse
import app.shixu.core.network.generated.models.AIProviderTestRequest
import app.shixu.core.network.generated.models.AIProviderTestResponse
import app.shixu.core.network.generated.models.AssistantActionProposal
import app.shixu.core.network.generated.models.AssistantCreateSessionRequest
import app.shixu.core.network.generated.models.AssistantMessageListResponse
import app.shixu.core.network.generated.models.AssistantPreferencesDTO
import app.shixu.core.network.generated.models.AssistantPreferencesRequest
import app.shixu.core.network.generated.models.AssistantRenameSessionRequest
import app.shixu.core.network.generated.models.AssistantSendMessageRequest
import app.shixu.core.network.generated.models.AssistantSendMessageResponse
import app.shixu.core.network.generated.models.AssistantSessionDTO
import app.shixu.core.network.generated.models.AssistantSessionListResponse
import app.shixu.core.network.generated.models.AssistantStreamEvent
import app.shixu.core.network.generated.models.AssistantUpdateProposalRequest
import app.shixu.core.network.generated.models.ProblemDetail

interface AssistantApi {
    /**
     * POST api/v1/assistant/providers/{id}/activate
     * 启用个人 AI 配置
     *
     * Responses:
     *  - 204: No Content
     *  - 401: Unauthorized
     *  - 404: Not Found
     *  - 409: Conflict
     *  - 422: Unprocessable Entity
     *  - 429: Too Many Requests
     *  - 500: Internal Server Error
     *  - 502: Bad Gateway
     *  - 503: Service Unavailable
     *  - 504: Gateway Timeout
     *
     * @param id
     * @return [Unit]
     */
    @POST("api/v1/assistant/providers/{id}/activate")
    suspend fun activateAIProvider(@Path("id") id: kotlin.String): Response<Unit>

    /**
     * POST api/v1/assistant/providers
     * 创建加密 AI 配置
     *
     * Responses:
     *  - 200: OK
     *  - 401: Unauthorized
     *  - 404: Not Found
     *  - 409: Conflict
     *  - 422: Unprocessable Entity
     *  - 429: Too Many Requests
     *  - 500: Internal Server Error
     *  - 502: Bad Gateway
     *  - 503: Service Unavailable
     *  - 504: Gateway Timeout
     *
     * @param aiProviderConfigRequest
     * @return [AIProviderConfigDTO]
     */
    @POST("api/v1/assistant/providers")
    suspend fun createAIProvider(@Body aiProviderConfigRequest: AIProviderConfigRequest): Response<AIProviderConfigDTO>

    /**
     * POST api/v1/assistant/sessions
     * 创建对话
     *
     * Responses:
     *  - 200: OK
     *  - 401: Unauthorized
     *  - 404: Not Found
     *  - 409: Conflict
     *  - 422: Unprocessable Entity
     *  - 429: Too Many Requests
     *  - 500: Internal Server Error
     *  - 502: Bad Gateway
     *  - 503: Service Unavailable
     *  - 504: Gateway Timeout
     *
     * @param assistantCreateSessionRequest  (optional)
     * @return [AssistantSessionDTO]
     */
    @POST("api/v1/assistant/sessions")
    suspend fun createAssistantSession(@Body assistantCreateSessionRequest: AssistantCreateSessionRequest? = null): Response<AssistantSessionDTO>

    /**
     * DELETE api/v1/assistant/providers/{id}
     * 删除个人 AI 配置
     *
     * Responses:
     *  - 204: No Content
     *  - 401: Unauthorized
     *  - 404: Not Found
     *  - 409: Conflict
     *  - 422: Unprocessable Entity
     *  - 429: Too Many Requests
     *  - 500: Internal Server Error
     *  - 502: Bad Gateway
     *  - 503: Service Unavailable
     *  - 504: Gateway Timeout
     *
     * @param id
     * @return [Unit]
     */
    @DELETE("api/v1/assistant/providers/{id}")
    suspend fun deleteAIProvider(@Path("id") id: kotlin.String): Response<Unit>

    /**
     * DELETE api/v1/assistant/sessions/{id}
     * 删除个人对话与历史
     *
     * Responses:
     *  - 204: No Content
     *  - 401: Unauthorized
     *  - 404: Not Found
     *  - 409: Conflict
     *  - 422: Unprocessable Entity
     *  - 429: Too Many Requests
     *  - 500: Internal Server Error
     *  - 502: Bad Gateway
     *  - 503: Service Unavailable
     *  - 504: Gateway Timeout
     *
     * @param id
     * @return [Unit]
     */
    @DELETE("api/v1/assistant/sessions/{id}")
    suspend fun deleteAssistantSession(@Path("id") id: kotlin.String): Response<Unit>

    /**
     * GET api/v1/assistant/preferences
     * 读取个人排程习惯与语音偏好
     *
     * Responses:
     *  - 200: OK
     *  - 401: Unauthorized
     *  - 404: Not Found
     *  - 409: Conflict
     *  - 422: Unprocessable Entity
     *  - 429: Too Many Requests
     *  - 500: Internal Server Error
     *  - 502: Bad Gateway
     *  - 503: Service Unavailable
     *  - 504: Gateway Timeout
     *
     * @return [AssistantPreferencesDTO]
     */
    @GET("api/v1/assistant/preferences")
    suspend fun getAssistantPreferences(): Response<AssistantPreferencesDTO>

    /**
     * GET api/v1/assistant/providers
     * 列出脱敏 AI 配置
     *
     * Responses:
     *  - 200: OK
     *  - 401: Unauthorized
     *  - 404: Not Found
     *  - 409: Conflict
     *  - 422: Unprocessable Entity
     *  - 429: Too Many Requests
     *  - 500: Internal Server Error
     *  - 502: Bad Gateway
     *  - 503: Service Unavailable
     *  - 504: Gateway Timeout
     *
     * @return [AIProviderListResponse]
     */
    @GET("api/v1/assistant/providers")
    suspend fun listAIProviders(): Response<AIProviderListResponse>

    /**
     * GET api/v1/assistant/sessions/{id}/messages
     * 获取对话历史与提案状态
     *
     * Responses:
     *  - 200: OK
     *  - 401: Unauthorized
     *  - 404: Not Found
     *  - 409: Conflict
     *  - 422: Unprocessable Entity
     *  - 429: Too Many Requests
     *  - 500: Internal Server Error
     *  - 502: Bad Gateway
     *  - 503: Service Unavailable
     *  - 504: Gateway Timeout
     *
     * @param id
     * @return [AssistantMessageListResponse]
     */
    @GET("api/v1/assistant/sessions/{id}/messages")
    suspend fun listAssistantMessages(@Path("id") id: kotlin.String): Response<AssistantMessageListResponse>

    /**
     * GET api/v1/assistant/sessions
     * 列出个人对话
     *
     * Responses:
     *  - 200: OK
     *  - 401: Unauthorized
     *  - 404: Not Found
     *  - 409: Conflict
     *  - 422: Unprocessable Entity
     *  - 429: Too Many Requests
     *  - 500: Internal Server Error
     *  - 502: Bad Gateway
     *  - 503: Service Unavailable
     *  - 504: Gateway Timeout
     *
     * @return [AssistantSessionListResponse]
     */
    @GET("api/v1/assistant/sessions")
    suspend fun listAssistantSessions(): Response<AssistantSessionListResponse>

    /**
     * PATCH api/v1/assistant/sessions/{id}
     * 重命名个人对话
     *
     * Responses:
     *  - 200: OK
     *  - 401: Unauthorized
     *  - 404: Not Found
     *  - 409: Conflict
     *  - 422: Unprocessable Entity
     *  - 429: Too Many Requests
     *  - 500: Internal Server Error
     *  - 502: Bad Gateway
     *  - 503: Service Unavailable
     *  - 504: Gateway Timeout
     *
     * @param id
     * @param assistantRenameSessionRequest
     * @return [AssistantSessionDTO]
     */
    @PATCH("api/v1/assistant/sessions/{id}")
    suspend fun renameAssistantSession(@Path("id") id: kotlin.String, @Body assistantRenameSessionRequest: AssistantRenameSessionRequest): Response<AssistantSessionDTO>

    /**
     * POST api/v1/assistant/sessions/{id}/messages
     * 发送多模态消息，工具只读并生成待确认提案
     *
     * Responses:
     *  - 200: OK
     *  - 401: Unauthorized
     *  - 404: Not Found
     *  - 409: Conflict
     *  - 413: Request Entity Too Large
     *  - 422: Unprocessable Entity
     *  - 429: Too Many Requests
     *  - 500: Internal Server Error
     *  - 502: Bad Gateway
     *  - 503: Service Unavailable
     *  - 504: Gateway Timeout
     *
     * @param id
     * @param assistantSendMessageRequest
     * @return [AssistantSendMessageResponse]
     */
    @POST("api/v1/assistant/sessions/{id}/messages")
    suspend fun sendAssistantMessage(@Path("id") id: kotlin.String, @Body assistantSendMessageRequest: AssistantSendMessageRequest): Response<AssistantSendMessageResponse>

    /**
     * POST api/v1/assistant/sessions/{id}/messages/stream
     * 实时输出只读工具进度与待确认调度提案
     *
     * Responses:
     *  - 200: SSE frames: event: type followed by data: the full AssistantStreamEvent JSON envelope
     *
     * @param id
     * @param assistantSendMessageRequest
     * @return [AssistantStreamEvent]
     */
    @POST("api/v1/assistant/sessions/{id}/messages/stream")
    suspend fun streamAssistantMessage(@Path("id") id: java.util.UUID, @Body assistantSendMessageRequest: AssistantSendMessageRequest): Response<AssistantStreamEvent>

    /**
     * POST api/v1/assistant/providers/test
     * 真实测试 AI 连通性
     *
     * Responses:
     *  - 200: OK
     *  - 401: Unauthorized
     *  - 404: Not Found
     *  - 409: Conflict
     *  - 422: Unprocessable Entity
     *  - 429: Too Many Requests
     *  - 500: Internal Server Error
     *  - 502: Bad Gateway
     *  - 503: Service Unavailable
     *  - 504: Gateway Timeout
     *
     * @param aiProviderTestRequest
     * @return [AIProviderTestResponse]
     */
    @POST("api/v1/assistant/providers/test")
    suspend fun testAIProvider(@Body aiProviderTestRequest: AIProviderTestRequest): Response<AIProviderTestResponse>

    /**
     * PATCH api/v1/assistant/providers/{id}
     * 编辑 AI 配置，留空密钥保持原值
     *
     * Responses:
     *  - 200: OK
     *  - 401: Unauthorized
     *  - 404: Not Found
     *  - 409: Conflict
     *  - 422: Unprocessable Entity
     *  - 429: Too Many Requests
     *  - 500: Internal Server Error
     *  - 502: Bad Gateway
     *  - 503: Service Unavailable
     *  - 504: Gateway Timeout
     *
     * @param id
     * @param aiProviderConfigRequest
     * @return [AIProviderConfigDTO]
     */
    @PATCH("api/v1/assistant/providers/{id}")
    suspend fun updateAIProvider(@Path("id") id: kotlin.String, @Body aiProviderConfigRequest: AIProviderConfigRequest): Response<AIProviderConfigDTO>

    /**
     * PUT api/v1/assistant/preferences
     * 保存个人排程习惯与语音偏好
     *
     * Responses:
     *  - 200: OK
     *  - 401: Unauthorized
     *  - 404: Not Found
     *  - 409: Conflict
     *  - 422: Unprocessable Entity
     *  - 429: Too Many Requests
     *  - 500: Internal Server Error
     *  - 502: Bad Gateway
     *  - 503: Service Unavailable
     *  - 504: Gateway Timeout
     *
     * @param assistantPreferencesRequest
     * @return [AssistantPreferencesDTO]
     */
    @PUT("api/v1/assistant/preferences")
    suspend fun updateAssistantPreferences(@Body assistantPreferencesRequest: AssistantPreferencesRequest): Response<AssistantPreferencesDTO>

    /**
     * PATCH api/v1/assistant/sessions/{id}/messages/{messageId}/proposals/{proposalId}
     * 幂等记录已执行、已忽略或已撤销的提案
     *
     * Responses:
     *  - 200: OK
     *  - 401: Unauthorized
     *  - 404: Not Found
     *  - 409: Conflict
     *  - 422: Unprocessable Entity
     *  - 429: Too Many Requests
     *  - 500: Internal Server Error
     *  - 502: Bad Gateway
     *  - 503: Service Unavailable
     *  - 504: Gateway Timeout
     *
     * @param id
     * @param messageId
     * @param proposalId
     * @param assistantUpdateProposalRequest
     * @return [AssistantActionProposal]
     */
    @PATCH("api/v1/assistant/sessions/{id}/messages/{messageId}/proposals/{proposalId}")
    suspend fun updateAssistantProposal(@Path("id") id: kotlin.String, @Path("messageId") messageId: kotlin.String, @Path("proposalId") proposalId: kotlin.String, @Body assistantUpdateProposalRequest: AssistantUpdateProposalRequest): Response<AssistantActionProposal>

    /**
     * POST api/v1/assistant/providers/use-system-default
     * 回退服务端默认 AI 配置
     *
     * Responses:
     *  - 204: No Content
     *  - 401: Unauthorized
     *  - 404: Not Found
     *  - 409: Conflict
     *  - 422: Unprocessable Entity
     *  - 429: Too Many Requests
     *  - 500: Internal Server Error
     *  - 502: Bad Gateway
     *  - 503: Service Unavailable
     *  - 504: Gateway Timeout
     *
     * @return [Unit]
     */
    @POST("api/v1/assistant/providers/use-system-default")
    suspend fun useSystemAIProvider(): Response<Unit>

}
