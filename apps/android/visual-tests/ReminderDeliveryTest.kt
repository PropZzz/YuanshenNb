package app.shixu.visual

import android.Manifest
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import app.shixu.core.notifications.NotificationChannels
import app.shixu.core.notifications.ScheduleReminderReceiver
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNotificationManager

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class ReminderDeliveryTest {
    private val app = RuntimeEnvironment.getApplication()
    private val manager = app.getSystemService(NotificationManager::class.java)!!
    private val registry = app.getSharedPreferences("shixu_alarm_registry", Context.MODE_PRIVATE)
    private val receiver = ScheduleReminderReceiver()
    private val occurrence = "owner:1:item:2026-12-31T16:05:00Z"
    private val alarm = Intent().apply {
        putExtra(ScheduleReminderReceiver.EXTRA_ITEM_ID, "item")
        putExtra(ScheduleReminderReceiver.EXTRA_OWNER_ID, "owner")
        putExtra(ScheduleReminderReceiver.EXTRA_OCCURRENCE, occurrence)
        putExtra(ScheduleReminderReceiver.EXTRA_TIME_LABEL, "00:05 - 00:35")
    }
    private fun prepare() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        registry.edit().putString("active_session", "owner:1")
            .putString("occurrence:item", occurrence).apply()
    }
    private fun expectBlocked() {
        receiver.onReceive(app, alarm)
        assertFalse("Blocked reminder incorrectly marked delivered", registry.getBoolean("delivered:" + occurrence, false))
        assertEquals(0, manager.activeNotifications.size)
    }

    @Test fun disabledChannelLeavesReminderEligible() {
        prepare()
        manager.createNotificationChannel(NotificationChannel(NotificationChannels.CHANNEL_REMINDERS,
            "日程提醒", NotificationManager.IMPORTANCE_NONE))
        expectBlocked()
        ShadowNotificationManager.reset()
        NotificationChannels.ensureCreated(app)
        receiver.onReceive(app, alarm)
        assertTrue(registry.getBoolean("delivered:" + occurrence, false))
        assertEquals(1, manager.activeNotifications.size)
        manager.cancelAll()
        receiver.onReceive(app, alarm)
        assertEquals(0, manager.activeNotifications.size)
    }

    @Test fun disabledAppAndRevokedPermissionDoNotConsumeReminder() {
        prepare()
        NotificationChannels.ensureCreated(app)
        shadowOf(manager).setNotificationsEnabled(false)
        expectBlocked()
        shadowOf(manager).setNotificationsEnabled(true)
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        expectBlocked()
    }

    @Test fun rescheduledDeletedOrSignedOutIgnoreOldAlarm() {
        prepare()
        NotificationChannels.ensureCreated(app)
        registry.edit().putString("occurrence:item", "owner:1:item:2026-12-31T17:05:00Z").apply()
        expectBlocked()
        registry.edit().remove("occurrence:item").apply()
        expectBlocked()
        registry.edit().putString("occurrence:item", occurrence).remove("active_session").apply()
        expectBlocked()
    }
}
