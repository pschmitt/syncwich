package dev.pschmitt.syncwich

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.AndroidEntryPoint
import dev.pschmitt.syncwich.data.crash.StartupCrashReporter
import dev.pschmitt.syncwich.data.settings.DEFAULT_FONT_SCALE
import dev.pschmitt.syncwich.data.settings.SettingsRepository
import dev.pschmitt.syncwich.data.settings.ThemeMode
import dev.pschmitt.syncwich.sync.SyncNotifier
import dev.pschmitt.syncwich.sync.SyncScheduler
import dev.pschmitt.syncwich.ui.navigation.Route
import dev.pschmitt.syncwich.ui.navigation.SyncwichNavHost
import dev.pschmitt.syncwich.ui.recovery.StartupCrashRecoveryScreen
import dev.pschmitt.syncwich.ui.theme.SyncwichTheme
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject lateinit var settingsRepository: SettingsRepository
    @Inject lateinit var syncNotifier: SyncNotifier
    @Inject lateinit var syncScheduler: SyncScheduler
    @Inject lateinit var startupCrashReporter: StartupCrashReporter
    private val incomingIntent = MutableStateFlow<Intent?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        incomingIntent.value = intent

        setContent {
            var pendingCrash by remember { mutableStateOf(startupCrashReporter.pending()) }
            val notificationPermissionLauncher =
                rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
            val fontScale by
                settingsRepository.fontScale.collectAsStateWithLifecycle(
                    initialValue = DEFAULT_FONT_SCALE
                )
            val themeMode by
                settingsRepository.themeMode.collectAsStateWithLifecycle(
                    initialValue = ThemeMode.SYSTEM
                )
            val pendingIntent by incomingIntent.collectAsStateWithLifecycle()
            SyncwichTheme(themeMode = themeMode, fontScale = fontScale) {
                if (pendingCrash != null) {
                    StartupCrashRecoveryScreen(
                        report = pendingCrash!!,
                        onContinue = {
                            startupCrashReporter.clear()
                            pendingCrash = null
                        },
                    )
                } else {
                    LaunchedEffect(Unit) {
                        if (
                            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                ContextCompat.checkSelfPermission(
                                    this@MainActivity,
                                    Manifest.permission.POST_NOTIFICATIONS,
                                ) != PackageManager.PERMISSION_GRANTED
                        ) {
                            notificationPermissionLauncher.launch(
                                Manifest.permission.POST_NOTIFICATIONS
                            )
                        }
                    }
                    val initialSyncCompleted by
                        settingsRepository.initialSyncCompleted.collectAsStateWithLifecycle(
                            initialValue = null
                        )
                    when {
                        !settingsRepository.isConfigured ->
                            SyncwichNavHost(
                                startDestination = Route.Onboarding,
                                incomingIntent = pendingIntent,
                            )
                        initialSyncCompleted == null -> StartupLoadingScreen()
                        initialSyncCompleted == true ->
                            SyncwichNavHost(
                                startDestination = Route.Home,
                                incomingIntent = pendingIntent,
                            )
                        else ->
                            SyncwichNavHost(
                                startDestination = Route.InitialSync,
                                incomingIntent = pendingIntent,
                            )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        incomingIntent.value = intent
    }

    override fun onStart() {
        super.onStart()
        syncNotifier.onAppForeground()
        syncScheduler.syncIfStale()
    }

    override fun onStop() {
        syncNotifier.onAppBackground()
        super.onStop()
    }
}

@Composable
private fun StartupLoadingScreen() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
}
