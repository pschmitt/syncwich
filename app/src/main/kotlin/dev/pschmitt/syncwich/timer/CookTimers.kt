package dev.pschmitt.syncwich.timer

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Duration
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import timber.log.Timber

/** [endsAt] in wall-clock time, so the timer is still right after a restart of the phone. */
@Serializable
data class CookTimer(
    val recipeId: String,
    val slug: String,
    val recipeName: String,
    val servings: Float,
    val step: Int,
    val endsAt: Long,
    val isRinging: Boolean = false,
)

/** How well the timer rings while the cooking screen is not open. */
enum class TimerAlert {
    ON_TIME,
    /** Android may hold the alarm back while the phone sleeps, because exact alarms are off. */
    MAY_BE_LATE,
    /** Notifications are off, so only the cooking screen itself can ring. */
    ONLY_WHILE_OPEN,
}

/**
 * The one cooking timer. It is saved on the phone and handed to Android's alarm clock, so it also
 * rings with the screen off, in the background, after the app was closed and after a restart.
 *
 * Exact alarms are off by default since Android 14, and `USE_EXACT_ALARM` is reserved for alarm
 * apps. Until the user allows them, a second alarm that needs no permission is on time for as long
 * as the app is still in memory; the one that wakes a closed app may come late.
 */
@Singleton
class CookTimers
@Inject
constructor(
    @ApplicationContext private val context: Context,
    private val notifier: CookTimerNotifier,
) {
    private val alarms = context.getSystemService(AlarmManager::class.java)
    private val store = context.getSharedPreferences("cook_timer", Context.MODE_PRIVATE)
    private val _timer = MutableStateFlow(load())
    val timer: StateFlow<CookTimer?> = _timer.asStateFlow()

    private val _alert = MutableStateFlow(currentAlert())
    val alert: StateFlow<TimerAlert> = _alert.asStateFlow()

    private val inMemoryAlarm = AlarmManager.OnAlarmListener {
        _timer.value?.let { ring(it.endsAt) }
    }

    @Synchronized
    fun start(timer: CookTimer) {
        cancelAlarms()
        save(timer)
        schedule(timer)
    }

    @Synchronized
    fun stop() {
        cancelAlarms()
        notifier.cancel()
        save(null)
    }

    /** Safe to call from every alarm and from the screen: only the first call for a timer rings. */
    @Synchronized
    fun ring(endsAt: Long) {
        val timer = _timer.value ?: return
        if (timer.endsAt != endsAt || timer.isRinging) return
        cancelAlarms()
        save(timer.copy(isRinging = true))
        notifier.showRinging(timer)
    }

    /**
     * Picks the timer up again after the app or the phone was started, or after a permission was
     * changed. One that ran out while the phone was off still rings, unless that was long ago.
     */
    @Synchronized
    fun restore() {
        _alert.value = currentAlert()
        val timer = _timer.value ?: return
        val overdue = System.currentTimeMillis() - timer.endsAt
        when {
            overdue < 0 -> schedule(timer)
            overdue > FORGET_AFTER.toMillis() -> stop()
            !timer.isRinging -> ring(timer.endsAt)
            // Its notification timed out or went away with a restart. A new one takes a moment.
            overdue > NOTIFICATION_DELAY_MILLIS &&
                _alert.value != TimerAlert.ONLY_WHILE_OPEN &&
                !notifier.isRinging() -> stop()
        }
    }

    @SuppressLint("MissingPermission", "ScheduleExactAlarm")
    private fun schedule(timer: CookTimer) {
        _alert.value = currentAlert()
        notifier.showRunning(timer)
        val alarm = alarmIntent(timer.endsAt)
        if (canUseExactAlarms()) {
            alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, timer.endsAt, alarm)
        } else {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, timer.endsAt, alarm)
            alarms.setExact(
                AlarmManager.RTC_WAKEUP,
                timer.endsAt,
                "cook-timer",
                inMemoryAlarm,
                Handler(Looper.getMainLooper()),
            )
        }
    }

    private fun cancelAlarms() {
        alarms.cancel(alarmIntent(0))
        alarms.cancel(inMemoryAlarm)
    }

    private fun alarmIntent(endsAt: Long): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            0,
            Intent(context, CookTimerReceiver::class.java)
                .setAction(CookTimerReceiver.ACTION_RING)
                .putExtra(CookTimerReceiver.EXTRA_ENDS_AT, endsAt)
                .addFlags(Intent.FLAG_RECEIVER_FOREGROUND),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    private fun currentAlert(): TimerAlert =
        when {
            !notifier.canRing() -> TimerAlert.ONLY_WHILE_OPEN
            !canUseExactAlarms() -> TimerAlert.MAY_BE_LATE
            else -> TimerAlert.ON_TIME
        }

    private fun canUseExactAlarms(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()

    private fun load(): CookTimer? =
        store.getString(TIMER_KEY, null)?.let { saved ->
            runCatching { JSON.decodeFromString<CookTimer>(saved) }
                .onFailure { Timber.w(it, "Saved cooking timer is unreadable") }
                .getOrNull()
        }

    /** Written at once: the app may be gone a moment later. */
    private fun save(timer: CookTimer?) {
        store.edit(commit = true) {
            if (timer == null) remove(TIMER_KEY)
            else putString(TIMER_KEY, JSON.encodeToString(CookTimer.serializer(), timer))
        }
        _timer.value = timer
    }

    private companion object {
        const val TIMER_KEY = "timer"
        const val NOTIFICATION_DELAY_MILLIS = 10_000L
        val FORGET_AFTER: Duration = Duration.ofHours(1)
        val JSON = Json { ignoreUnknownKeys = true }
    }
}
