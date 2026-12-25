package dev.pschmitt.syncwich.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.EventBusy
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Restaurant
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import dev.pschmitt.syncwich.data.api.recipeImageUrl
import dev.pschmitt.syncwich.data.db.entity.RecipeSummaryEntity
import dev.pschmitt.syncwich.ui.common.IconTextButton
import dev.pschmitt.syncwich.ui.common.MainActionButton
import dev.pschmitt.syncwich.ui.common.RoundActionButton
import dev.pschmitt.syncwich.ui.common.SearchField
import dev.pschmitt.syncwich.ui.common.StatusPill
import java.time.LocalDate
import java.time.format.TextStyle
import kotlinx.coroutines.delay

/** Tonight's dinner on a coloured page of its own, with its picture as a plate in the corner. */
@Composable
internal fun TonightHero(
    plan: TonightPlan,
    serverUrl: String,
    isSyncing: Boolean,
    notice: SyncNotice?,
    isPlanning: Boolean,
    onMealClick: (String, String) -> Unit,
    onCookClick: (String, String) -> Unit,
    onPick: () -> Unit,
    onSettingsClick: () -> Unit,
    onSyncNoticeClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val dinner = plan.dinner
    val container = if (dinner == null) colors.tertiaryContainer else colors.primaryContainer
    val content = if (dinner == null) colors.onTertiaryContainer else colors.onPrimaryContainer
    val recipeId = dinner?.recipeId
    val slug = dinner?.entry?.recipeSlug.orEmpty()
    val plateSize = if (dinner == null) 150.dp else 290.dp
    Surface(
        color = container,
        contentColor = content,
        shape = RoundedCornerShape(bottomStart = 36.dp, bottomEnd = 36.dp),
        modifier = Modifier.fillMaxWidth().testTag("tonight-hero"),
    ) {
        Box {
            Plate(
                imageUrl = recipeId?.let { recipeImageUrl(serverUrl, it, dinner.image) },
                size = plateSize,
                rim = content.copy(alpha = 0.14f),
                modifier =
                    Modifier.align(Alignment.TopEnd)
                        .offset(x = plateSize * 0.2f, y = -plateSize * 0.16f)
                        .then(
                            if (recipeId == null) Modifier
                            else
                                Modifier.clip(CircleShape).clickable(onClickLabel = "Open recipe") {
                                    onMealClick(recipeId, slug)
                                }
                        ),
            )
            Column(modifier = Modifier.statusBarsPadding().padding(20.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Surface(shape = CircleShape, color = container, contentColor = content) {
                        IconButton(onClick = onSettingsClick) {
                            Icon(Icons.Filled.Settings, contentDescription = "Settings")
                        }
                    }
                    notice?.let { SyncNoticePill(it, onSyncNoticeClick) }
                }
                Spacer(Modifier.height(if (dinner == null) 12.dp else 136.dp))
                Text(
                    "Tonight, ${weekday(plan.today)}",
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    dinner?.name ?: "Nothing\nplanned",
                    style = MaterialTheme.typography.displayMedium,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                    modifier =
                        Modifier.padding(top = 4.dp)
                            .then(
                                if (recipeId == null) Modifier
                                else Modifier.clickable { onMealClick(recipeId, slug) }
                            )
                            .semantics { heading() },
                )
                Spacer(Modifier.height(20.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (dinner == null || recipeId == null) {
                        MainActionButton(
                            text = if (dinner == null) "Pick something" else "Pick a recipe",
                            icon = Icons.AutoMirrored.Filled.MenuBook,
                            onClick = onPick,
                            enabled = !isPlanning,
                            container = content,
                            content = container,
                            modifier = Modifier.weight(1f),
                        )
                    } else {
                        val time = dinner.totalTime?.takeIf(String::isNotBlank)?.let(::shortTime)
                        MainActionButton(
                            text = if (time == null) "Cook" else "Cook, $time",
                            icon = Icons.Filled.PlayArrow,
                            onClick = { onCookClick(recipeId, slug) },
                            container = content,
                            content = container,
                            modifier = Modifier.weight(1f),
                        )
                        RoundActionButton(
                            icon = Icons.Filled.SwapHoriz,
                            contentDescription = "Swap for another recipe",
                            onClick = onPick,
                            enabled = !isPlanning,
                        )
                    }
                }
            }
            if (isSyncing || isPlanning) {
                LinearProgressIndicator(
                    color = content,
                    trackColor = Color.Transparent,
                    modifier =
                        Modifier.align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(3.dp)
                            .semantics { contentDescription = "Updating" },
                )
            }
        }
    }
}

/** A round picture on a plate, or an empty plate without one. */
@Composable
internal fun Plate(imageUrl: String?, size: Dp, rim: Color, modifier: Modifier = Modifier) {
    val rimWidth = size * 0.055f
    Box(
        contentAlignment = Alignment.Center,
        modifier =
            modifier
                .size(size)
                .background(MaterialTheme.colorScheme.surfaceContainerLowest, CircleShape)
                .border(rimWidth, rim, CircleShape)
                .padding(rimWidth),
    ) {
        if (imageUrl != null) {
            AsyncImage(
                model = imageUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(size).clip(CircleShape),
            )
        } else if (size < LARGE_PLATE) {
            // The large one is partly behind the status bar, whose icons would run into this.
            Icon(
                Icons.Filled.Restaurant,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.outline,
                modifier = Modifier.size(size * 0.35f),
            )
        }
    }
}

private val LARGE_PLATE = 100.dp

@Composable
private fun SyncNoticePill(notice: SyncNotice, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val (icon, container, content) =
        when (notice.kind) {
            SyncNoticeKind.FIX -> Triple(Icons.Filled.Warning, colors.error, colors.onError)
            SyncNoticeKind.WAITING ->
                Triple(Icons.Filled.Schedule, colors.secondary, colors.onSecondary)
            SyncNoticeKind.OLD ->
                Triple(Icons.Filled.CloudOff, colors.inverseSurface, colors.inverseOnSurface)
        }
    StatusPill(notice.text, icon, container, content, onClick = onClick)
}

@Composable
internal fun ShoppingHintRow(hint: ShoppingHint, onClick: () -> Unit, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.medium,
        color = colors.inverseSurface,
        contentColor = colors.inverseOnSurface,
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.heightIn(min = 56.dp).padding(horizontal = 18.dp),
        ) {
            Icon(Icons.Filled.ShoppingCart, contentDescription = null)
            Text(
                hint.text,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
        }
    }
}

@Composable
private fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.titleLarge,
        modifier = modifier.semantics { heading() },
    )
}

@Composable
internal fun CookedLately(
    recipes: List<RecipeSummaryEntity>,
    serverUrl: String,
    today: LocalDate,
    enabled: Boolean,
    onPlan: (RecipeSummaryEntity) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        SectionTitle("Cooked lately", Modifier.padding(bottom = 8.dp))
        recipes.forEach { recipe ->
            RecipePickRow(recipe, serverUrl, today, enabled, "Plan for tonight") { onPlan(recipe) }
        }
    }
}

@Composable
private fun RecipePickRow(
    recipe: RecipeSummaryEntity,
    serverUrl: String,
    today: LocalDate,
    enabled: Boolean,
    actionLabel: String,
    onClick: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        modifier =
            Modifier.fillMaxWidth()
                .clip(MaterialTheme.shapes.medium)
                .clickable(enabled = enabled, onClickLabel = actionLabel, onClick = onClick)
                .padding(vertical = 6.dp),
    ) {
        Plate(
            imageUrl = recipeImageUrl(serverUrl, recipe.id, recipe.image),
            size = 60.dp,
            rim = MaterialTheme.colorScheme.outlineVariant,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(recipe.name, style = MaterialTheme.typography.titleMedium)
            cookedLatelyText(recipe, today)?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.padding(end = 4.dp))
    }
}

@Composable
internal fun RestOfTheWeek(
    plan: TonightPlan,
    enabled: Boolean,
    onMealClick: (String, String) -> Unit,
    onPick: (LocalDate) -> Unit,
    onMealPlanClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionTitle("Rest of the week", Modifier.weight(1f))
            IconTextButton("Meal plan", Icons.Filled.CalendarMonth, onMealPlanClick)
        }
        plan.days.forEach { day ->
            val label = if (day.date == plan.today) "Today" else weekday(day.date, TextStyle.SHORT)
            if (day.meals.isEmpty()) {
                DayRow(
                    label = label,
                    text = "Pick something",
                    muted = true,
                    icon = Icons.Filled.Add,
                    enabled = enabled,
                    actionLabel = "Pick a recipe for ${weekday(day.date)}",
                    onClick = { onPick(day.date) },
                )
            }
            day.meals.forEachIndexed { index, meal ->
                val recipeId = meal.recipeId
                DayRow(
                    label = if (index == 0) label else "",
                    text = meal.name,
                    muted = false,
                    icon = null,
                    enabled = true,
                    actionLabel = if (recipeId == null) "Open meal plan" else "Open recipe",
                    onClick = {
                        if (recipeId == null) onMealPlanClick()
                        else onMealClick(recipeId, meal.entry.recipeSlug.orEmpty())
                    },
                )
            }
        }
    }
}

@Composable
private fun DayRow(
    label: String,
    text: String,
    muted: Boolean,
    icon: androidx.compose.ui.graphics.vector.ImageVector?,
    enabled: Boolean,
    actionLabel: String,
    onClick: () -> Unit,
) {
    Column {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier =
                Modifier.fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .clickable(enabled = enabled, onClickLabel = actionLabel, onClick = onClick),
        ) {
            Text(
                label,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.width(60.dp),
            )
            Text(
                text,
                style = MaterialTheme.typography.bodyLarge,
                color =
                    if (muted) MaterialTheme.colorScheme.onSurfaceVariant
                    else LocalContentColor.current,
                modifier = Modifier.weight(1f).padding(vertical = 8.dp),
            )
            icon?.let { Icon(it, contentDescription = null, modifier = Modifier.padding(4.dp)) }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

/** All cached recipes with a search field; works offline, only saving the choice needs Mealie. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MealPickerSheet(
    title: String,
    recipes: List<RecipeSummaryEntity>,
    serverUrl: String,
    today: LocalDate,
    onPick: (RecipeSummaryEntity) -> Unit,
    onRemove: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val shown =
        remember(recipes, query) {
            recipes.filter { it.name.contains(query.trim(), ignoreCase = true) }
        }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(modifier = Modifier.fillMaxHeight(0.92f).padding(horizontal = 20.dp)) {
            SectionTitle(title)
            onRemove?.let {
                IconTextButton("Take it off the plan", Icons.Filled.EventBusy, it)
            }
            SearchField(
                value = query,
                onValueChange = { query = it },
                placeholder = "Search recipes",
                modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
            )
            if (shown.isEmpty()) {
                Text(
                    if (recipes.isEmpty()) "No recipes are saved on this phone yet."
                    else "No recipe is called that.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
                items(shown, key = { it.id }) { recipe ->
                    RecipePickRow(recipe, serverUrl, today, true, "Plan this recipe") {
                        onPick(recipe)
                    }
                }
            }
        }
    }
}

@Composable
internal fun PlanMessageBar(
    message: PlanMessage,
    onAction: () -> Unit,
    onTimeout: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LaunchedEffect(message) {
        delay(PLAN_MESSAGE_MILLIS)
        onTimeout()
    }
    val undo = message.action is PlanAction.Undo
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.inverseSurface,
        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
        shadowElevation = 6.dp,
        modifier = modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 18.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        ) {
            Text(
                message.text,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onAction) {
                Icon(
                    if (undo) Icons.AutoMirrored.Filled.Undo else Icons.Filled.Refresh,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.inversePrimary,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    if (undo) "Undo" else "Retry",
                    color = MaterialTheme.colorScheme.inversePrimary,
                )
            }
        }
    }
}

private const val PLAN_MESSAGE_MILLIS = 8_000L
