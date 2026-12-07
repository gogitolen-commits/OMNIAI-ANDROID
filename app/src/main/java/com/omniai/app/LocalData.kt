package com.omniai.app

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

internal const val GUEST = "local"

internal enum class CloudTable(val path: String) {
    PREFERENCES("preferences"),
    CONVERSATIONS("conversations"),
    MESSAGES("messages"),
    MEMORIES("memories"),
    COMMANDS("commands"),
    AUTOMATIONS("automations"),
    REMINDERS("reminders"),
    DOCUMENTS("documents"),
    ACTION_LOGS("action_logs");

    val isChat get() = this == CONVERSATIONS || this == MESSAGES
    fun id(data: JSONObject) = checkedId(data.getString(if (this == PREFERENCES) "user_id" else "id"))
}

internal data class LocalRow(
    val owner: String,
    val table: CloudTable,
    val id: String,
    val data: JSONObject,
    val revision: String,
    val pending: Boolean,
    val deleted: Boolean,
    val knownRemote: Boolean = false
)

internal class LocalData(context: Context) : SQLiteOpenHelper(context, "omniai.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE cloud_rows (
                owner TEXT NOT NULL, table_name TEXT NOT NULL, row_id TEXT NOT NULL,
                data TEXT NOT NULL, revision TEXT NOT NULL, pending INTEGER NOT NULL, deleted INTEGER NOT NULL,
                known_remote INTEGER NOT NULL,
                PRIMARY KEY(owner, table_name, row_id)
            )
        """.trimIndent())
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    private fun Cursor.row() = LocalRow(
        getString(0), CloudTable.valueOf(getString(1)), getString(2), JSONObject(getString(3)),
        getString(4), getInt(5) == 1, getInt(6) == 1, getInt(7) == 1
    )

    private fun read(db: SQLiteDatabase, where: String, vararg args: String): List<LocalRow> =
        db.rawQuery("SELECT owner,table_name,row_id,data,revision,pending,deleted,known_remote FROM cloud_rows WHERE $where",
            args).use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(cursor.row())
            }
        }

    fun get(owner: String, table: CloudTable, id: String): LocalRow? =
        read(readableDatabase, "owner=? AND table_name=? AND row_id=? AND deleted=0", owner, table.name, id).firstOrNull()

    fun list(owner: String, table: CloudTable): List<LocalRow> =
        read(readableDatabase, "owner=? AND table_name=? AND deleted=0", owner, table.name)
            .sortedWith(compareByDescending<LocalRow> { it.data.optString("created_at") }.thenByDescending { it.id })

    fun pending(owner: String, table: CloudTable): List<LocalRow> =
        read(readableDatabase, "owner=? AND table_name=? AND pending=1", owner, table.name)
            .sortedBy { it.data.optString("created_at") }

    fun change(owner: String, table: CloudTable, id: String, data: JSONObject): LocalRow =
        LocalRow(owner, table, id, data, newId(), owner != GUEST, false).also { putAll(listOf(it)) }

    fun putAll(rows: List<LocalRow>) = transaction { db ->
        rows.forEach { row ->
            val old = read(db, "owner=? AND table_name=? AND row_id=?", row.owner, row.table.name, row.id).firstOrNull()
            save(db, row.copy(knownRemote = old?.knownRemote ?: false), SQLiteDatabase.CONFLICT_REPLACE)
        }
    }

    fun remove(row: LocalRow) = transaction { db ->
        if (row.table == CloudTable.CONVERSATIONS) {
            read(db, "owner=? AND table_name=?", row.owner, CloudTable.MESSAGES.name)
                .filter { it.data.optString("conversation_id") == row.id }
                .forEach { delete(db, it) }
        }
        if (row.owner == GUEST) delete(db, row)
        else save(db, row.copy(revision = newId(), pending = true, deleted = true), SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun synced(row: LocalRow) {
        val args = arrayOf(row.owner, row.table.name, row.id, row.revision)
        val where = "owner=? AND table_name=? AND row_id=? AND revision=?"
        if (row.deleted) writableDatabase.delete("cloud_rows", where, args)
        else transaction { db ->
            db.update("cloud_rows", ContentValues().apply { put("pending", 0) }, where, args)
            db.update("cloud_rows", ContentValues().apply { put("known_remote", 1) },
                "owner=? AND table_name=? AND row_id=?", args.copyOfRange(0, 3))
        }
    }

    fun reconcile(owner: String, table: CloudTable, remote: List<JSONObject>) = transaction { db ->
        db.delete("cloud_rows", "owner=? AND table_name=? AND pending=0", arrayOf(owner, table.name))
        remote.forEach { data ->
            if (data.optString("user_id") == owner) {
                save(db, LocalRow(owner, table, table.id(data), data, newId(), false, false, true),
                    SQLiteDatabase.CONFLICT_IGNORE)
            }
        }
    }

    private fun save(db: SQLiteDatabase, row: LocalRow, conflict: Int) {
        val values = ContentValues().apply {
            put("owner", row.owner)
            put("table_name", row.table.name)
            put("row_id", row.id)
            put("data", row.data.toString())
            put("revision", row.revision)
            put("pending", if (row.pending) 1 else 0)
            put("deleted", if (row.deleted) 1 else 0)
            put("known_remote", if (row.knownRemote) 1 else 0)
        }
        check(db.insertWithOnConflict("cloud_rows", null, values, conflict) != -1L ||
            conflict == SQLiteDatabase.CONFLICT_IGNORE)
    }

    private fun delete(db: SQLiteDatabase, row: LocalRow) {
        db.delete("cloud_rows", "owner=? AND table_name=? AND row_id=?", arrayOf(row.owner, row.table.name, row.id))
    }

    private inline fun transaction(block: (SQLiteDatabase) -> Unit) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            block(db)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }
}

internal data class SettingsData(
    val language: String = "fr",
    val memory: Boolean = false,
    val chat: Boolean = false,
    val voice: Boolean = false
) {
    fun encode() = JSONObject().put("language", language).put("memory_enabled", memory)
        .put("cloud_sync_enabled", chat).put("voice_enabled", voice)

    companion object {
        fun decode(data: JSONObject?) = SettingsData(data?.optString("language", "fr") ?: "fr",
            data?.optBoolean("memory_enabled") ?: false, data?.optBoolean("cloud_sync_enabled") ?: false,
            data?.optBoolean("voice_enabled") ?: false)
    }
}

internal fun newId() = UUID.randomUUID().toString()

internal fun checkedId(value: String): String {
    require(runCatching { UUID.fromString(value).toString() == value }.getOrDefault(false))
    return value
}

internal fun timestamp(date: Date = Date()): String =
    SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("UTC")
    }.format(date)

internal fun rowData(id: String = newId()) = JSONObject().put("id", id).put("created_at", timestamp())

internal fun localRow(owner: String, table: CloudTable, data: JSONObject) =
    LocalRow(owner, table, data.getString("id"), data, newId(), owner != GUEST, false)
