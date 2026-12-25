package dev.pschmitt.syncwich.ui.shoppinglists

import dev.pschmitt.syncwich.data.db.entity.ShoppingListItemEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ShoppingTextTest {

    private fun item(checked: Boolean) =
        ShoppingListItemEntity("i", "l", "Milk", null, checked = checked, position = 0)

    @Test
    fun `a comma starts another item, but not inside a number`() {
        assertEquals(listOf("milk", "2 onions"), newItemTexts("milk, 2 onions, "))
        assertEquals(listOf("1,5 l milk"), newItemTexts("1,5 l milk"))
        assertEquals(emptyList<String>(), newItemTexts(" , "))
    }

    @Test
    fun `headline counts what is left`() {
        assertEquals("2 things left", thingsLeftText(listOf(item(false), item(false), item(true))))
        assertEquals("1 thing left", thingsLeftText(listOf(item(false))))
        assertEquals("All done", thingsLeftText(listOf(item(true))))
    }

    @Test
    fun `no offline banner while changes are known to wait`() {
        assertEquals("Offline", shoppingItemsBanner(true, "Offline", waitingCount = 0))
        assertNull(shoppingItemsBanner(true, "Offline", waitingCount = 2))
    }
}
