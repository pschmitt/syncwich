package dev.pschmitt.syncwich.data.db

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UpgradeStatementsTest {

    @Test
    fun `the migrations lead up to the current version`() {
        assertEquals(AppDatabase.SCHEMA_VERSION, MIGRATIONS.last().endVersion)
        MIGRATIONS.toList().zipWithNext { a, b -> assertEquals(a.endVersion, b.startVersion) }
    }

    @Test
    fun `a backup from any migratable version can be restored`() {
        MIGRATIONS.forEach { migration ->
            assertEquals(
                true,
                upgradeStatements(migration.startVersion)?.isNotEmpty(),
            )
        }
        assertEquals(emptyList<String>(), upgradeStatements(AppDatabase.SCHEMA_VERSION))
    }

    @Test
    fun `older and newer backups are refused`() {
        assertNull(upgradeStatements(MIGRATIONS.first().startVersion - 1))
        assertNull(upgradeStatements(AppDatabase.SCHEMA_VERSION + 1))
    }
}
