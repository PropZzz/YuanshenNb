package app.shixu.core.network.generated.apis

import app.shixu.core.network.generated.infrastructure.CollectionFormats.*
import retrofit2.http.*
import retrofit2.Response
import okhttp3.RequestBody
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

import app.shixu.core.network.generated.models.AuthSessionListResponse
import app.shixu.core.network.generated.models.AuthTokensResponse
import app.shixu.core.network.generated.models.LoginRequest
import app.shixu.core.network.generated.models.LogoutRequest
import app.shixu.core.network.generated.models.PasswordResetReceipt
import app.shixu.core.network.generated.models.PasswordResetRequest
import app.shixu.core.network.generated.models.ProblemDetail
import app.shixu.core.network.generated.models.RefreshTokenRequest
import app.shixu.core.network.generated.models.RegisterRequest
import app.shixu.core.network.generated.models.RegistrationCodeReceipt
import app.shixu.core.network.generated.models.RegistrationCodeRequest
import app.shixu.core.network.generated.models.UpdateMeRequest
import app.shixu.core.network.generated.models.UserProfile
import app.shixu.core.network.generated.models.WsTicketResponse

interface AuthApi {
    /**
     * GET api/v1/auth/me
     * 获取当前登录用户档案
     *
     * Responses:
     *  - 200: OK
     *  - 401: Unauthorized
     *  - 500: Internal Server Error
     *
     * @return [UserProfile]
     */
    @GET("api/v1/auth/me")
    suspend fun getCurrentUser(): Response<UserProfile>

    /**
     * POST api/v1/auth/ws-ticket
     * 签发 30 秒一次性 WebSocket 握手票据
     *
     * Responses:
     *  - 200: OK
     *  - 401: Unauthorized
     *  - 500: Internal Server Error
     *
     * @return [WsTicketResponse]
     */
    @POST("api/v1/auth/ws-ticket")
    suspend fun issueWsTicket(): Response<WsTicketResponse>

    /**
     * GET api/v1/auth/sessions
     * 列出当前账户未吊销且未过期的登录会话族（仅审计元数据）
     *
     * Responses:
     *  - 200: OK
     *  - 401: Unauthorized
     *  - 422: Unprocessable Entity
     *  - 500: Internal Server Error
     *
     * @return [AuthSessionListResponse]
     */
    @GET("api/v1/auth/sessions")
    suspend fun listAuthSessions(): Response<AuthSessionListResponse>

    /**
     * POST api/v1/auth/login
     * Argon2id 密码校验登录并签发令牌族
     *
     * Responses:
     *  - 200: OK
     *  - 401: Unauthorized
     *  - 422: Unprocessable Entity
     *  - 500: Internal Server Error
     *
     * @param loginRequest
     * @return [AuthTokensResponse]
     */
    @POST("api/v1/auth/login")
    suspend fun loginUser(@Body loginRequest: LoginRequest): Response<AuthTokensResponse>

    /**
     * POST api/v1/auth/logout
     * 吊销当前设备 Refresh Token 并清除 Cookie
     *
     * Responses:
     *  - 204: No Content
     *  - 401: Unauthorized
     *  - 422: Unprocessable Entity
     *  - 500: Internal Server Error
     *
     * @param logoutRequest  (optional)
     * @return [Unit]
     */
    @POST("api/v1/auth/logout")
    suspend fun logoutUser(@Body logoutRequest: LogoutRequest? = null): Response<Unit>

    /**
     * POST api/v1/auth/refresh
     * 轮换 Refresh Token（支持 JSON Body 或 HttpOnly Cookie，含重放盗用检测）
     *
     * Responses:
     *  - 200: OK
     *  - 401: Unauthorized
     *  - 422: Unprocessable Entity
     *  - 500: Internal Server Error
     *
     * @param refreshTokenRequest  (optional)
     * @return [AuthTokensResponse]
     */
    @POST("api/v1/auth/refresh")
    suspend fun refreshTokens(@Body refreshTokenRequest: RefreshTokenRequest? = null): Response<AuthTokensResponse>

    /**
     * POST api/v1/auth/register
     * 注册新账号并初始化默认精力节律档案
     *
     * Responses:
     *  - 201: Created
     *  - 409: Conflict
     *  - 422: Unprocessable Entity
     *  - 500: Internal Server Error
     *
     * @param registerRequest
     * @return [AuthTokensResponse]
     */
    @POST("api/v1/auth/register")
    suspend fun registerUser(@Body registerRequest: RegisterRequest): Response<AuthTokensResponse>

    /**
     * POST api/v1/auth/password-reset
     * 验证邮箱并重置密码
     *
     * Responses:
     *  - 200: OK
     *  - 422: Unprocessable Entity
     *  - 500: Internal Server Error
     *
     * @param passwordResetRequest
     * @return [PasswordResetReceipt]
     */
    @POST("api/v1/auth/password-reset")
    suspend fun resetPassword(@Body passwordResetRequest: PasswordResetRequest): Response<PasswordResetReceipt>

    /**
     * DELETE api/v1/auth/sessions/{familyId}
     * 吊销当前账户指定登录会话族的全部 Refresh Token
     *
     * Responses:
     *  - 204: No Content
     *  - 401: Unauthorized
     *  - 404: Not Found
     *  - 422: Unprocessable Entity
     *  - 500: Internal Server Error
     *
     * @param familyId
     * @return [Unit]
     */
    @DELETE("api/v1/auth/sessions/{familyId}")
    suspend fun revokeAuthSession(@Path("familyId") familyId: java.util.UUID): Response<Unit>

    /**
     * POST api/v1/auth/registration-code
     * 发送邮箱注册验证码
     *
     * Responses:
     *  - 200: OK
     *  - 422: Unprocessable Entity
     *  - 429: Too Many Requests
     *  - 500: Internal Server Error
     *  - 503: Service Unavailable
     *
     * @param registrationCodeRequest
     * @return [RegistrationCodeReceipt]
     */
    @POST("api/v1/auth/registration-code")
    suspend fun sendRegistrationCode(@Body registrationCodeRequest: RegistrationCodeRequest): Response<RegistrationCodeReceipt>

    /**
     * POST api/v1/auth/password-reset-code
     * 发送重置密码验证码
     *
     * Responses:
     *  - 200: OK
     *  - 422: Unprocessable Entity
     *  - 429: Too Many Requests
     *  - 500: Internal Server Error
     *  - 503: Service Unavailable
     *
     * @param registrationCodeRequest
     * @return [RegistrationCodeReceipt]
     */
    @POST("api/v1/auth/password-reset-code")
    suspend fun sendResetCode(@Body registrationCodeRequest: RegistrationCodeRequest): Response<RegistrationCodeReceipt>

    /**
     * PATCH api/v1/auth/me
     * 更新用户昵称、时区或外观主题偏好
     *
     * Responses:
     *  - 200: OK
     *  - 401: Unauthorized
     *  - 422: Unprocessable Entity
     *  - 500: Internal Server Error
     *
     * @param updateMeRequest
     * @return [UserProfile]
     */
    @PATCH("api/v1/auth/me")
    suspend fun updateCurrentUser(@Body updateMeRequest: UpdateMeRequest): Response<UserProfile>

}
