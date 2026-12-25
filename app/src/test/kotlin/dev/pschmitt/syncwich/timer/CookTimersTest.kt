package dev.pschmitt.syncwich.timer

import android.app.AlarmManager
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class CookTimersTest {

    private val context: Application
        get() = RuntimeEnvironment.getApplication()

    private val alarms
        get() = shadowOf(context.getSystemService(AlarmManager::class.java))

    private val notifications
        get() = shadowOf(context.getSystemService(NotificationManager::class.java))

    @Before
    fun allowEverything() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        notifications.setNotificationsEnabled(true)
    }

    @After fun reset() = ShadowAlarmManager.reset()

    /** A new object reads the saved state again, like after the process was killed. */
    private fun timers() = CookTimers(context, CookTimerNotifier(context))

    private fun timer(millis: Long = 600_000) =
        CookTimer("id", "toast", "Toast", 2f, 1, System.currentTimeMillis() + millis)

    private fun shown(): Notification? =
        notifications.getNotification(CookTimerNotifier.NOTIFICATION_ID)

    @Test
    fun `a running timer has an alarm that wakes the sleeping phone`() {
        val timer = timer()
        timers().start(timer)

        val alarm = alarms.scheduledAlarms.single()
        assertEquals(timer.endsAt, alarm.triggerAtMs)
        assertTrue(alarm.isAllowWhileIdle)
        assertEquals(CookTimerNotifier.RUNNING, shown()?.channelId)
    }

    @Test
    fun `without exact alarms there is also one that is on time while the app lives`() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        val timers = timers()
        timers.start(timer())

        assertEquals(TimerAlert.MAY_BE_LATE, timers.alert.value)
        assertEquals(2, alarms.scheduledAlarms.size)
        assertEquals(1, alarms.scheduledAlarms.count { it.isAllowWhileIdle })
    }

    @Test
    fun `it rings once, however many alarms arrive, and rings until stopped`() {
        val timer = timer()
        val timers = timers()
        timers.start(timer)

        timers.ring(timer.endsAt)
        assertTrue(timers.timer.value!!.isRinging)
        assertEquals(CookTimerNotifier.RINGING, shown()?.channelId)
        assertTrue(shown()!!.flags and Notification.FLAG_INSISTENT != 0)
        assertEquals("Stop", shown()!!.actions.single().title)
        assertTrue(alarms.scheduledAlarms.isEmpty())

        context.getSystemService(NotificationManager::class.java).cancelAll()
        timers.ring(timer.endsAt)
        assertNull(shown())
    }

    @Test
    fun `an alarm of an earlier timer does not ring for the current one`() {
        val timers = timers()
        val first = timer(1_000)
        timers.start(first)
        timers.start(timer())

        timers.ring(first.endsAt)

        assertEquals(false, timers.timer.value?.isRinging)
        assertEquals(1, alarms.scheduledAlarms.size)
    }

    @Test
    fun `it survives the end of the process and a restart of the phone`() {
        val timer = timer()
        timers().start(timer)
        ShadowAlarmManager.reset()
        ShadowAlarmManager.setCanScheduleExactAlarms(true)

        val restarted = timers()
        assertEquals(timer, restarted.timer.value)
        restarted.restore()

        assertEquals(timer.endsAt, alarms.scheduledAlarms.single().triggerAtMs)
    }

    @Test
    fun `a timer that ran out while the phone was off rings, but not hours later`() {
        timers().start(timer(-60_000))
        timers().restore()
        assertEquals(CookTimerNotifier.RINGING, shown()?.channelId)

        timers().start(timer(-3 * 3_600_000))
        val late = timers()
        late.restore()
        assertNull(late.timer.value)
        assertNull(shown())
    }

    @Test
    fun `stopping removes the alarm, the notification and the saved timer`() {
        val timers = timers()
        timers.start(timer())
        timers.stop()

        assertTrue(alarms.scheduledAlarms.isEmpty())
        assertNull(shown())
        assertNull(timers().timer.value)
    }

    @Test
    fun `with notifications off it says that only the screen can ring`() {
        notifications.setNotificationsEnabled(false)
        val timers = timers()
        val timer = timer()
        timers.start(timer)
        timers.ring(timer.endsAt)

        assertEquals(TimerAlert.ONLY_WHILE_OPEN, timers.alert.value)
        assertTrue(timers.timer.value!!.isRinging)
        assertNull(shown())
    }
}
