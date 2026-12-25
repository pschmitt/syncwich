package dev.pschmitt.syncwich.ui.recipes

import dev.pschmitt.syncwich.data.api.dto.RecipeIngredientDto
import dev.pschmitt.syncwich.data.api.dto.RecipeInstructionDto
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.abs
import kotlin.math.floor
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/** An ingredient or shopping item as "how much" and "of what"; [amount] is null when unknown. */
data class AmountLine(val amount: String?, val name: String)

private val VULGAR_FRACTIONS =
    mapOf(
        '⅛' to 1.0 / 8,
        '¼' to 1.0 / 4,
        '⅓' to 1.0 / 3,
        '⅜' to 3.0 / 8,
        '½' to 1.0 / 2,
        '⅝' to 5.0 / 8,
        '⅔' to 2.0 / 3,
        '¾' to 3.0 / 4,
        '⅞' to 7.0 / 8,
    )

private val FRACTION_CHARS = VULGAR_FRACTIONS.keys.joinToString("")

private val NUMBER =
    """(?:\d+\s+\d+/\d+|\d+/\d+|\d+[.,]\d+|\d+\s?[$FRACTION_CHARS]|\d+|[$FRACTION_CHARS])"""

/** Units people write in front of an ingredient, in English and German. */
private val UNITS =
    listOf(
            "kilograms?|kilogramm|kg|grams?|gramm|gr?|mg",
            "millilit(?:er|re)s?|ml|centilit(?:er|re)s?|cl|dl|lit(?:er|re)s?|l",
            "tablespoons?|tbsps?|tbs|teaspoons?|tsps?|el|tl|cups?|tassen?",
            "pounds?|lbs?|ounces?|oz|pints?|quarts?|gallons?",
            "bunch(?:es)?|bund|cans?|tins?|dosen?|jars?|glas|gläser|packs?|packets?|packages?|pkg",
            "packung(?:en)?|pck|päckchen|bottles?|flaschen?|bags?|boxe?s?|becher",
            "cloves?|zehen?|pinch(?:es)?|prisen?|slices?|scheiben?|sticks?|sprigs?|zweige?",
            "heads?|pieces?|stücke?|stk|handfuls?",
        )
        .joinToString("|")

private val LEADING_AMOUNT =
    Regex(
        """^\s*($NUMBER)(?:\s*[-–]\s*($NUMBER))?(?:\s*($UNITS)\.?(?=\s))?\s+(?:of\s+)?(\S.*)$""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )

/** Splits "600 g potatoes" into "600 g" and "potatoes", its numbers multiplied by [factor]. */
fun splitAmount(text: String, factor: Double = 1.0): AmountLine {
    val match = LEADING_AMOUNT.matchEntire(text) ?: return AmountLine(null, text.trim())
    val (from, to, unit, name) = match.destructured
    fun scaled(number: String) =
        if (factor == 1.0) number else formatAmount(parseAmount(number) * factor)
    val range = if (to.isEmpty()) scaled(from) else "${scaled(from)}–${scaled(to)}"
    return AmountLine(listOf(range, unit).filter { it.isNotEmpty() }.joinToString(" "), name.trim())
}

private fun parseAmount(text: String): Double =
    text.trim().split(Regex("""\s+|(?=[$FRACTION_CHARS])""")).sumOf { part ->
        when {
            part.isEmpty() -> 0.0
            part.length == 1 && part[0] in VULGAR_FRACTIONS -> VULGAR_FRACTIONS.getValue(part[0])
            '/' in part -> {
                val (top, bottom) = part.split('/').map(String::toDouble)
                if (bottom == 0.0) 0.0 else top / bottom
            }
            else -> part.replace(',', '.').toDouble()
        }
    }

/** Kitchen notation: "1½" rather than "1.5", and no more digits than a scale can show. */
fun formatAmount(value: Double): String {
    if (value >= 100) return BigDecimal(value).setScale(0, RoundingMode.HALF_UP).toPlainString()
    val whole = floor(value).toLong()
    val rest = value - whole
    if (rest < FRACTION_TOLERANCE && whole > 0) return whole.toString()
    if (1 - rest < FRACTION_TOLERANCE) return (whole + 1).toString()
    VULGAR_FRACTIONS.entries
        .firstOrNull { abs(it.value - rest) < FRACTION_TOLERANCE }
        ?.let {
            return if (whole == 0L) it.key.toString() else "$whole${it.key}"
        }
    return BigDecimal(value).setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
}

private const val FRACTION_TOLERANCE = 0.01

/**
 * One ingredient for [factor] times the recipe, or null for a line without any text. Structured
 * ingredients use Mealie's own quantity; for free text the leading number is read from the text.
 */
fun ingredientLine(ingredient: RecipeIngredientDto, factor: Double = 1.0): AmountLine? {
    val food = ingredient.food?.name?.takeIf(String::isNotBlank)
    if (food == null) {
        val text =
            listOf(ingredient.display, ingredient.note, ingredient.originalText).firstOrNull {
                !it.isNullOrBlank()
            } ?: return null
        return splitAmount(text, factor)
    }
    val quantity = (ingredient.quantity ?: 0.0) * factor
    val amount =
        listOfNotNull(
                quantity.takeIf { it > 0 }?.let(::formatAmount),
                unitLabel(ingredient.unit, plural = quantity > 1),
            )
            .joinToString(" ")
            .takeIf(String::isNotEmpty)
    val name = ingredient.food.pluralName?.takeIf { quantity > 1 && it.isNotBlank() } ?: food
    val note = ingredient.note?.takeIf(String::isNotBlank)
    return AmountLine(amount, if (note == null) name else "$name, $note")
}

private fun unitLabel(unit: JsonElement?, plural: Boolean): String? {
    val fields = unit as? JsonObject ?: return null
    fun text(key: String) =
        (fields[key] as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank)
    val abbreviated = (fields["useAbbreviation"] as? JsonPrimitive)?.booleanOrNull == true
    val singular = (if (abbreviated) text("abbreviation") else null) ?: text("name")
    val several =
        (if (abbreviated) text("pluralAbbreviation") ?: text("abbreviation") else null)
            ?: text("pluralName")
    return if (plural) several ?: singular else singular
}

/** The text sent to the shopping list, for example "400 g firm tofu". */
fun shoppingText(line: AmountLine): String = listOfNotNull(line.amount, line.name).joinToString(" ")

/** The food an ingredient is about, without its preparation: "onion, chopped" is "onion". */
internal fun foodKey(name: String): String =
    name.substringBefore(',').substringBefore('(').trim().lowercase()

private fun singular(word: String) = if (word.length > 3) word.removeSuffix("s") else word

/** "Tofu" on the list is the "firm tofu" of the recipe, and "onions" are an "onion". */
internal fun isSameFood(first: String, second: String): Boolean {
    val a = singular(foodKey(first))
    val b = singular(foodKey(second))
    if (a.isEmpty() || b.isEmpty()) return false
    return a == b || a.endsWith(" $b") || b.endsWith(" $a")
}

/**
 * The ingredients [step] needs: the ones linked to it in Mealie, or without links the ones its text
 * names.
 */
fun stepIngredients(
    step: RecipeInstructionDto,
    ingredients: List<RecipeIngredientDto>,
): List<RecipeIngredientDto> {
    val linked = step.ingredientReferences.mapNotNull { it.referenceId }.toSet()
    if (linked.isNotEmpty()) return ingredients.filter { it.referenceId in linked }
    return ingredients.filter { ingredient ->
        val key = singular(foodKey(ingredientLine(ingredient)?.name.orEmpty()))
        val noun = key.substringAfterLast(' ')
        noun.length >= MIN_NOUN_LENGTH &&
            Regex("""(?<!\p{L})${Regex.escape(noun)}(?:s|es|n|en)?(?!\p{L})""")
                .containsMatchIn(step.text.lowercase())
    }
}

private const val MIN_NOUN_LENGTH = 3

/** The people a recipe is scaled to, and what that does to its ingredients. */
fun servingsFactor(recipeServings: Double?, servings: Double): Double {
    val base = recipeServings?.takeIf { it > 0 } ?: 1.0
    return servings / base
}

/** "For 2 people", or how often the recipe is made when Mealie does not say for how many. */
fun servingsLabel(recipeServings: Double?, servings: Double): String =
    when {
        recipeServings == null || recipeServings <= 0 -> "${formatServings(servings)} × the recipe"
        servings == 1.0 -> "For 1 person"
        else -> "For ${formatServings(servings)} people"
    }

const val MAX_SERVINGS = 99.0
