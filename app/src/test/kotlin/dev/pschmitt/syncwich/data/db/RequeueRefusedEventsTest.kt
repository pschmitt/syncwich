package dev.pschmitt.syncwich.data.db

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class RequeueRefusedEventsTest {

    @Test
    fun `only entries the server never took go back in the queue, with their own time`() {
        val db = SQLiteDatabase.create(null)
        db.execSQL(
            "CREATE TABLE recipe_timeline_events (localId TEXT NOT NULL PRIMARY KEY, " +
                "recipeId TEXT NOT NULL, subject TEXT NOT NULL, eventType TEXT NOT NULL, " +
                "eventMessage TEXT, timestamp INTEGER NOT NULL, pending INTEGER NOT NULL, " +
                "updatedAt INTEGER NOT NULL)"
        )
        fun add(id: String, subject: String, type: String, pending: Int) =
            db.execSQL(
                "INSERT INTO recipe_timeline_events VALUES (?, 'r', ?, ?, '', 1234567, ?, 5)",
                arrayOf<Any>(id, subject, type, pending),
            )
        add("refused", "You made this", "comment", 0)
        add("waiting", "You made this", "comment", 1)
        add("server", "Ada made this", "comment", 0)
        add("system", "Recipe Created", "system", 0)

        MIGRATION_16_17_STATEMENTS.forEach(db::execSQL)

        val queued = mutableMapOf<String, Long>()
        db.rawQuery("SELECT localId, timestamp FROM recipe_timeline_events WHERE pending = 1", null)
            .use { while (it.moveToNext()) queued[it.getString(0)] = it.getLong(1) }
        assertEquals(mapOf("refused" to 1234567L, "waiting" to 1234567L), queued)
        db.close()
    }
}
