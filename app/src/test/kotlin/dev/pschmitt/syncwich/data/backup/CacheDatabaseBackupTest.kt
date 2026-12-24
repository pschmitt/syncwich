package dev.pschmitt.syncwich.data.backup

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.room.RoomDatabase.JournalMode
import dev.pschmitt.syncwich.data.db.AppDatabase
import dev.pschmitt.syncwich.data.db.entity.LoadedContentEntity
import dev.pschmitt.syncwich.data.db.entity.RecipeActionEntity
import dev.pschmitt.syncwich.data.db.entity.ShoppingListEntity
import dev.pschmitt.syncwich.data.db.entity.ShoppingListItemEntity
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** On a real database file in WAL mode, as on a phone. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class CacheDatabaseBackupTest {

    @get:Rule val folder = TemporaryFolder()

    private lateinit var database: AppDatabase
    private lateinit var backup: CacheDatabaseBackup

    private val context: Application
        get() = RuntimeEnvironment.getApplication()

    private val dbFile: File
        get() = context.getDatabasePath(NAME)

    private val copy: File
        get() = folder.root.resolve("copy.db")

    private val synced = item("synced")
    private val added = item("added").copy(createPending = true, createAttempted = true)
    private val ticked = item("ticked").copy(checked = true, checkedPending = true)
    private val removed = item("removed").copy(deletePending = true)
    private val refused = item("refused").copy(createPending = true, syncError = "Refused")
    private val items = listOf(synced, added, ticked, removed, refused)

    @Before
    fun open() {
        database =
            Room.databaseBuilder(context, AppDatabase::class.java, NAME)
                .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                .allowMainThreadQueries()
                .build()
        backup = CacheDatabaseBackup(database, context)
    }

    @After fun close() = database.close()

    private fun item(id: String) =
        ShoppingListItemEntity(id, LIST, "Item $id", null, checked = false, position = 0)

    private suspend fun write() {
        database.shoppingListDao().upsertLists(listOf(ShoppingListEntity(LIST, "Food", null)))
        database.shoppingListDao().upsertItems(items)
        database
            .recipeActionDao()
            .upsert(RecipeActionEntity("recipe", "slug", isFavorite = true, favoritePending = true))
        database.loadedContentDao().markLoaded(listOf(LoadedContentEntity("shopping-list:$LIST")))
    }

    private fun restore() {
        assertTrue(backup.prepare(copy))
        assertTrue(backup.restoreFrom(copy))
    }

    private suspend fun assertWritten() {
        assertEquals(items.toSet(), database.shoppingListDao().getItems(LIST).toSet())
        assertEquals(true, database.recipeActionDao().observe("recipe").first()?.favoritePending)
        assertEquals(1, loadedCount())
    }

    private suspend fun loadedCount() =
        database.loadedContentDao().observeLoadedCount(listOf("shopping-list:$LIST")).first()

    @Test
    fun `the newest writes, unsent ones included, survive export and restore`() = runBlocking {
        write()
        // Otherwise this test would show nothing.
        assertTrue(File("${dbFile.path}-wal").length() > 0)

        backup.copyTo(copy)
        database.clearAllTables()
        assertEquals(0, loadedCount())
        restore()

        assertWritten()
    }

    @Test
    fun `restoring over the same list keeps its items, and foreign keys stay on`() = runBlocking {
        write()
        backup.copyTo(copy)
        database.shoppingListDao().upsertItems(listOf(item("later")))

        repeat(2) { restore() }

        assertWritten()
        assertThrows(Exception::class.java) {
            runBlocking {
                database
                    .shoppingListDao()
                    .upsertItems(listOf(item("orphan").copy(shoppingListId = "no such list")))
            }
        }
        Unit
    }

    @Test
    fun `an open screen shows the restored items`() = runBlocking {
        write()
        backup.copyTo(copy)
        database.clearAllTables()
        val emptySeen = CountDownLatch(1)
        val shown =
            async(Dispatchers.IO, CoroutineStart.DEFAULT) {
                database.shoppingListDao().observeItems(LIST).first {
                    if (it.isEmpty()) emptySeen.countDown()
                    it.isNotEmpty()
                }
            }
        assertTrue(emptySeen.await(10, TimeUnit.SECONDS))

        restore()

        assertEquals(items.size - 1, withTimeout(10_000) { shown.await() }.size)
    }

    @Test
    fun `nothing is written while the file is copied`() = runBlocking {
        write()
        val writtenDuringCopy = CountDownLatch(1)
        lateinit var writer: Thread

        backup.copyTo(copy) { source, target ->
            writer = thread {
                runBlocking { database.shoppingListDao().upsertItems(listOf(item("late"))) }
                writtenDuringCopy.countDown()
            }
            assertFalse(writtenDuringCopy.await(500, TimeUnit.MILLISECONDS))
            CacheDatabaseBackup.copyFile(source, target)
        }
        writer.join(10_000)

        // The write only had to wait, and is not in the backup.
        assertEquals(items.size + 1, database.shoppingListDao().getItems(LIST).size)
        restore()
        assertWritten()
    }

    @Test
    fun `a log that cannot be emptied fails the export instead of leaving data out`() {
        runBlocking { database.shoppingListDao().upsertLists(emptyList()) }
        SQLiteDatabase.openDatabase(
                dbFile.path,
                null,
                SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.ENABLE_WRITE_AHEAD_LOGGING,
            )
            .use { reader ->
                reader.beginTransactionReadOnly()
                reader.rawQuery("SELECT COUNT(*) FROM shopping_lists", null).use {
                    it.moveToFirst()
                }
                runBlocking { write() }

                assertThrows(BackupIncompleteException::class.java) {
                    runBlocking { backup.copyTo(copy) }
                }
                assertFalse(copy.exists())

                reader.endTransaction()
            }
        runBlocking {
            backup.copyTo(copy)
            restore()
            assertWritten()
        }
    }

    @Test
    fun `every table is part of a restore`() {
        val tables = mutableSetOf<String>()
        database.openHelper.writableDatabase
            .query(
                "SELECT name FROM sqlite_master WHERE type = 'table' " +
                    "AND name NOT IN ('android_metadata', 'room_master_table', 'sqlite_sequence')"
            )
            .use { while (it.moveToNext()) tables += it.getString(0) }

        assertEquals(tables, CacheDatabaseBackup.TABLES.toSet())
    }

    private companion object {
        const val NAME = "syncwich-test.db"
        const val LIST = "list"
    }
}
