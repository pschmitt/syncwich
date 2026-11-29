package dev.pschmitt.syncwich.data.crash

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.pschmitt.syncwich.BuildConfig
import dev.pschmitt.syncwich.data.settings.SettingsRepository
import io.sentry.Breadcrumb
import io.sentry.Sentry
import io.sentry.SentryEvent
import io.sentry.android.core.SentryAndroid
import io.sentry.transport.ITransportGate
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Controls opt-out crash reporting. Events contain stack traces only, with all free text removed.
 */
@Singleton
class CrashReportingController
@Inject
constructor(
    @ApplicationContext private val context: Context,
    private val settings: SettingsRepository,
) {
    @Synchronized
    fun initialize() {
        if (settings.crashReportingEnabled.value) start()
    }

    @Synchronized
    fun setEnabled(enabled: Boolean) {
        settings.setCrashReportingEnabled(enabled)
        if (enabled) {
            start()
        } else {
            Sentry.close()
        }
    }

    @Synchronized
    private fun start() {
        if (BuildConfig.SENTRY_DSN.isBlank()) return
        SentryAndroid.init(context) { options ->
            options.dsn = BuildConfig.SENTRY_DSN
            options.environment = if (BuildConfig.DEBUG) "debug" else "production"
            options.release = "syncwich@${BuildConfig.VERSION_NAME}"
            options.dist = BuildConfig.VERSION_CODE.toString()
            options.isSendDefaultPii = false
            options.isEnableNdk = false
            options.isEnableAutoSessionTracking = false
            options.isAttachScreenshot = false
            options.isAttachViewHierarchy = false
            options.isEnableUserInteractionBreadcrumbs = false
            options.isEnableActivityLifecycleBreadcrumbs = false
            options.isEnableAppComponentBreadcrumbs = false
            options.isEnableSystemEventBreadcrumbs = false
            options.isEnableNetworkEventBreadcrumbs = false
            options.isEnableAppLifecycleBreadcrumbs = false
            options.maxBreadcrumbs = 0
            options.tracesSampleRate = null
            options.shutdownTimeoutMillis = 0
            val existingTransportGate = options.transportGate
            options.setTransportGate(
                ITransportGate {
                    settings.crashReportingEnabled.value && existingTransportGate.isConnected
                }
            )
            options.setBeforeBreadcrumb { _: Breadcrumb, _ -> null }
            options.setBeforeSend { event, _ ->
                if (settings.crashReportingEnabled.value) SentryEventScrubber.scrub(event) else null
            }
        }
    }
}

/** Drops user content and instance-specific metadata before any crash event leaves the device. */
internal object SentryEventScrubber {
    fun scrub(event: SentryEvent): SentryEvent {
        event.user = null
        event.request = null
        event.serverName = null
        event.breadcrumbs = null
        event.message = null
        event.setExtras(emptyMap())
        event.contexts.clear()
        event.tags?.clear()
        event.exceptions?.forEach { exception ->
            exception.value = null
            exception.stacktrace?.scrubSensitiveFrameData()
        }
        event.threads?.forEach { thread ->
            thread.name = null
            thread.heldLocks = null
            thread.stacktrace?.scrubSensitiveFrameData()
        }
        return event
    }

    private fun io.sentry.protocol.SentryStackTrace.scrubSensitiveFrameData() {
        frames?.forEach { frame ->
            frame.vars = null
            frame.contextLine = null
            frame.preContext = null
            frame.postContext = null
            frame.unknown = null
        }
    }
}
