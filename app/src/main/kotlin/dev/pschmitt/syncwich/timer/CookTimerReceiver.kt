package dev.pschmitt.syncwich.timer

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/**
 * The timer's alarm and its "Stop" button, and the moments when Android has dropped the alarm: a
 * restart, an app update, or a change of the exact-alarm permission.
 */
@AndroidEntryPoint
class CookTimerReceiver : BroadcastReceiver() {

    @Inject lateinit var timers: CookTimers

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_RING -> timers.ring(intent.getLongExtra(EXTRA_ENDS_AT, 0))
            ACTION_STOP -> timers.stop()
            else -> timers.restore()
        }
    }

    companion object {
        const val ACTION_RING = "dev.pschmitt.syncwich.action.TIMER_RING"
        const val ACTION_STOP = "dev.pschmitt.syncwich.action.TIMER_STOP"
        const val EXTRA_ENDS_AT = "ends_at"
    }
}
