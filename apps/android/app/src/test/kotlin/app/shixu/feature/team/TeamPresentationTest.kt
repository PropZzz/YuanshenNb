package app.shixu.feature.team

import app.shixu.core.network.generated.models.*
import java.time.OffsetDateTime
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class TeamPresentationTest {
    private val now = OffsetDateTime.parse("2026-12-11T10:30:00+08:00")

    private fun member(
        privacy: PrivacyLevel,
        slots: List<AvailabilitySlot> = emptyList(),
        buckets: List<PrivacyEnergyBucket>? = null,
    ) =
        MemberAvailabilityView(
            "成员",
            privacy,
            slots,
            "Asia/Shanghai",
            UUID.randomUUID(),
            1080,
            540,
            buckets,
        )

    private val busy =
        AvailabilitySlot(
            now.plusMinutes(30),
            AvailabilitySlotKind.busy,
            now.minusMinutes(30),
            "不应泄露的标题",
        )

    @Test
    fun busyOnlyHidesTitleAndEnergyEvenIfPayloadContainsThem() {
        val value =
            memberPresentation(
                member(
                    PrivacyLevel.busy_only,
                    listOf(busy),
                    listOf(PrivacyEnergyBucket(now.minusMinutes(30), EnergyTier.peak)),
                ),
                now.toInstant(),
            )
        assertEquals("忙碌", value.label)
        assertNull(value.tier)
        assertNull(value.title)
    }

    @Test
    fun energyTierDoesNotRevealScheduleTitle() {
        val value =
            memberPresentation(
                member(
                    PrivacyLevel.energy_tier,
                    listOf(busy),
                    listOf(PrivacyEnergyBucket(now.minusMinutes(30), EnergyTier.steady)),
                ),
                now.toInstant(),
            )
        assertEquals(EnergyTier.steady, value.tier)
        assertNull(value.title)
    }

    @Test
    fun staleEnergyBucketIsNeverPresentedAsCurrent() {
        val value =
            memberPresentation(
                member(
                    PrivacyLevel.energy_tier,
                    buckets = listOf(PrivacyEnergyBucket(now.minusHours(3), EnergyTier.peak)),
                ),
                now.toInstant(),
            )
        assertEquals("空闲", value.label)
        assertNull(value.tier)
    }

    @Test
    fun fullTitleOnlyShowsCurrentAuthorizedSlot() {
        val value =
            memberPresentation(member(PrivacyLevel.full_title, listOf(busy)), now.toInstant())
        assertEquals(busy.title, value.title)
        assertNull(
            memberPresentation(
                    member(PrivacyLevel.full_title, listOf(busy)),
                    now.plusHours(2).toInstant(),
                )
                .title
        )
    }
}
