package dev.pschmitt.syncwich.data.backup

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteDatabaseLockedException
import android.database.sqlite.SQLiteException
import androidx.sqlite.db.SupportSQLiteDatabase
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.pschmitt.syncwich.data.db.AppDatabase
import dev.pschmitt.syncwich.data.db.upgradeStatements
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.delay
import timber.log.Timber

/** The offline cache could not be copied completely, so no backup was written. */
class BackupIncompleteException :
    IOException("Syncwich is still using its offline data. No backup was made. Try again shortly.")

/** Copies the offline cache, unsent changes included, to a file and back. */
@Singleton
class CacheDatabaseBackup
@Inject
constructor(
    private val database: AppDatabase,
    @ApplicationContext private val context: Context,
) {
    /**
     * Copies the database to [target] with everything that was written before this call.
     *
     * The newest writes are in the write-ahead log, not in the database file. So the log is emptied
     * into the file first, and the file is copied inside a write transaction: nothing can be
     * written while that runs. Something may still be written between the two steps, which shows as
     * a log that is not empty; then both are done again. [copy] is only replaced in tests.
     */
    suspend fun copyTo(target: File, copy: (File, File) -> Unit = ::copyFile) {
        repeat(MAX_ATTEMPTS) { attempt ->
            if (attempt > 0) delay(RETRY_DELAY_MILLIS)
            try {
                if (emptyLog() && copyIfLogIsEmpty(target, copy)) return
            } catch (error: SQLiteDatabaseLockedException) {
                Timber.w(error, "The database is in use, trying to copy it again")
            }
        }
        throw BackupIncompleteException()
    }

    /** Returns false when a reader or writer kept part of the log from being moved. */
    private fun emptyLog(): Boolean =
        // Android runs a query when its cursor is first read, so the row has to be read.
        database.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(TRUNCATE)").use {
            it.moveToFirst() && it.getInt(CHECKPOINT_BUSY_COLUMN) == 0
        }

    private fun copyIfLogIsEmpty(target: File, copy: (File, File) -> Unit): Boolean {
        val source = context.getDatabasePath(checkNotNull(database.openHelper.databaseName))
        val db = database.openHelper.writableDatabase
        db.beginTransactionNonExclusive()
        try {
            if (File("${source.path}-wal").length() > 0) return false
            copy(source, target)
            return true
        } finally {
            db.endTransaction()
        }
    }

    /**
     * Brings the unpacked temporary copy [sourceFile] up to date and tells whether it holds a
     * complete cache. Up to 1.0.12 the export missed whatever was still in the write-ahead log,
     * which could be everything. Changes nothing on this phone.
     */
    fun prepare(sourceFile: File): Boolean =
        try {
            open(sourceFile).use { source ->
                if (source.version > AppDatabase.SCHEMA_VERSION) throw newerBackup()
                val upgrade = upgradeStatements(source.version)
                if (upgrade == null || !isIntact(source)) return false
                upgrade.forEach(source::execSQL)
                hasAllTables(source)
            }
        } catch (error: SQLiteException) {
            Timber.w(error, "The offline cache in the backup is unusable")
            false
        }

    /**
     * Replaces the cache with the one in the [prepared][prepare] file. When that fails, everything
     * stays as it was and the result is false.
     *
     * Foreign keys stay on: switching them off would have to reach the very connection that writes,
     * which Android's connection pool does not promise. Instead, parents are written before their
     * children, and an insert never replaces a row, which would delete that row's children.
     */
    fun restoreFrom(sourceFile: File): Boolean =
        try {
            open(sourceFile).use { source ->
                // Through Room, so that open screens notice the new content.
                database.runInTransaction {
                    val target = database.openHelper.writableDatabase
                    TABLES.asReversed().forEach { table -> target.execSQL("DELETE FROM `$table`") }
                    TABLES.forEach { table -> copyTable(source, target, table) }
                }
            }
            true
        } catch (error: SQLiteException) {
            Timber.w(error, "The offline cache in the backup could not be restored")
            false
        }

    /** The error handler does nothing, because Android's default one deletes the file. */
    private fun open(file: File): SQLiteDatabase =
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE) {}

    private fun isIntact(source: SQLiteDatabase): Boolean =
        source.rawQuery("PRAGMA quick_check(1)", null).use {
            it.moveToFirst() && it.getString(0) == "ok"
        }

    private fun hasAllTables(source: SQLiteDatabase): Boolean {
        val available = mutableSetOf<String>()
        source.rawQuery("SELECT name FROM sqlite_master WHERE type='table'", null).use { cursor ->
            while (cursor.moveToNext()) available += cursor.getString(0)
        }
        return available.containsAll(TABLES)
    }

    private fun copyTable(source: SQLiteDatabase, target: SupportSQLiteDatabase, table: String) {
        source.rawQuery("SELECT * FROM `$table`", null).use { cursor ->
            val columns = cursor.columnNames
            while (cursor.moveToNext()) {
                val values = ContentValues(columns.size)
                columns.forEachIndexed { index, column ->
                    when (cursor.getType(index)) {
                        Cursor.FIELD_TYPE_NULL -> values.putNull(column)
                        Cursor.FIELD_TYPE_INTEGER -> values.put(column, cursor.getLong(index))
                        Cursor.FIELD_TYPE_FLOAT -> values.put(column, cursor.getDouble(index))
                        Cursor.FIELD_TYPE_BLOB -> values.put(column, cursor.getBlob(index))
                        else -> values.put(column, cursor.getString(index))
                    }
                }
                target.insert(table, SQLiteDatabase.CONFLICT_ABORT, values)
            }
        }
    }

    internal companion object {
        const val MAX_ATTEMPTS = 5
        const val RETRY_DELAY_MILLIS = 200L
        const val CHECKPOINT_BUSY_COLUMN = 0

        /** Every table of [AppDatabase], parents before the tables that refer to them. */
        val TABLES =
            listOf(
                "recipe_summaries",
                "recipe_details",
                "recipe_actions",
                "recipe_timeline_events",
                "recipe_step_progress",
                "categories",
                "tags",
                "cookbooks",
                "foods",
                "tools",
                "units",
                "labels",
                "recipe_automations",
                "recipe_category_cross_refs",
                "recipe_tag_cross_refs",
                "recipe_tool_cross_refs",
                "recipe_food_cross_refs",
                "recipe_cookbook_cross_refs",
                "shopping_lists",
                "shopping_list_items",
                "meal_plan_entries",
                "loaded_content",
            )

        fun copyFile(source: File, target: File) {
            source.copyTo(target, overwrite = true)
        }
    }
}
