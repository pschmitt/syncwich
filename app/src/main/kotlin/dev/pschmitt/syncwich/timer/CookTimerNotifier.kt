package dev.pschmitt.syncwich.timer

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.pschmitt.syncwich.MainActivity
import dev.pschmitt.syncwich.R
import java.time.Duration
import javax.inject.Inject
import javax.inject.Singleton

/** A quiet countdown while the timer runs, then an alarm that repeats until it is stopped. */
@Singleton
@SuppressLint("MissingPermission")
class CookTimerNotifier @Inject constructor(@ApplicationContext private val context: Context) {

    private val manager = context.getSystemService(NotificationManager::class.java)
    private val compat = NotificationManagerCompat.from(context)

    init {
        manager.createNotificationChannel(
            NotificationChannel(RINGING, "Cooking timer", NotificationManager.IMPORTANCE_HIGH)
                .apply {
                    description = "Rings when a cooking timer is over"
                    setSound(
                        RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ALARM)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build(),
                    )
                    enableVibration(true)
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                }
        )
        manager.createNotificationChannel(
            NotificationChannel(RUNNING, "Running timer", NotificationManager.IMPORTANCE_LOW)
                .apply {
                    description = "Shows how long a cooking timer still runs"
                    setShowBadge(false)
                }
        )
    }

    fun canRing(): Boolean =
        compat.areNotificationsEnabled() &&
            manager.getNotificationChannel(RINGING)?.importance !=
                NotificationManager.IMPORTANCE_NONE

    fun isRinging(): Boolean =
        manager.activeNotifications.any {
            it.id == NOTIFICATION_ID && it.notification.channelId == RINGING
        }

    fun showRunning(timer: CookTimer) {
        if (!compat.areNotificationsEnabled()) return
        compat.notify(
            NOTIFICATION_ID,
            builder(timer, RUNNING)
                .setContentTitle("Timer for step ${timer.step + 1}")
                .setWhen(timer.endsAt)
                .setUsesChronometer(true)
                .setChronometerCountDown(true)
                .setOngoing(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .build(),
        )
    }

    fun showRinging(timer: CookTimer) {
        if (!canRing()) {
            cancel()
            return
        }
        // Otherwise it would count as an update of the quiet one.
        cancel()
        compat.notify(
            NOTIFICATION_ID,
            builder(timer, RINGING)
                .setContentTitle("Time's up")
                .setWhen(timer.endsAt)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setDeleteIntent(stopIntent())
                .setAutoCancel(false)
                .setTimeoutAfter(RING_FOR.toMillis())
                .build()
                .apply { flags = flags or Notification.FLAG_INSISTENT },
        )
    }

    fun cancel() = compat.cancel(NOTIFICATION_ID)

    private fun builder(timer: CookTimer, channel: String) =
        NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_stat_timer)
            .setContentText(timer.recipeName)
            .setContentIntent(openIntent(timer))
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .addAction(R.drawable.ic_stat_timer, "Stop", stopIntent())

    private fun openIntent(timer: CookTimer): PendingIntent =
        PendingIntent.getActivity(
            context,
            REQUEST_OPEN,
            Intent(context, MainActivity::class.java)
                .setAction(ACTION_OPEN)
                .putExtra(EXTRA_RECIPE_ID, timer.recipeId)
                .putExtra(EXTRA_SLUG, timer.slug)
                .putExtra(EXTRA_SERVINGS, timer.servings)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    private fun stopIntent(): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            REQUEST_STOP,
            Intent(context, CookTimerReceiver::class.java)
                .setAction(CookTimerReceiver.ACTION_STOP)
                .addFlags(Intent.FLAG_RECEIVER_FOREGROUND),
            PendingIntent.FLAG_IMMUTABLE,
        )

    companion object {
        const val ACTION_OPEN = "dev.pschmitt.syncwich.action.OPEN_TIMER"
        const val EXTRA_RECIPE_ID = "recipe_id"
        const val EXTRA_SLUG = "slug"
        const val EXTRA_SERVINGS = "servings"
        const val NOTIFICATION_ID = 2002
        const val RINGING = "cook_timer"
        const val RUNNING = "cook_timer_running"
        private const val REQUEST_OPEN = 1
        private const val REQUEST_STOP = 2
        private val RING_FOR: Duration = Duration.ofMinutes(10)
    }
}
