package dev.pschmitt.syncwich.data.backup

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import androidx.room.Room
import androidx.room.RoomDatabase.JournalMode
import dev.pschmitt.syncwich.data.db.AppDatabase
import dev.pschmitt.syncwich.data.db.entity.LoadedContentEntity
import dev.pschmitt.syncwich.data.db.entity.ShoppingListEntity
import dev.pschmitt.syncwich.data.db.entity.ShoppingListItemEntity
import dev.pschmitt.syncwich.data.repository.AccountRepository
import dev.pschmitt.syncwich.data.repository.RecipeHistoryRepository
import dev.pschmitt.syncwich.data.repository.UnsentChangesRepository
import dev.pschmitt.syncwich.data.settings.NavigationBarCacheAvailability
import dev.pschmitt.syncwich.data.settings.NavigationBarCacheState
import dev.pschmitt.syncwich.data.settings.SettingsRepository
import dev.pschmitt.syncwich.ui.settings.restoredMessage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Whole backup files, written and restored with the real database and settings. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class BackupRestoreTest {

    @get:Rule val folder = TemporaryFolder()

    private lateinit var database: AppDatabase
    private lateinit var settings: SettingsRepository
    private lateinit var account: AccountRepository
    private lateinit var backup: BackupManager

    private val context: Application
        get() = RuntimeEnvironment.getApplication()

    private val synced = item("synced")
    private val unsent = item("unsent").copy(createPending = true)

    @Before
    fun open() = runBlocking {
        FakeAndroidKeyStore.install()
        database =
            Room.databaseBuilder(context, AppDatabase::class.java, "syncwich.db")
                .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                .allowMainThreadQueries()
                .build()
        settings = SettingsRepository(context)
        account =
            AccountRepository(settings, database, RecipeHistoryRepository(context, Json.Default))
        backup =
            BackupManager(
                settings,
                CacheDatabaseBackup(database, context),
                account,
                UnsentChangesRepository(
                    database.shoppingListDao(),
                    database.recipeActionDao(),
                    database.recipeTimelineEventDao(),
                ),
                object : NavigationBarCacheAvailability {
                    override val state = flowOf(NavigationBarCacheState())
                },
                context,
            )
        account.signOut()
    }

    @After fun close() = database.close()

    private fun item(id: String) =
        ShoppingListItemEntity(id, LIST, "Item $id", null, checked = false, position = 0)

    /** A signed-in phone that finished a sync, with [items] on its shopping list. */
    private suspend fun usePhone(server: String, vararg items: ShoppingListItemEntity) {
        account.signOut()
        settings.save(server, "token of $server")
        settings.setDeveloperMode(server == BACKED_UP)
        settings.recordInitialSyncSuccess()
        database.shoppingListDao().upsertLists(listOf(ShoppingListEntity(LIST, "Food", null)))
        database.shoppingListDao().upsertItems(items.toList())
        database.loadedContentDao().markLoaded(listOf(LoadedContentEntity("shopping-list:$LIST")))
    }

    private suspend fun items() = database.shoppingListDao().getItems(LIST).toSet()

    private suspend fun listLoaded() =
        database.loadedContentDao().observeLoadedCount(listOf("shopping-list:$LIST")).first() == 1

    /** The backup of a phone that has [synced] and [unsent] on its list. */
    private suspend fun backedUp(): ByteArray {
        usePhone(BACKED_UP, synced, unsent)
        val output = ByteArrayOutputStream()
        shadowOf(context.contentResolver).registerOutputStream(URI, output)
        backup.write(URI, password = null, includeCache = true)
        account.signOut()
        return output.toByteArray()
    }

    /** Changes the database inside [archive], and the version the manifest gives for it. */
    private fun withDatabase(archive: ByteArray, version: Int, change: (File) -> Unit): ByteArray {
        val output = ByteArrayOutputStream()
        ZipInputStream(ByteArrayInputStream(BackupCrypto.decode(archive, null))).use { from ->
            ZipOutputStream(output).use { to ->
                while (true) {
                    val entry = from.nextEntry ?: break
                    var bytes = from.readBytes()
                    if (entry.name == "cache/syncwich.db") {
                        val file = folder.newFile().apply { writeBytes(bytes) }
                        change(file)
                        bytes = file.readBytes()
                    }
                    if (entry.name == "manifest.json") {
                        val text = bytes.decodeToString()
                        val current = "\"roomSchemaVersion\":${AppDatabase.SCHEMA_VERSION}"
                        assertTrue(text, text.contains(current))
                        bytes =
                            text.replace(current, "\"roomSchemaVersion\":$version").toByteArray()
                    }
                    to.putNextEntry(ZipEntry(entry.name))
                    to.write(bytes)
                    to.closeEntry()
                }
            }
        }
        return BackupCrypto.encode(output.toByteArray(), null)
    }

    private fun sql(file: File, vararg statements: String) =
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            db.rawQuery("PRAGMA journal_mode=DELETE", null).use { it.moveToFirst() }
            statements.forEach(db::execSQL)
        }

    /** As 1.0.12 wrote it when everything was still in the write-ahead log. */
    private suspend fun backupWithEmptyDatabase() =
        withDatabase(backedUp(), version = 14) { file ->
            file.delete()
            SQLiteDatabase.openOrCreateDatabase(file, null).use {
                it.execSQL("CREATE TABLE gone (id INTEGER)")
                it.execSQL("DROP TABLE gone")
                assertEquals(0, it.version)
            }
            assertTrue(file.length() > 0)
        }

    private suspend fun restore(archive: ByteArray, loseUnsentChanges: Boolean = false) =
        backup.run {
            shadowOf(context.contentResolver)
                .registerInputStream(URI, ByteArrayInputStream(archive))
            restore(URI, password = null, loseUnsentChanges)
        }

    private suspend fun assertConnectionAndSettingsRestored() {
        assertEquals(BACKED_UP, settings.credentials.value.serverUrl)
        assertEquals("token of $BACKED_UP", settings.credentials.value.apiToken)
        assertTrue(settings.developerMode.first())
    }

    @Test
    fun `an empty database in a 1_0_12 backup does not stop the rest`() = runBlocking {
        val result = restore(backupWithEmptyDatabase())

        assertEquals(RestoredOfflineData.Missing, result.offlineData)
        assertConnectionAndSettingsRestored()
        assertEquals(emptySet<ShoppingListItemEntity>(), items())
        // So the first sync runs, and says why.
        assertFalse(settings.initialSyncCompleted.first())
        assertNull(settings.lastSyncAt.first())
        assertTrue(backup.offlineDataMissing.value)
        assertTrue(restoredMessage(result).contains("wasn't in the backup and is loaded again"))
    }

    @Test
    fun `without a usable database the data of the same server stays, unsent changes too`() =
        runBlocking {
            val archive = backupWithEmptyDatabase()
            usePhone(BACKED_UP, unsent)
            val lastSyncAt = settings.lastSyncAt.first()

            val result = restore(archive)

            assertEquals(RestoredOfflineData.Kept, result.offlineData)
            assertConnectionAndSettingsRestored()
            assertEquals(setOf(unsent), items())
            assertTrue(settings.initialSyncCompleted.first())
            assertEquals(lastSyncAt, settings.lastSyncAt.first())
        }

    @Test
    fun `a damaged or incomplete database is skipped`() = runBlocking {
        val archive = backedUp()
        val damaged = withDatabase(archive, version = 16) { it.writeBytes(ByteArray(5000) { 7 }) }
        val incomplete = withDatabase(archive, version = 16) { sql(it, "DROP TABLE foods") }
        val tooOld = withDatabase(archive, version = 9) { sql(it, "PRAGMA user_version=9") }

        listOf(damaged, incomplete, tooOld).forEach {
            account.signOut()
            assertEquals(RestoredOfflineData.Missing, restore(it).offlineData)
            assertConnectionAndSettingsRestored()
        }
    }

    @Test
    fun `a complete v14 database is upgraded and restored`() = runBlocking {
        val archive =
            withDatabase(backedUp(), version = 14) { file ->
                sql(
                    file,
                    // Items added offline came with v15.
                    "DELETE FROM shopping_list_items WHERE createPending = 1",
                    "ALTER TABLE shopping_list_items DROP COLUMN createPending",
                    "ALTER TABLE shopping_list_items DROP COLUMN createAttempted",
                    "ALTER TABLE shopping_list_items DROP COLUMN deletePending",
                    "ALTER TABLE shopping_list_items DROP COLUMN syncError",
                    "DROP TABLE loaded_content",
                    "ALTER TABLE recipe_timeline_events DROP COLUMN syncError",
                    "PRAGMA user_version=14",
                )
            }

        val result = restore(archive)

        assertEquals(RestoredOfflineData.FromBackup, result.offlineData)
        assertConnectionAndSettingsRestored()
        assertEquals(setOf(synced), items())
        assertTrue(listLoaded())
        assertTrue(settings.initialSyncCompleted.first())
        assertFalse(backup.offlineDataMissing.value)
    }

    @Test
    fun `a v16 backup brings everything back, unsent changes included`() = runBlocking {
        val archive = backedUp()

        val result = restore(archive)

        assertEquals(RestoredOfflineData.FromBackup, result.offlineData)
        assertConnectionAndSettingsRestored()
        assertEquals(setOf(synced, unsent), items())
        assertTrue(listLoaded())
        assertNotNull(settings.lastSyncAt.first())
    }

    @Test
    fun `files from a newer version or unreadable ones are refused and change nothing`() =
        runBlocking {
            val archive = backedUp()
            val newer = AppDatabase.SCHEMA_VERSION + 1
            val refused =
                listOf(
                    withDatabase(archive, newer) {},
                    withDatabase(archive, 16) { sql(it, "PRAGMA user_version=$newer") },
                    archive.copyOf(archive.size / 2),
                    "not a backup".toByteArray(),
                )
            usePhone(OTHER, unsent)

            refused.forEach {
                assertThrows(BackupFormatException::class.java) {
                    runBlocking { restore(it, loseUnsentChanges = true) }
                }
                assertEquals(OTHER, settings.credentials.value.serverUrl)
                assertFalse(settings.developerMode.first())
                assertEquals(setOf(unsent), items())
            }
            // Nothing unpacked is left behind.
            assertEquals(
                emptyList<String>(),
                context.cacheDir.list().orEmpty().filter { it.startsWith("syncwich-backup-") },
            )
        }

    @Test
    fun `replacing a connection with unsent changes asks first`() = runBlocking {
        val archives = listOf(backedUp(), backupWithEmptyDatabase())

        archives.forEach { archive ->
            usePhone(OTHER, unsent)

            val question =
                assertThrows(BackupLosesChangesException::class.java) {
                    runBlocking { restore(archive) }
                }
            assertEquals(1, question.unsentChanges.shopping)
            assertEquals(OTHER, settings.credentials.value.serverUrl)
            assertEquals(setOf(unsent), items())

            restore(archive, loseUnsentChanges = true)
            assertConnectionAndSettingsRestored()
        }
        // The last backup had no offline data, and that of the other server must not stay.
        assertEquals(emptySet<ShoppingListItemEntity>(), items())
    }

    private companion object {
        const val LIST = "list"
        const val BACKED_UP = "https://backed-up.example"
        const val OTHER = "https://other.example"
        val URI: Uri = Uri.parse("content://backup/file")
    }
}
