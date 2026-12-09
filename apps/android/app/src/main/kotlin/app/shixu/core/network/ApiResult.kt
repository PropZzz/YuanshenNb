package app.shixu.core.network

import app.shixu.core.network.generated.models.ErrorCode
import app.shixu.core.network.generated.models.ProblemDetail
import kotlinx.coroutines.CancellationException
import retrofit2.Response
import java.io.IOException

sealed interface ApiResult<out T> {
    data class Success<T>(val data: T) : ApiResult<T>
    data class HttpError(
        val httpCode: Int,
        val problem: ProblemDetail?,
        val rawMessage: String,
    ) : ApiResult<Nothing>

    data class NetworkError(
        val cause: Throwable,
        val isOffline: Boolean,
    ) : ApiResult<Nothing>
}

suspend fun <T> safeApiCall(call: suspend () -> Response<T>): ApiResult<T> {
    return try {
        val response = call()
        if (response.isSuccessful) {
            val body = response.body()
            if (body != null) {
                ApiResult.Success(body)
            } else {
                ApiResult.HttpError(
                    httpCode = response.code(),
                    problem = null,
                    rawMessage = "暂时没有获取到内容，请重试",
                )
            }
        } else {
            val problem = ProblemDetailParser.parse(response)
            ApiResult.HttpError(
                httpCode = response.code(),
                problem = problem,
                rawMessage = problem?.detail ?: response.message().ifBlank { "请求暂时失败，请稍后重试" },
            )
        }
    } catch (ce: CancellationException) {
        throw ce
    } catch (io: IOException) {
        ApiResult.NetworkError(cause = io, isOffline = true)
    } catch (t: Throwable) {
        ApiResult.NetworkError(cause = t, isOffline = false)
    }
}

suspend fun safeUnitApiCall(call: suspend () -> Response<Unit>): ApiResult<Unit> {
    return try {
        val response = call()
        if (response.isSuccessful) {
            ApiResult.Success(Unit)
        } else {
            val problem = ProblemDetailParser.parse(response)
            ApiResult.HttpError(
                httpCode = response.code(),
                problem = problem,
                rawMessage = problem?.detail ?: response.message().ifBlank { "请求暂时失败，请稍后重试" },
            )
        }
    } catch (ce: CancellationException) {
        throw ce
    } catch (io: IOException) {
        ApiResult.NetworkError(cause = io, isOffline = true)
    } catch (t: Throwable) {
        ApiResult.NetworkError(cause = t, isOffline = false)
    }
}

object ErrorMessageMapper {
    fun messageFor(result: ApiResult.HttpError): String =
        messageFor(result.problem?.code, result.problem?.detail ?: result.rawMessage)

    fun messageFor(result: ApiResult.NetworkError): String =
        if (result.isOffline) {
            "当前未联网，已保留本地内容"
        } else {
            "网络连接异常，请检查网络后重试"
        }

    fun messageFor(code: ErrorCode?, fallbackDetail: String?): String {
        val detail = fallbackDetail?.takeIf { it.isNotBlank() }
        return when (code) {
            ErrorCode.BAD_REQUEST -> detail ?: "输入内容格式有误，请检查后重试"
            ErrorCode.UNAUTHORIZED -> "登录状态已失效，正在重新连接"
            ErrorCode.INVALID_CREDENTIALS -> "邮箱或密码不正确，请核对后重试"
            ErrorCode.INVALID_REFRESH_TOKEN -> "登录状态已过期，请重新登录"
            ErrorCode.TOKEN_REUSE_DETECTED -> "登录状态已失效，请重新登录"
            ErrorCode.INVALID_WS_TICKET -> "正在重新连接..."
            ErrorCode.FORBIDDEN -> detail ?: "您没有权限执行此操作"
            ErrorCode.FORBIDDEN_NOT_WORKSPACE_MEMBER -> "您已不在该团队中"
            ErrorCode.FORBIDDEN_INSUFFICIENT_ROLE -> "仅发起人或管理员可执行此操作"
            ErrorCode.FORBIDDEN_NOT_MEETING_PARTICIPANT -> "您不在该会议受邀名单中"
            ErrorCode.NOT_FOUND -> detail ?: "内容不存在或已被移除"
            ErrorCode.INVITE_CODE_NOT_FOUND -> "团队邀请码无效或已过期，请核对后重试"
            ErrorCode.MEETING_PROPOSAL_NOT_FOUND -> "该会议邀请不存在或已被删除"
            ErrorCode.SNAPSHOT_NOT_FOUND -> "该调整记录不存在"
            ErrorCode.METHOD_NOT_ALLOWED -> "操作暂不支持，请更新应用后重试"
            ErrorCode.CONFLICT -> detail ?: "内容已更新，请刷新后重试"
            ErrorCode.EMAIL_ALREADY_EXISTS -> "该邮箱已注册，请直接登录"
            ErrorCode.ALREADY_WORKSPACE_MEMBER -> "您已经加入该团队"
            ErrorCode.CONFLICT_SCHEDULE_OVERLAP -> detail ?: "当前时段与既有固定日程或团队会议重叠"
            ErrorCode.CONFLICT_MEMBER_BUSY -> detail ?: "部分参会成员该时段已有安排，正在刷新推荐时间"
            ErrorCode.MEETING_MANAGED_BY_PROPOSAL -> "团队会议不可直接修改或删除，请通过会议详情处理或由组织者取消"
            ErrorCode.MEETING_ALREADY_CANCELLED -> "该团队会议已被取消"
            ErrorCode.STALE_BASELINE_VERSION -> "日程刚刚有更新，正在重新获取最新方案"
            ErrorCode.ALREADY_REVERTED -> "该调整方案此前已撤销"
            ErrorCode.SNAPSHOT_RESTORE_CONFLICT -> detail ?: "原时段已被新增的固定日程或团队会议占用，无法自动覆盖"
            ErrorCode.VALIDATION_FAILED -> detail ?: "请检查填写内容是否完整正确"
            ErrorCode.RANGE_TOO_LARGE -> "单次查看时间范围较长，已自动调整"
            ErrorCode.INVALID_TIME_RANGE -> "结束时间必须晚于开始时间"
            ErrorCode.DEADLINE_IN_PAST -> "截止时间必须晚于当前时间"
            ErrorCode.INVALID_BIOMETRIC_SAMPLE -> "部分健康数据超出正常范围，已自动跳过"
            ErrorCode.INVALID_WORK_HOURS -> "结束时间必须晚于开始时间，且专注时段需在工作时间内"
            ErrorCode.PARTICIPANT_NOT_IN_WORKSPACE -> "部分参会人不在当前团队中，已刷新成员列表"
            ErrorCode.TOO_MANY_REQUESTS -> "操作过于频繁，请稍后重试"
            ErrorCode.INTERNAL_SERVER_ERROR -> detail ?: "服务暂时异常，请稍后重试"
            ErrorCode.SERVICE_UNAVAILABLE -> "网络暂时不稳定，更改已保存在手机中"
            ErrorCode.AI_CAPTURE_DISABLED -> "智能录入暂未开启，可先手动记录"
            ErrorCode.AI_UPSTREAM_FAILED -> "智能助手暂时忙碌，请保留内容后重试"
            ErrorCode.AI_UPSTREAM_TIMEOUT -> "智能助手响应超时，请稍后重试"
            ErrorCode.PAYLOAD_TOO_LARGE -> "附件过大，请精简后再试"
            else -> detail ?: "操作未能完成，请稍后重试"
        }
    }
}
