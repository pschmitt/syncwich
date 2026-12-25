package dev.pschmitt.syncwich.ui.home

import dev.pschmitt.syncwich.data.api.dto.RecipeIngredientDto
import dev.pschmitt.syncwich.data.db.entity.MealPlanEntryEntity
import dev.pschmitt.syncwich.data.db.entity.RecipeSummaryEntity
import dev.pschmitt.syncwich.data.db.entity.ShoppingListItemEntity
import dev.pschmitt.syncwich.sync.SyncStatus
import dev.pschmitt.syncwich.sync.SyncStatusState
import dev.pschmitt.syncwich.sync.UNREACHABLE_MESSAGE
import dev.pschmitt.syncwich.ui.recipes.foodKey
import dev.pschmitt.syncwich.ui.recipes.ingredientLine
import dev.pschmitt.syncwich.ui.recipes.isSameFood
import dev.pschmitt.syncwich.ui.recipes.splitAmount
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/** One meal of the plan. A meal without a recipe only has the title it was given in Mealie. */
data class PlannedMeal(
    val entry: MealPlanEntryEntity,
    val name: String,
    val image: String?,
    val totalTime: String?,
) {
    val recipeId: String?
        get() = entry.recipeId
}

data class PlannedDay(val date: LocalDate, val meals: List<PlannedMeal>)

data class TonightPlan(
    val today: LocalDate = LocalDate.now(),
    val dinner: PlannedMeal? = null,
    /** From today on, without tonight's dinner; today is left out when it holds nothing else. */
    val days: List<PlannedDay> = emptyList(),
)

private val MEAL_ORDER = listOf("dinner", "side", "lunch", "breakfast", "snack", "drink", "dessert")

/** The days to show under tonight: the rest of the calendar week, but never fewer than three. */
internal fun lastPlannedDay(today: LocalDate): LocalDate {
    val sunday = today.plusDays((DayOfWeek.SUNDAY.value - today.dayOfWeek.value).toLong())
    return maxOf(sunday, today.plusDays(MIN_DAYS_AHEAD))
}

private const val MIN_DAYS_AHEAD = 3L

internal fun tonightPlan(
    today: LocalDate,
    entries: List<MealPlanEntryEntity>,
    recipes: List<RecipeSummaryEntity>,
): TonightPlan {
    val recipesById = recipes.associateBy { it.id }
    val mealsByDate =
        entries
            .sortedWith(
                compareBy(
                    { entry -> MEAL_ORDER.indexOf(entry.entryType).let { if (it < 0) 99 else it } },
                    { it.recipeId == null },
                    { it.id },
                )
            )
            .map { entry ->
                val recipe = entry.recipeId?.let(recipesById::get)
                PlannedMeal(
                    entry = entry,
                    name =
                        listOf(recipe?.name, entry.recipeName, entry.title, entry.text)
                            .firstOrNull { !it.isNullOrBlank() } ?: "Untitled meal",
                    image = recipe?.image ?: entry.recipeImage,
                    totalTime = recipe?.totalTime,
                )
            }
            .groupBy { it.entry.date }
    val dinner =
        mealsByDate[today.toString()].orEmpty().firstOrNull {
            it.entry.entryType == "dinner"
        }
    val days =
        generateSequence(today) { it.plusDays(1) }
            .takeWhile { it <= lastPlannedDay(today) }
            .map { date ->
                PlannedDay(date, mealsByDate[date.toString()].orEmpty() - setOfNotNull(dinner))
            }
            .filter { it.date != today || it.meals.isNotEmpty() }
            .toList()
    return TonightPlan(today, dinner, days)
}

/** What is still to buy, and the list to open for it. */
data class ShoppingHint(val count: Int, val listId: String, val forTonight: Boolean) {
    val text: String
        get() {
            val things = if (count == 1) "1 thing" else "$count things"
            return if (forTonight) "$things missing for tonight" else "$things left to buy"
        }
}

/**
 * Unticked shopping items that tonight's recipe needs; without any, everything that is left to buy.
 */
internal fun shoppingHint(
    ingredients: List<RecipeIngredientDto>,
    items: List<ShoppingListItemEntity>,
): ShoppingHint? {
    val open = items.filterNot { it.checked }
    if (open.isEmpty()) return null
    // One open item for each ingredient that has any. An item of the very same name decides over
    // similar ones: "spring onions" that are ticked off are not missing because of "onions".
    val missing =
        ingredients
            .mapNotNull { ingredientLine(it)?.name }
            .distinctBy(::foodKey)
            .mapNotNull { food ->
                val same = items.filter { foodKey(itemName(it)) == foodKey(food) }
                same
                    .ifEmpty { items.filter { isSameFood(food, itemName(it)) } }
                    .firstOrNull { !it.checked }
            }
    val counted = missing.ifEmpty { open }
    val list = counted.groupBy { it.shoppingListId }.maxBy { it.value.size }.key
    return ShoppingHint(counted.size, list, forTonight = missing.isNotEmpty())
}

private fun itemName(item: ShoppingListItemEntity) = splitAmount(item.display).name

enum class SyncNoticeKind {
    FIX,
    WAITING,
    OLD,
}

data class SyncNotice(val kind: SyncNoticeKind, val text: String)

/** Home says nothing about syncing unless something waits, is refused, or is getting old. */
internal fun syncNotice(
    status: SyncStatus,
    refused: Int,
    unsent: Int,
    nowMillis: Long,
    zone: ZoneId = ZoneId.systemDefault(),
): SyncNotice? {
    val lastSync = status.lastSyncAt
    val outdated =
        lastSync != null &&
            status.state != SyncStatusState.SYNCING &&
            nowMillis - lastSync >= Duration.ofDays(1).toMillis()
    return when {
        refused > 0 -> SyncNotice(SyncNoticeKind.FIX, "$refused to fix")
        unsent > 0 -> SyncNotice(SyncNoticeKind.WAITING, "$unsent waiting")
        outdated ->
            SyncNotice(
                SyncNoticeKind.OLD,
                "From " +
                    dayName(
                        Instant.ofEpochMilli(lastSync).atZone(zone).toLocalDate(),
                        Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate(),
                    ),
            )
        else -> null
    }
}

/**
 * The error Home shows. Being offline is normal and saved data keeps working, so that is only said
 * after the user asked for a refresh, or when nothing was ever loaded.
 */
internal fun homeErrorMessage(status: SyncStatus, userAsked: Boolean): String? =
    status.errorMessage?.takeIf {
        it != UNREACHABLE_MESSAGE || userAsked || status.lastSyncAt == null
    }

private fun dayName(date: LocalDate, today: LocalDate): String =
    when {
        date == today.minusDays(1) -> "yesterday"
        date > today.minusDays(7) -> weekday(date)
        else -> date.format(DateTimeFormatter.ofPattern("d MMMM", Locale.ENGLISH))
    }

internal fun weekday(date: LocalDate, style: TextStyle = TextStyle.FULL): String =
    date.dayOfWeek.getDisplayName(style, Locale.ENGLISH)

/** "1 hour, made on Sunday"; null when neither the time nor the last cooking is known. */
internal fun cookedLatelyText(recipe: RecipeSummaryEntity, today: LocalDate): String? {
    val made = recipe.lastMade?.let(::parseMealieDate)?.let { madeText(it, today) }
    return listOfNotNull(recipe.totalTime?.takeIf(String::isNotBlank)?.let(::shortTime), made)
        .joinToString(", ")
        .takeIf(String::isNotEmpty)
        ?.replaceFirstChar(Char::uppercase)
}

internal fun madeText(date: LocalDate, today: LocalDate): String =
    when {
        date >= today -> "made today"
        date == today.minusDays(1) -> "made yesterday"
        date > today.minusDays(7) -> "made on ${weekday(date)}"
        date > today.minusDays(14) -> "made last week"
        else -> "made in ${monthName(date, today)}"
    }

/** "October", with the year once that is not this year. */
internal fun monthName(date: LocalDate, today: LocalDate): String {
    val month = date.month.getDisplayName(TextStyle.FULL, Locale.ENGLISH)
    return if (date.year == today.year) month else "$month ${date.year}"
}

/** Mealie sends dates with and without a time zone. */
internal fun parseMealieDate(value: String): LocalDate? =
    runCatching {
            OffsetDateTime.parse(value).atZoneSameInstant(ZoneId.systemDefault()).toLocalDate()
        }
        .recoverCatching { LocalDateTime.parse(value).toLocalDate() }
        .recoverCatching { LocalDate.parse(value) }
        .getOrNull()

/** Mealie's free-text time, short enough for a button: "35 minutes" is "35 min". */
internal fun shortTime(time: String): String =
    time.trim().replace(Regex("""\s*(?:minutes?|minuten?)\b""", RegexOption.IGNORE_CASE), " min")
