package dev.pschmitt.syncwich.ui.recipes

import dev.pschmitt.syncwich.data.api.dto.IngredientReferenceDto
import dev.pschmitt.syncwich.data.api.dto.RecipeIngredientDto
import dev.pschmitt.syncwich.data.api.dto.RecipeIngredientFoodDto
import dev.pschmitt.syncwich.data.api.dto.RecipeInstructionDto
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IngredientAmountsTest {

    @Test
    fun `an amount is split from what it is of`() {
        mapOf(
                "600 g potatoes" to AmountLine("600 g", "potatoes"),
                "400g firm tofu" to AmountLine("400 g", "firm tofu"),
                "2 onions" to AmountLine("2", "onions"),
                "2 garlic cloves" to AmountLine("2", "garlic cloves"),
                "1 bunch of spring onions" to AmountLine("1 bunch", "spring onions"),
                "1 1/2 cups rice" to AmountLine("1 1/2 cups", "rice"),
                "½ TL Salz" to AmountLine("½ TL", "Salz"),
                "2-3 Zehen Knoblauch" to AmountLine("2–3 Zehen", "Knoblauch"),
                "1,5 l milk" to AmountLine("1,5 l", "milk"),
                "Salt" to AmountLine(null, "Salt"),
                "2% milk" to AmountLine(null, "2% milk"),
                "7up" to AmountLine(null, "7up"),
            )
            .forEach { (text, expected) -> assertEquals(text, expected, splitAmount(text)) }
    }

    @Test
    fun `scaling multiplies every number of the amount and nothing else`() {
        assertEquals(AmountLine("900 g", "potatoes"), splitAmount("600 g potatoes", 1.5))
        assertEquals(AmountLine("4–6 cloves", "garlic"), splitAmount("2-3 cloves garlic", 2.0))
        assertEquals(AmountLine("3 cups", "rice"), splitAmount("1 1/2 cups rice", 2.0))
        assertEquals(AmountLine("¾ l", "milk"), splitAmount("1,5 l milk", 0.5))
        assertEquals(AmountLine(null, "Salt"), splitAmount("Salt", 3.0))
    }

    @Test
    fun `amounts read like a recipe`() {
        mapOf(
                0.5 to "½",
                1.5 to "1½",
                0.3333 to "⅓",
                2.0 to "2",
                1.999 to "2",
                0.004 to "0",
                0.15 to "0.15",
                433.33 to "433",
            )
            .forEach { (value, text) -> assertEquals(text, formatAmount(value)) }
    }

    @Test
    fun `structured ingredients use Mealie's quantity, unit and plural`() {
        val onion =
            RecipeIngredientDto(
                quantity = 1.0,
                food = RecipeIngredientFoodDto("f", "onion", "onions"),
                note = "chopped",
                display = "1 onion chopped",
            )
        assertEquals(AmountLine("1", "onion, chopped"), ingredientLine(onion))
        assertEquals(AmountLine("2", "onions, chopped"), ingredientLine(onion, 2.0))

        val oil =
            RecipeIngredientDto(
                quantity = 2.0,
                unit =
                    Json.parseToJsonElement(
                        """{"name":"tablespoon","pluralName":"tablespoons","abbreviation":"tbsp",
                        "useAbbreviation":true}"""
                    ),
                food = RecipeIngredientFoodDto("o", "neutral oil"),
            )
        assertEquals(AmountLine("2 tbsp", "neutral oil"), ingredientLine(oil))
        assertEquals("1 tbsp neutral oil", shoppingText(ingredientLine(oil, 0.5)!!))
        assertNull(ingredientLine(RecipeIngredientDto()))
    }

    @Test
    fun `the same food is found despite plural and adjectives`() {
        assertTrue(isSameFood("firm tofu", "Tofu"))
        assertTrue(isSameFood("onion, chopped", "Onions"))
        assertFalse(isSameFood("rice", "rice vinegar"))
        assertFalse(isSameFood("milk", ""))
    }

    @Test
    fun `a step shows its linked ingredients, or the ones it names`() {
        val tofu = RecipeIngredientDto(note = "400 g firm tofu", referenceId = "a")
        val rice = RecipeIngredientDto(note = "300 g cooked rice", referenceId = "b")
        val all = listOf(tofu, rice)

        assertEquals(
            listOf(rice),
            stepIngredients(
                RecipeInstructionDto(
                    text = "Fry the tofu.",
                    ingredientReferences = listOf(IngredientReferenceDto("b")),
                ),
                all,
            ),
        )
        assertEquals(
            listOf(tofu),
            stepIngredients(
                RecipeInstructionDto(text = "Fry the tofu until the price is right."),
                all,
            ),
        )
    }

    @Test
    fun `servings scale from the recipe, or count whole recipes`() {
        assertEquals(1.5, servingsFactor(4.0, 6.0), 0.0)
        assertEquals(2.0, servingsFactor(null, 2.0), 0.0)
        assertEquals("For 1 person", servingsLabel(2.0, 1.0))
        assertEquals("For 3 people", servingsLabel(2.0, 3.0))
        assertEquals("2 × the recipe", servingsLabel(0.0, 2.0))
    }
}
