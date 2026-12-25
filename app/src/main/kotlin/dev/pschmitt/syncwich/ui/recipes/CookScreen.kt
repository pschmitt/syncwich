package dev.pschmitt.syncwich.ui.recipes

import android.Manifest
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.ListAlt
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Restaurant
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.mikepenz.markdown.m3.Markdown
import com.mikepenz.markdown.m3.markdownColor
import com.mikepenz.markdown.m3.markdownTypography
import dev.pschmitt.syncwich.data.api.dto.RecipeDetailDto
import dev.pschmitt.syncwich.timer.CookTimer
import dev.pschmitt.syncwich.timer.TimerAlert
import dev.pschmitt.syncwich.ui.common.IconTextButton
import dev.pschmitt.syncwich.ui.common.PlaceholderScreen
import kotlinx.coroutines.delay
import timber.log.Timber

/** One step at a time in large type, with targets that work with wet hands. */
@Composable
fun CookScreen(
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: CookViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val completedSteps by viewModel.completedSteps.collectAsStateWithLifecycle()
    val timer by viewModel.timer.collectAsStateWithLifecycle()
    var allSteps by rememberSaveable { mutableStateOf(false) }
    var isClosing by remember { mutableStateOf(false) }
    val close = {
        if (!isClosing) {
            isClosing = true
            onClose()
        }
    }

    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }

    val context = LocalContext.current
    val alert by viewModel.timerAlert.collectAsStateWithLifecycle()
    val askForNotifications =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
            viewModel.refreshTimer()
        }
    LifecycleResumeEffect(viewModel) {
        viewModel.refreshTimer()
        onPauseOrDispose {}
    }

    val recipe = uiState.recipe
    val step = uiState.step
    // Back leads to the step before, like the button does.
    BackHandler(enabled = step != null && step > 0) { viewModel.previous() }

    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = modifier.fillMaxSize(),
    ) {
        if (recipe == null || step == null || recipe.recipeInstructions.isEmpty()) {
            Column(modifier = Modifier.statusBarsPadding().navigationBarsPadding()) {
                IconButton(onClick = close, modifier = Modifier.align(Alignment.End)) {
                    Icon(Icons.Filled.Close, contentDescription = "Stop cooking")
                }
                val noSteps = recipe != null && recipe.recipeInstructions.isEmpty()
                PlaceholderScreen(
                    icon = Icons.Filled.Restaurant,
                    title =
                        when {
                            noSteps -> "This recipe has no steps"
                            uiState.isUnavailable -> "Recipe unavailable offline"
                            else -> "Loading recipe"
                        },
                    subtitle =
                        when {
                            noSteps -> "Add them with \"Edit recipe\"."
                            uiState.isUnavailable ->
                                "This recipe is not saved on this phone yet. Connect to Mealie " +
                                    "and try again."
                            else -> "Opening the saved recipe."
                        },
                    isLoading = !noSteps && !uiState.isUnavailable,
                    onRetry = if (uiState.isUnavailable) viewModel::load else null,
                )
            }
        } else {
            CookStep(
                recipe = recipe,
                imageIndex = uiState.imageIndex,
                factor = uiState.factor,
                step = step.coerceIn(recipe.recipeInstructions.indices),
                timer = timer,
                timerAlert = alert,
                onStartTimer = { seconds ->
                    viewModel.startTimer(seconds)
                    if (
                        alert == TimerAlert.ONLY_WHILE_OPEN &&
                            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                    ) {
                        askForNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                },
                onStopTimer = viewModel::stopTimer,
                onTimerOver = viewModel::onTimerOver,
                onFixAlert = { context.openTimerSettings(alert) },
                onPrevious = viewModel::previous,
                onNext = viewModel::next,
                onFinish = {
                    if (!isClosing) viewModel.finish()
                    close()
                },
                onAllSteps = { allSteps = true },
                onClose = close,
            )
        }
    }

    if (allSteps && recipe != null) {
        FullScreenStepsDialog(
            recipeName = recipe.name,
            instructions = recipe.recipeInstructions,
            notes = recipe.notes,
            imageReferences = uiState.imageIndex.instructionReferences,
            completedStepIndexes = completedSteps,
            onStepCompleted = viewModel::setStepCompleted,
            onDismiss = { allSteps = false },
        )
    }
}

@Composable
internal fun CookStep(
    recipe: RecipeDetailDto,
    imageIndex: RecipeImageIndex,
    factor: Double,
    step: Int,
    timer: CookTimer?,
    timerAlert: TimerAlert,
    onStartTimer: (Int) -> Unit,
    onStopTimer: () -> Unit,
    onTimerOver: () -> Unit,
    onFixAlert: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onFinish: () -> Unit,
    onAllSteps: () -> Unit,
    onClose: () -> Unit,
) {
    val steps = recipe.recipeInstructions
    val instruction = steps[step]
    val text = stripLeadingStepNumber(stripRecipeImageSyntax(instruction.text)).trim()
    val page = MaterialTheme.colorScheme.secondaryContainer
    val onPage = MaterialTheme.colorScheme.onSecondaryContainer
    Column(
        modifier =
            Modifier.fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        ) {
            Text(
                "Step ${step + 1} of ${steps.size}",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
            )
            TextOnPage {
                IconTextButton("All steps", Icons.AutoMirrored.Filled.ListAlt, onAllSteps)
            }
            IconButton(onClick = onClose) {
                Icon(Icons.Filled.Close, contentDescription = "Stop cooking")
            }
        }
        // A new step starts at its top again.
        key(step) {
            Column(
                modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
            ) {
                StepBody(recipe, imageIndex, factor, step, text)
            }
        }
        CookTimerBar(
            recipeId = recipe.id,
            step = step,
            seconds = stepDurationSeconds(text),
            timer = timer,
            alert = timerAlert,
            onStart = onStartTimer,
            onStop = onStopTimer,
            onOver = onTimerOver,
            onFixAlert = onFixAlert,
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(vertical = 14.dp),
        ) {
            if (step > 0) {
                OutlinedButton(
                    onClick = onPrevious,
                    shape = BIG_BUTTON_SHAPE,
                    border = androidx.compose.foundation.BorderStroke(2.dp, onPage),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = onPage),
                    modifier = Modifier.size(BIG_BUTTON_HEIGHT),
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Previous step",
                        modifier = Modifier.size(28.dp),
                    )
                }
            }
            val isLast = step == steps.lastIndex
            Button(
                onClick = if (isLast) onFinish else onNext,
                shape = BIG_BUTTON_SHAPE,
                colors = ButtonDefaults.buttonColors(containerColor = onPage, contentColor = page),
                modifier = Modifier.weight(1f).height(BIG_BUTTON_HEIGHT),
            ) {
                Text(
                    if (isLast) "Done, I made this" else "Next step",
                    style = MaterialTheme.typography.headlineSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(end = 12.dp).weight(1f, fill = false),
                )
                Icon(
                    if (isLast) Icons.Filled.Check else Icons.AutoMirrored.Filled.ArrowForward,
                    contentDescription = null,
                    modifier = Modifier.size(28.dp),
                )
            }
        }
    }
}

private val BIG_BUTTON_SHAPE = RoundedCornerShape(32.dp)
private val BIG_BUTTON_HEIGHT = 92.dp

/** Text buttons take the page's colour here instead of the accent, which is too weak on it. */
@Composable
private fun TextOnPage(content: @Composable () -> Unit) {
    val onPage = LocalContentColor.current
    MaterialTheme(
        colorScheme = MaterialTheme.colorScheme.copy(primary = onPage),
        content = content,
    )
}

@Composable
private fun StepBody(
    recipe: RecipeDetailDto,
    imageIndex: RecipeImageIndex,
    factor: Double,
    step: Int,
    text: String,
) {
    val instruction = recipe.recipeInstructions[step]
    instruction.title?.takeIf(String::isNotBlank)?.let {
        Text(it, style = MaterialTheme.typography.titleLarge)
    }
    val style = stepTextStyle(text)
    Markdown(
        content = text,
        imageTransformer = SafeRecipeImageTransformer,
        colors = markdownColor(text = LocalContentColor.current),
        typography =
            markdownTypography(
                text = style,
                paragraph = style,
                ordered = style,
                bullet = style,
                list = style,
            ),
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp).testTag("cook-step-text"),
    )
    val ingredients =
        remember(recipe, step, factor) {
            stepIngredients(instruction, recipe.recipeIngredient).mapNotNull {
                ingredientLine(it, factor)
            }
        }
    if (ingredients.isNotEmpty()) {
        val line = LocalContentColor.current.copy(alpha = 0.25f)
        Column(modifier = Modifier.padding(top = 14.dp)) {
            ingredients.forEach { ingredient ->
                HorizontalDivider(thickness = 2.dp, color = line)
                Column(
                    verticalArrangement = Arrangement.Center,
                    modifier = Modifier.heightIn(min = 50.dp),
                ) {
                    AmountText(
                        ingredient,
                        MaterialTheme.typography.bodyLarge.copy(
                            fontSize = MaterialTheme.typography.titleLarge.fontSize,
                            lineHeight = MaterialTheme.typography.titleLarge.lineHeight,
                        ),
                        amountWidth = 110.dp,
                    )
                }
            }
        }
    }
    linkedNotesFor(instruction, recipe.notes).forEach { note ->
        Text(
            listOfNotNull(note.title, note.text).filter(String::isNotBlank).joinToString(": "),
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.padding(top = 14.dp),
        )
    }
    imageIndex.instructionReferences.getOrNull(step).orEmpty().forEach { reference ->
        AsyncImage(
            model = reference.url,
            contentDescription = reference.altText ?: "Picture for step ${step + 1}",
            contentScale = ContentScale.Crop,
            modifier =
                Modifier.fillMaxWidth()
                    .padding(top = 14.dp)
                    .height(200.dp)
                    .clip(MaterialTheme.shapes.large),
        )
    }
}

/** Short steps are set large enough to read from across the counter, long ones still fit. */
@Composable
private fun stepTextStyle(text: String): TextStyle =
    with(MaterialTheme.typography) {
        when {
            text.length <= 90 -> displaySmall
            text.length <= 220 -> headlineMedium
            else -> headlineSmall
        }
    }

/**
 * Offers the time a step names, then counts it down. A running timer stays visible on every step,
 * and says so when it cannot ring reliably once this screen is closed.
 */
@Composable
private fun CookTimerBar(
    recipeId: String,
    step: Int,
    seconds: Int?,
    timer: CookTimer?,
    alert: TimerAlert,
    onStart: (Int) -> Unit,
    onStop: () -> Unit,
    onOver: () -> Unit,
    onFixAlert: () -> Unit,
) {
    if (timer == null && seconds == null) return
    var now by remember(timer) { mutableLongStateOf(System.currentTimeMillis()) }
    val left = timer?.let { ((it.endsAt - now + 999) / 1_000).coerceAtLeast(0).toInt() }
    val isOver = left == 0
    LaunchedEffect(timer) {
        if (timer == null || timer.isRinging) return@LaunchedEffect
        while (now < timer.endsAt) {
            delay(TICK_MILLIS)
            now = System.currentTimeMillis()
        }
        onOver()
    }
    // Otherwise the notification rings.
    if (isOver && alert == TimerAlert.ONLY_WHILE_OPEN) TimerSound()

    val colors = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = if (isOver) colors.errorContainer else colors.surfaceContainerLowest,
        contentColor = if (isOver) colors.onErrorContainer else colors.onSurface,
        modifier = Modifier.fillMaxWidth().testTag("cook-timer"),
    ) {
        Column {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                modifier =
                    Modifier.clickable(
                            onClickLabel = if (timer == null) "Start timer" else "Stop timer"
                        ) {
                            if (timer != null) onStop() else seconds?.let(onStart)
                        }
                        .heightIn(min = 72.dp)
                        .padding(horizontal = 20.dp, vertical = 10.dp),
            ) {
                Icon(
                    if (isOver) Icons.Filled.NotificationsActive else Icons.Filled.Timer,
                    contentDescription = null,
                    modifier = Modifier.size(26.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        when {
                            timer == null -> "Start timer"
                            isOver -> "Time's up"
                            timer.recipeId != recipeId -> "Timer: ${timer.recipeName}"
                            timer.step != step -> "Timer of step ${timer.step + 1}"
                            else -> "Timer running"
                        },
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (timer != null) {
                        Text("Tap to stop", style = MaterialTheme.typography.bodyMedium)
                    }
                }
                val shown = formatTimer(left ?: seconds ?: 0)
                Text(
                    shown,
                    style = MaterialTheme.typography.headlineLarge,
                    modifier = Modifier.semantics { contentDescription = "$shown left" },
                )
            }
            if (timer != null && !isOver) TimerAlertRow(alert, onFixAlert)
        }
    }
}

@Composable
private fun TimerAlertRow(alert: TimerAlert, onFix: () -> Unit) {
    val (text, button) =
        when (alert) {
            TimerAlert.ON_TIME -> return
            TimerAlert.MAY_BE_LATE ->
                "May ring some minutes late once the phone sleeps." to "Ring on time"
            TimerAlert.ONLY_WHILE_OPEN ->
                "Rings only while this screen is open." to "Allow notifications"
        }
    Column(modifier = Modifier.padding(start = 60.dp, end = 20.dp, bottom = 8.dp)) {
        Text(text, style = MaterialTheme.typography.bodyMedium)
        IconTextButton(
            button,
            if (alert == TimerAlert.MAY_BE_LATE) Icons.Filled.Alarm
            else Icons.Filled.NotificationsActive,
            onFix,
            // Lines the icon up with the text above.
            modifier = Modifier.offset(x = (-16).dp),
        )
    }
}

/** The phone's own page for what the timer lacks. */
private fun Context.openTimerSettings(alert: TimerAlert) {
    val intent =
        if (alert == TimerAlert.MAY_BE_LATE && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, "package:$packageName".toUri())
        } else {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
        }
    runCatching { startActivity(intent) }
        .onFailure { Timber.w(it, "No settings page for the cooking timer") }
}

private const val TICK_MILLIS = 250L

/** The phone's alarm sound, for as long as this is shown. */
@Composable
private fun TimerSound() {
    val context = LocalContext.current
    DisposableEffect(context) {
        val uri =
            RingtoneManager.getActualDefaultRingtoneUri(context, RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        val ringtone = runCatching { RingtoneManager.getRingtone(context, uri) }.getOrNull()
        ringtone?.audioAttributes =
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build()
        runCatching { ringtone?.play() }
        onDispose { runCatching { ringtone?.stop() } }
    }
}
