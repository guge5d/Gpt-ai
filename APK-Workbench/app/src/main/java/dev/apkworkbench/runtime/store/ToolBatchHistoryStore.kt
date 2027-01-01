package dev.apkworkbench.runtime.store

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONObject

data class StoredToolBatch(
    val batchId: String,
    val format: String,
    val requestJson: String,
    val status: String,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long,
    val callCount: Int,
    val completedCount: Int,
    val resultJson: String?,
    val artifactSha256: String?,
    val sessionId: String?
)

data class StoredToolCall(
    val batchId: String,
    val ordinal: Int,
    val callId: String,
    val toolName: String,
    val argumentsJson: String,
    val status: String,
    val resultJson: String?,
    val error: String?
)

/**
 * Durable execution journal for user-reviewed, read-only AI tool batches.
 * RUNNING calls are recovered as PENDING after process death; no call is
 * automatically executed during recovery.
 */
class ToolBatchHistoryStore(context: Context) :
    SQLiteOpenHelper(context.applicationContext, "tool_batch_history.db", null, 2) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE tool_batches (
            batch_id TEXT PRIMARY KEY NOT NULL,
            format TEXT NOT NULL,
            request_json TEXT NOT NULL,
            status TEXT NOT NULL,
            created_at INTEGER NOT NULL,
            updated_at INTEGER NOT NULL,
            call_count INTEGER NOT NULL,
            completed_count INTEGER NOT NULL DEFAULT 0,
            result_json TEXT,
            artifact_sha256 TEXT,
            session_id TEXT
        )""")
        db.execSQL("""CREATE TABLE tool_batch_calls (
            batch_id TEXT NOT NULL,
            ordinal INTEGER NOT NULL,
            call_id TEXT NOT NULL,
            tool_name TEXT NOT NULL,
            arguments_json TEXT NOT NULL,
            status TEXT NOT NULL,
            result_json TEXT,
            error TEXT,
            updated_at INTEGER NOT NULL,
            PRIMARY KEY(batch_id, ordinal),
            FOREIGN KEY(batch_id) REFERENCES tool_batches(batch_id) ON DELETE CASCADE
        )""")
        db.execSQL("CREATE INDEX idx_tool_batches_updated ON tool_batches(updated_at DESC)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE tool_batches ADD COLUMN artifact_sha256 TEXT")
            db.execSQL("ALTER TABLE tool_batches ADD COLUMN session_id TEXT")
        }
    }

    fun createBatch(
        batchId: String,
        format: String,
        requestJson: String,
        calls: List<Pair<String, Pair<String, String>>>,
        artifactSha256: String? = null,
        sessionId: String? = null,
        now: Long = System.currentTimeMillis()
    ) {
        require(batchId.isNotBlank())
        require(calls.size in 1..100)
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.insertOrThrow("tool_batches", null, ContentValues().apply {
                put("batch_id", batchId)
                put("format", format)
                put("request_json", requestJson)
                put("status", "RUNNING")
                put("created_at", now)
                put("updated_at", now)
                put("call_count", calls.size)
                put("completed_count", 0)
                put("artifact_sha256", artifactSha256)
                put("session_id", sessionId)
            })
            calls.forEachIndexed { index, item ->
                db.insertOrThrow("tool_batch_calls", null, ContentValues().apply {
                    put("batch_id", batchId)
                    put("ordinal", index)
                    put("call_id", item.first)
                    put("tool_name", item.second.first)
                    put("arguments_json", item.second.second)
                    put("status", "PENDING")
                    put("updated_at", now)
                })
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun listBatches(limit: Int = 20): List<StoredToolBatch> {
        require(limit in 1..100)
        val result = mutableListOf<StoredToolBatch>()
        readableDatabase.query("tool_batches", null, null, null, null, null,
            "updated_at DESC, batch_id DESC", limit.toString()).use { c ->
            while (c.moveToNext()) result += StoredToolBatch(
                c.getString(c.getColumnIndexOrThrow("batch_id")),
                c.getString(c.getColumnIndexOrThrow("format")),
                c.getString(c.getColumnIndexOrThrow("request_json")),
                c.getString(c.getColumnIndexOrThrow("status")),
                c.getLong(c.getColumnIndexOrThrow("created_at")),
                c.getLong(c.getColumnIndexOrThrow("updated_at")),
                c.getInt(c.getColumnIndexOrThrow("call_count")),
                c.getInt(c.getColumnIndexOrThrow("completed_count")),
                c.getString(c.getColumnIndexOrThrow("result_json")),
                c.getString(c.getColumnIndexOrThrow("artifact_sha256")),
                c.getString(c.getColumnIndexOrThrow("session_id"))
            )
        }
        return result
    }

    fun listCalls(batchId: String): List<StoredToolCall> {
        val result = mutableListOf<StoredToolCall>()
        readableDatabase.query("tool_batch_calls", null, "batch_id = ?", arrayOf(batchId),
            null, null, "ordinal ASC").use { c ->
            while (c.moveToNext()) result += StoredToolCall(
                c.getString(c.getColumnIndexOrThrow("batch_id")),
                c.getInt(c.getColumnIndexOrThrow("ordinal")),
                c.getString(c.getColumnIndexOrThrow("call_id")),
                c.getString(c.getColumnIndexOrThrow("tool_name")),
                c.getString(c.getColumnIndexOrThrow("arguments_json")),
                c.getString(c.getColumnIndexOrThrow("status")),
                c.getString(c.getColumnIndexOrThrow("result_json")),
                c.getString(c.getColumnIndexOrThrow("error"))
            )
        }
        return result
    }

    fun markCallRunning(batchId: String, ordinal: Int, now: Long = System.currentTimeMillis()) {
        updateCall(batchId, ordinal, "RUNNING", null, null, now)
        updateBatchTimestamp(batchId, now)
    }

    fun completeCall(batchId: String, ordinal: Int, resultJson: String, now: Long = System.currentTimeMillis()) {
        updateCall(batchId, ordinal, "SUCCEEDED", resultJson, null, now)
        updateBatchTimestamp(batchId, now)
    }

    fun failCall(batchId: String, ordinal: Int, error: String, now: Long = System.currentTimeMillis()) {
        updateCall(batchId, ordinal, "FAILED", null, error.take(4000), now)
        updateBatchTimestamp(batchId, now)
    }

    fun finishBatch(batchId: String, resultJson: String, now: Long = System.currentTimeMillis()) {
        val calls = listCalls(batchId)
        val succeeded = calls.count { it.status == "SUCCEEDED" }
        val pending = calls.any { it.status == "PENDING" || it.status == "RUNNING" }
        val status = when {
            pending -> "INTERRUPTED"
            succeeded == calls.size -> "COMPLETED"
            succeeded > 0 -> "PARTIAL"
            else -> "FAILED"
        }
        writableDatabase.update("tool_batches", ContentValues().apply {
            put("status", status)
            put("completed_count", succeeded)
            put("result_json", resultJson)
            put("updated_at", now)
        }, "batch_id = ?", arrayOf(batchId))
    }

    fun recoverInterruptedBatches(now: Long = System.currentTimeMillis()) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.execSQL("UPDATE tool_batch_calls SET status = 'PENDING', updated_at = ? WHERE status = 'RUNNING'", arrayOf(now))
            db.execSQL("""UPDATE tool_batches SET status = 'INTERRUPTED', updated_at = ?
                WHERE status = 'RUNNING'""", arrayOf(now))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun updateCall(
        batchId: String, ordinal: Int, status: String,
        resultJson: String?, error: String?, now: Long
    ) {
        val values = ContentValues().apply {
            put("status", status)
            put("result_json", resultJson)
            put("error", error)
            put("updated_at", now)
        }
        check(writableDatabase.update("tool_batch_calls", values,
            "batch_id = ? AND ordinal = ?", arrayOf(batchId, ordinal.toString())) == 1) {
            "Unknown tool batch call: $batchId/$ordinal"
        }
    }

    private fun updateBatchTimestamp(batchId: String, now: Long) {
        writableDatabase.update("tool_batches", ContentValues().apply { put("updated_at", now) },
            "batch_id = ?", arrayOf(batchId))
    }
}
