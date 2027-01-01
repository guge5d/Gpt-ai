package dev.apkworkbench.runtime.store

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import dev.apkworkbench.runtime.engine.SandboxSessionConfig
import dev.apkworkbench.runtime.engine.SandboxSessionState
import dev.apkworkbench.runtime.model.*
import org.json.JSONObject

data class StoredSandboxSession(
    val sessionId: String,
    val packageName: String,
    val apkSha256: String,
    val state: SandboxSessionState,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long,
    val networkEnabled: Boolean
)

data class StoredAnalysisSnapshot(
    val artifactSha256: String, val displayName: String, val report: String,
    val entries: List<String>, val endpoints: List<String>, val updatedAtEpochMs: Long
)

/** Dependency-free SQLite evidence store. All SQL values are parameter-bound. */
class RuntimeEventDatabase(context: Context) :
    SQLiteOpenHelper(context.applicationContext, "runtime_sandbox.db", null, 2) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE sessions (
            session_id TEXT PRIMARY KEY NOT NULL, package_name TEXT NOT NULL,
            apk_sha256 TEXT NOT NULL, state TEXT NOT NULL,
            created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL,
            network_enabled INTEGER NOT NULL)""")
        db.execSQL("""CREATE TABLE events (
            id TEXT PRIMARY KEY NOT NULL, session_id TEXT NOT NULL,
            timestamp_ms INTEGER NOT NULL, category TEXT NOT NULL, action TEXT NOT NULL,
            package_name TEXT, process_id INTEGER, thread_id INTEGER, subject TEXT,
            attributes_json TEXT NOT NULL, collector TEXT NOT NULL,
            coverage TEXT NOT NULL, confidence TEXT NOT NULL, note TEXT,
            FOREIGN KEY(session_id) REFERENCES sessions(session_id) ON DELETE CASCADE)""")
        db.execSQL("CREATE INDEX idx_events_session_time ON events(session_id, timestamp_ms)")
        db.execSQL("CREATE INDEX idx_events_category ON events(session_id, category)")
        db.execSQL("""CREATE TABLE analysis_snapshots (
            artifact_sha256 TEXT PRIMARY KEY NOT NULL, display_name TEXT NOT NULL,
            report TEXT NOT NULL, entries_json TEXT NOT NULL, endpoints_json TEXT NOT NULL,
            updated_at INTEGER NOT NULL)""")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) db.execSQL("""CREATE TABLE IF NOT EXISTS analysis_snapshots (
            artifact_sha256 TEXT PRIMARY KEY NOT NULL, display_name TEXT NOT NULL,
            report TEXT NOT NULL, entries_json TEXT NOT NULL, endpoints_json TEXT NOT NULL,
            updated_at INTEGER NOT NULL)""")
    }

    fun saveAnalysisSnapshot(artifactSha256: String, displayName: String, report: String,
        entries: List<String>, endpoints: List<String>, now: Long = System.currentTimeMillis()) {
        require(artifactSha256.matches(Regex("[0-9a-fA-F]{64}"))) { "Invalid SHA-256 digest" }
        val values = ContentValues().apply {
            put("artifact_sha256", artifactSha256.lowercase()); put("display_name", displayName)
            put("report", report); put("entries_json", org.json.JSONArray(entries).toString())
            put("endpoints_json", org.json.JSONArray(endpoints).toString()); put("updated_at", now)
        }
        writableDatabase.insertWithOnConflict("analysis_snapshots", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun getAnalysisSnapshot(artifactSha256: String): StoredAnalysisSnapshot? {
        require(artifactSha256.matches(Regex("[0-9a-fA-F]{64}"))) { "Invalid SHA-256 digest" }
        readableDatabase.query("analysis_snapshots", null, "artifact_sha256 = ?",
            arrayOf(artifactSha256.lowercase()), null, null, null, "1").use { c ->
            if (!c.moveToFirst()) return null
            fun readArray(column: String): List<String> {
                val a = org.json.JSONArray(c.getString(c.getColumnIndexOrThrow(column)))
                return List(a.length()) { i -> a.optString(i) }
            }
            return StoredAnalysisSnapshot(c.getString(c.getColumnIndexOrThrow("artifact_sha256")),
                c.getString(c.getColumnIndexOrThrow("display_name")), c.getString(c.getColumnIndexOrThrow("report")),
                readArray("entries_json"), readArray("endpoints_json"), c.getLong(c.getColumnIndexOrThrow("updated_at")))
        }
    }

    fun createSession(config: SandboxSessionConfig, now: Long = System.currentTimeMillis()) {
        val values = ContentValues().apply {
            put("session_id", config.sessionId)
            put("package_name", config.target.packageName)
            put("apk_sha256", config.target.apkSha256)
            put("state", SandboxSessionState.CREATED.name)
            put("created_at", now)
            put("updated_at", now)
            put("network_enabled", if (config.networkEnabled) 1 else 0)
        }
        writableDatabase.insertOrThrow("sessions", null, values)
    }

    fun updateSessionState(id: String, state: SandboxSessionState, now: Long = System.currentTimeMillis()) {
        val values = ContentValues().apply { put("state", state.name); put("updated_at", now) }
        check(writableDatabase.update("sessions", values, "session_id = ?", arrayOf(id)) == 1) {
            "Unknown sandbox session: $id"
        }
    }

    fun insertEvent(event: RuntimeEvent) {
        val attributes = JSONObject()
        event.attributes.forEach { (key, value) -> attributes.put(key, value) }
        val values = ContentValues().apply {
            put("id", event.id); put("session_id", event.sessionId)
            put("timestamp_ms", event.timestampEpochMs); put("category", event.category.name)
            put("action", event.action); put("package_name", event.packageName)
            event.processId?.let { put("process_id", it) }
            event.threadId?.let { put("thread_id", it) }
            put("subject", event.subject); put("attributes_json", attributes.toString())
            put("collector", event.collector); put("coverage", event.coverage.name)
            put("confidence", event.confidence.name); put("note", event.note)
        }
        writableDatabase.insertOrThrow("events", null, values)
    }

    fun listSessions(limit: Int = 100): List<StoredSandboxSession> {
        require(limit in 1..1000)
        val result = mutableListOf<StoredSandboxSession>()
        readableDatabase.query("sessions", null, null, null, null, null, "created_at DESC", limit.toString()).use { c ->
            while (c.moveToNext()) result += StoredSandboxSession(
                c.getString(c.getColumnIndexOrThrow("session_id")),
                c.getString(c.getColumnIndexOrThrow("package_name")),
                c.getString(c.getColumnIndexOrThrow("apk_sha256")),
                SandboxSessionState.valueOf(c.getString(c.getColumnIndexOrThrow("state"))),
                c.getLong(c.getColumnIndexOrThrow("created_at")),
                c.getLong(c.getColumnIndexOrThrow("updated_at")),
                c.getInt(c.getColumnIndexOrThrow("network_enabled")) != 0
            )
        }
        return result
    }

    fun listEvents(sessionId: String, limit: Int = 5000): List<RuntimeEvent> {
        require(limit in 1..20000)
        val result = mutableListOf<RuntimeEvent>()
        readableDatabase.query("events", null, "session_id = ?", arrayOf(sessionId),
            null, null, "timestamp_ms ASC", limit.toString()).use { c ->
            while (c.moveToNext()) {
                val json = JSONObject(c.getString(c.getColumnIndexOrThrow("attributes_json")))
                val attributes = buildMap {
                    val keys = json.keys()
                    while (keys.hasNext()) { val key = keys.next(); put(key, json.optString(key)) }
                }
                val processIndex = c.getColumnIndexOrThrow("process_id")
                val threadIndex = c.getColumnIndexOrThrow("thread_id")
                result += RuntimeEvent(
                    id = c.getString(c.getColumnIndexOrThrow("id")),
                    sessionId = sessionId,
                    timestampEpochMs = c.getLong(c.getColumnIndexOrThrow("timestamp_ms")),
                    category = RuntimeEventCategory.valueOf(c.getString(c.getColumnIndexOrThrow("category"))),
                    action = c.getString(c.getColumnIndexOrThrow("action")),
                    packageName = c.getString(c.getColumnIndexOrThrow("package_name")),
                    processId = if (c.isNull(processIndex)) null else c.getInt(processIndex),
                    threadId = if (c.isNull(threadIndex)) null else c.getLong(threadIndex),
                    subject = c.getString(c.getColumnIndexOrThrow("subject")),
                    attributes = attributes,
                    collector = c.getString(c.getColumnIndexOrThrow("collector")),
                    coverage = ObservationCoverage.valueOf(c.getString(c.getColumnIndexOrThrow("coverage"))),
                    confidence = ObservationConfidence.valueOf(c.getString(c.getColumnIndexOrThrow("confidence"))),
                    note = c.getString(c.getColumnIndexOrThrow("note"))
                )
            }
        }
        return result
    }

    fun deleteSession(sessionId: String) {
        writableDatabase.beginTransaction()
        try {
            writableDatabase.delete("events", "session_id = ?", arrayOf(sessionId))
            writableDatabase.delete("sessions", "session_id = ?", arrayOf(sessionId))
            writableDatabase.setTransactionSuccessful()
        } finally { writableDatabase.endTransaction() }
    }
}