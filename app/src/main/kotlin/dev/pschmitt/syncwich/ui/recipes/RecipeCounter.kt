package dev.pschmitt.syncwich.ui.recipes

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddShoppingCart
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.pschmitt.syncwich.data.api.dto.RecipeDetailDto
import dev.pschmitt.syncwich.data.db.entity.ShoppingListEntity
import dev.pschmitt.syncwich.ui.common.MainActionButton
import dev.pschmitt.syncwich.ui.common.RoundActionButton
import dev.pschmitt.syncwich.ui.home.monthName
import dev.pschmitt.syncwich.ui.home.parseMealieDate
import java.time.LocalDate
import kotlinx.coroutines.delay

/** An icon button that stays readable on top of a picture. */
@Composable
internal fun BarButton(
    onClick: () -> Unit,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = Modifier.padding(horizontal = 4.dp),
    ) {
        IconButton(onClick = onClick, enabled = enabled, content = content)
    }
}

/** Amount and ingredient in two columns, so amounts can be read down the page. */
@Composable
internal fun AmountText(line: AmountLine, style: TextStyle, amountWidth: Dp) {
    Row {
        Text(
            line.amount.orEmpty(),
            style = style,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.widthIn(min = amountWidth, max = amountWidth * 1.6f),
        )
        Text(line.name, style = style, modifier = Modifier.padding(start = 8.dp).weight(1f))
    }
}

/** "35 minutes. Made twice, last in October."; null when nothing is known. */
internal fun recipeSummaryLine(
    totalTime: String?,
    cooked: CookingHistory,
    lastMade: String?,
    today: LocalDate,
): String? {
    val last = cooked.dates.firstOrNull() ?: lastMade?.let(::parseMealieDate)
    val month = last?.let { monthName(it, today) }
    val made =
        when {
            month == null -> null
            !cooked.isComplete || cooked.dates.isEmpty() -> "Last made in $month."
            cooked.dates.size == 1 -> "Made once, in $month."
            cooked.dates.size == 2 -> "Made twice, last in $month."
            else -> "Made ${cooked.dates.size} times, last in $month."
        }
    val time = totalTime?.trim()?.trimEnd('.')?.takeIf(String::isNotEmpty)?.let { "$it." }
    return listOfNotNull(time, made).joinToString(" ").takeIf(String::isNotEmpty)
}

@Composable
internal fun RecipeHeading(
    recipe: RecipeDetailDto,
    cooked: CookingHistory,
    servings: Double,
    onServingsChange: (Double) -> Unit,
) {
    Column(modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp)) {
        Text(
            recipe.name,
            style = MaterialTheme.typography.displaySmall,
            modifier = Modifier.semantics { heading() },
        )
        recipeSummaryLine(recipe.totalTime, cooked, recipe.lastMade, LocalDate.now())?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
        if (recipe.recipeIngredient.isNotEmpty()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.padding(vertical = 14.dp),
            ) {
                Text(
                    servingsLabel(recipe.recipeServings, servings),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                )
                RoundActionButton(
                    icon = Icons.Filled.Remove,
                    contentDescription = "Fewer",
                    enabled = servings > 1,
                    size = 50.dp,
                    onClick = { onServingsChange((servings - 1).coerceAtLeast(1.0)) },
                )
                RoundActionButton(
                    icon = Icons.Filled.Add,
                    contentDescription = "More",
                    enabled = servings < MAX_SERVINGS,
                    size = 50.dp,
                    onClick = { onServingsChange((servings + 1).coerceAtMost(MAX_SERVINGS)) },
                )
            }
            HorizontalDivider(color = LocalContentColor.current.copy(alpha = 0.18f))
        }
    }
}

@Composable
internal fun RecipeActionBar(
    recipe: RecipeDetailDto,
    message: String?,
    onMessageShown: () -> Unit,
    onCookClick: () -> Unit,
    onShoppingClick: () -> Unit,
) {
    val canCook = recipe.recipeInstructions.isNotEmpty()
    val canShop = recipe.recipeIngredient.isNotEmpty()
    if (!canCook && !canShop) return
    val page = MaterialTheme.colorScheme.secondaryContainer
    val onPage = MaterialTheme.colorScheme.onSecondaryContainer
    Surface(color = page, contentColor = onPage) {
        Column(
            modifier =
                Modifier.navigationBarsPadding().padding(horizontal = 20.dp, vertical = 12.dp)
        ) {
            if (message != null) {
                LaunchedEffect(message) {
                    delay(MESSAGE_MILLIS)
                    onMessageShown()
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier =
                        Modifier.padding(bottom = 10.dp).semantics {
                            liveRegion = LiveRegionMode.Polite
                        },
                ) {
                    Icon(Icons.Filled.Check, contentDescription = null)
                    Text(message, style = MaterialTheme.typography.titleMedium)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (canCook) {
                    MainActionButton(
                        text = "Start cooking",
                        icon = Icons.Filled.PlayArrow,
                        onClick = onCookClick,
                        container = onPage,
                        content = page,
                        modifier = Modifier.weight(1f),
                    )
                }
                if (canShop) {
                    RoundActionButton(
                        icon = Icons.Filled.AddShoppingCart,
                        contentDescription = "Add ingredients to shopping",
                        onClick = onShoppingClick,
                    )
                }
            }
        }
    }
}

private const val MESSAGE_MILLIS = 5_000L

/** Every ingredient ticked at first; what is at home can be unticked. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AddToShoppingSheet(
    items: List<String>,
    lists: List<ShoppingListEntity>,
    onAdd: (ShoppingListEntity, List<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    var left by remember { mutableStateOf(emptySet<Int>()) }
    var listId by remember { mutableStateOf<String?>(null) }
    val list = lists.firstOrNull { it.id == listId } ?: lists.firstOrNull()
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(modifier = Modifier.padding(horizontal = 20.dp).testTag("add-to-shopping")) {
            Text(
                "What do you need to buy?",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { heading() },
            )
            if (list == null) {
                Text(
                    "There is no shopping list on this phone yet. Create one in Mealie, then " +
                        "refresh the Shopping page.",
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.padding(vertical = 16.dp),
                )
                return@Column
            }
            if (lists.size > 1) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    lists.forEach { option ->
                        FilterChip(
                            selected = option.id == list.id,
                            onClick = { listId = option.id },
                            label = { Text(option.name) },
                            leadingIcon = {
                                Icon(
                                    if (option.id == list.id) Icons.Filled.Check
                                    else Icons.Filled.ShoppingCart,
                                    contentDescription = null,
                                )
                            },
                        )
                    }
                }
            }
            LazyColumn(modifier = Modifier.weight(1f, fill = false).padding(top = 8.dp)) {
                itemsIndexed(items) { index, item ->
                    val checked = index !in left
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier =
                            Modifier.fillMaxWidth()
                                .toggleable(checked, role = Role.Checkbox) {
                                    left = if (it) left - index else left + index
                                }
                                .heightIn(min = 50.dp),
                    ) {
                        Checkbox(checked = checked, onCheckedChange = null)
                        Text(item, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
            val chosen = items.filterIndexed { index, _ -> index !in left }
            MainActionButton(
                text = "Add ${chosen.size} to ${list.name}",
                icon = Icons.Filled.AddShoppingCart,
                onClick = { onAdd(list, chosen) },
                enabled = chosen.isNotEmpty(),
                container = MaterialTheme.colorScheme.primary,
                content = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
            )
        }
    }
}
