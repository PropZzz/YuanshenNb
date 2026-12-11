package app.shixu.feature.team

import app.shixu.core.network.generated.models.*
import java.time.Instant
import java.time.ZoneId

internal data class MemberPresentation(
    val label: String,
    val tier: EnergyTier?,
    val title: String?,
)

internal fun memberPresentation(member: MemberAvailabilityView, now: Instant): MemberPresentation {
    val current =
        member.slots.firstOrNull {
            !now.isBefore(it.startAt.toInstant()) && now.isBefore(it.endAt.toInstant())
        }
    val zone = runCatching { ZoneId.of(member.timezone) }.getOrDefault(ZoneId.systemDefault())
    val local = now.atZone(zone)
    val minute = local.hour * 60 + local.minute
    val working =
        if (member.workStartMinute <= member.workEndMinute)
            minute.toLong() in member.workStartMinute until member.workEndMinute
        else minute >= member.workStartMinute || minute < member.workEndMinute
    val tier =
        if (member.privacyLevel == PrivacyLevel.busy_only) null
        else
            member.energyBuckets
                ?.firstOrNull {
                    !now.isBefore(it.hourStartAt.toInstant()) &&
                        now.isBefore(it.hourStartAt.toInstant().plusSeconds(3600))
                }
                ?.tier
    val label =
        when {
            current?.kind == AvailabilitySlotKind.focus_shield &&
                member.privacyLevel != PrivacyLevel.busy_only -> "专注保护中"
            current != null -> "忙碌"
            !working -> "非工作时间"
            else -> "空闲"
        }
    return MemberPresentation(
        label,
        tier,
        if (member.privacyLevel == PrivacyLevel.full_title) current?.title else null,
    )
}
