package dev.pschmitt.syncwich

import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import dagger.hilt.android.EntryPointAccessors
import dev.pschmitt.syncwich.data.settings.SettingsRepository
import dev.pschmitt.syncwich.di.SettingsEntryPoint
import org.junit.After
import org.junit.Before
import org.junit.ClassRule
import org.junit.Test
import org.junit.runner.RunWith
import tools.fastlane.screengrab.Screengrab
import tools.fastlane.screengrab.UiAutomatorScreenshotStrategy
import tools.fastlane.screengrab.locale.LocaleTestRule

/**
 * Captures Play Store listing screenshots (en-US only, see fastlane/Screengrabfile) from the
 * current home, recipe, cooking, shopping, and settings destinations against the disposable Mealie
 * fixture started by CI. No real Mealie server or user data is ever used.
 */
@RunWith(AndroidJUnit4::class)
class ScreenshotTest {
    companion object {
        @get:ClassRule @JvmStatic val localeTestRule = LocaleTestRule()
    }

    private val settingsRepository: SettingsRepository by lazy {
        EntryPointAccessors.fromApplication(
                ApplicationProvider.getApplicationContext(),
                SettingsEntryPoint::class.java,
            )
            .settingsRepository()
    }

    private val syncScheduler by lazy {
        EntryPointAccessors.fromApplication(
                ApplicationProvider.getApplicationContext(),
                SettingsEntryPoint::class.java,
            )
            .syncScheduler()
    }

    @Before
    fun seedConnection() {
        val arguments = InstrumentationRegistry.getArguments()
        val baseUrl = arguments.getString("e2e_base_url") ?: error("e2e_base_url is required")
        val token = arguments.getString("e2e_token") ?: error("e2e_token is required")
        settingsRepository.save(baseUrl, token)
        syncScheduler.syncAll()
    }

    @After
    fun clearConnection() {
        settingsRepository.clear()
    }

    @Test
    fun captureStoreScreenshots() {
        Screengrab.setDefaultScreenshotStrategy(UiAutomatorScreenshotStrategy())
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

        ActivityScenario.launch(MainActivity::class.java).use {
            // The first wait is the flaky one on cold CI emulators - boot-completed/provisioned/
            // package-service can all be ready while the app's own first Compose frame still
            // isn't up yet. Give it more room than the later waits, which run against an
            // already-warm process.
            if (device.wait(Until.hasObject(By.text("Allow")), 5_000)) {
                device.findObject(By.text("Allow")).click()
            }
            check(device.wait(Until.hasObject(By.text("Tonight")), 90_000))
            check(device.wait(Until.hasObject(By.text("Gochujang Tofu Bowls")), 60_000))
            // Home cards start their Coil requests when they enter composition; give those
            // requests a moment to finish before capturing the listing image.
            Thread.sleep(5_000)
            Screengrab.screenshot("01_home")

            device.tap(By.text("Recipes"))
            check(device.wait(Until.hasObject(By.text("Search recipes")), 15_000))
            check(device.wait(Until.hasObject(By.text("Crispy Potato Breakfast Hash")), 30_000))
            Thread.sleep(2_000)
            Screengrab.screenshot("02_recipes")

            device.tap(By.text("Shopping"))
            check(device.wait(Until.hasObject(By.text("4 things left")), 60_000))
            Screengrab.screenshot("04_shopping")

            device.tap(By.text("Tonight"))
            device.tap(By.text("Gochujang Tofu Bowls"))
            check(device.wait(Until.hasObject(By.text("For 2 people")), 60_000))
            Thread.sleep(2_000)
            Screengrab.screenshot("05_recipe")
            device.tap(By.desc("More"))
            check(device.wait(Until.hasObject(By.text("600 g")), 15_000))

            device.tap(By.text("Start cooking"))
            check(device.wait(Until.hasObject(By.text("Step 1 of 4")), 15_000))
            device.tap(By.text("Next step"))
            check(device.wait(Until.hasObject(By.text("10:00")), 15_000))
            Screengrab.screenshot("06_cooking")
            device.tap(By.desc("Stop cooking"))
            device.tap(By.desc("Back"))

            device.tap(By.desc("Settings"))
            check(device.wait(Until.hasObject(By.text("Settings")), 15_000))
            Screengrab.screenshot("03_settings")
        }
    }

    private fun UiDevice.tap(selector: BySelector) {
        checkNotNull(wait(Until.findObject(selector), 15_000)) { "$selector is not shown" }.click()
        waitForIdle()
    }
}
