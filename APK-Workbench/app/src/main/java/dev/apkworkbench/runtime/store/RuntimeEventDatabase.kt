package dev.apkworkbench.runtime.store

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import dev.apkworkbench.runtime.engine.RuntimeCaptureSelection
import dev.apkworkbench.runtime.importer.ApkCapabilityProfile
import org.json.JSONArray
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
    SQLiteOpenHelper(context.applicationContext, "runtime_sandbox.db", null, 4) {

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
        db.execSQL("""CREATE TABLE capture_selections (
            session_id TEXT PRIMARY KEY NOT NULL,
            app_lifecycle INTEGER NOT NULL, uid_network_stats INTEGER NOT NULL,
            offline_logcat_import INTEGER NOT NULL, offline_pcap_import INTEGER NOT NULL,
            guest_screen_frames INTEGER NOT NULL, java_method_calls INTEGER NOT NULL,
            native_calls INTEGER NOT NULL, file_operations INTEGER NOT NULL,
            updated_at INTEGER NOT NULL)""")
        db.execSQL("""CREATE TABLE apk_capability_profiles (
            artifact_sha256 TEXT PRIMARY KEY NOT NULL, profile_json TEXT NOT NULL,
            updated_at INTEGER NOT NULL)""")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) db.execSQL("""CREATE TABLE IF NOT EXISTS analysis_snapshots (
            artifact_sha256 TEXT PRIMARY KEY NOT NULL, display_name TEXT NOT NULL,
            report TEXT NOT NULL, entries_json TEXT NOT NULL, endpoints_json TEXT NOT NULL,
            updated_at INTEGER NOT NULL)""")
        if (oldVersion < 3) db.execSQL("""CREATE TABLE IF NOT EXISTS capture_selections (
            session_id TEXT PRIMARY KEY NOT NULL,
            app_lifecycle INTEGER NOT NULL, uid_network_stats INTEGER NOT NULL,
            offline_logcat_import INTEGER NOT NULL, offline_pcap_import INTEGER NOT NULL,
            guest_screen_frames INTEGER NOT NULL, java_method_calls INTEGER NOT NULL,
            native_calls INTEGER NOT NULL, file_operations INTEGER NOT NULL,
            updated_at INTEGER NOT NULL)""")
        if (oldVersion < 4) db.execSQL("""CREATE TABLE IF NOT EXISTS apk_capability_profiles (
            artifact_sha256 TEXT PRIMARY KEY NOT NULL, profile_json TEXT NOT NULL,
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

    fun saveApkCapabilityProfile(artifactSha256: String, profile: ApkCapabilityProfile, now: Long = System.currentTimeMillis()) {
        require(artifactSha256.matches(Regex("[0-9a-fA-F]{64}"))) { "Invalid SHA-256 digest" }
        val json = JSONObject().apply {
            put("fileSizeBytes", profile.fileSizeBytes)
            put("minSdkVersion", profile.minSdkVersion ?: JSONObject.NULL)
            put("targetSdkVersion", profile.targetSdkVersion ?: JSONObject.NULL)
            put("requestedPermissions", JSONArray(profile.requestedPermissions))
            put("activityCount", profile.activityCount)
            put("serviceCount", profile.serviceCount)
            put("receiverCount", profile.receiverCount)
            put("providerCount", profile.providerCount)
            put("dexCount", profile.dexCount)
            put("nativeLibraries", JSONArray(profile.nativeLibraries))
        }
        val values = ContentValues().apply {
            put("artifact_sha256", artifactSha256.lowercase())
            put("profile_json", json.toString())
            put("updated_at", now)
        }
        writableDatabase.insertWithOnConflict("apk_capability_profiles", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun getApkCapabilityProfile(artifactSha256: String): ApkCapabilityProfile? {
        require(artifactSha256.matches(Regex("[0-9a-fA-F]{64}"))) { "Invalid SHA-256 digest" }
        readableDatabase.query("apk_capability_profiles", arrayOf("profile_json"), "artifact_sha256 = ?",
            arrayOf(artifactSha256.lowercase()), null, null, null, "1").use { c ->
            if (!c.moveToFirst()) return null
            val json = JSONObject(c.getString(0))
            fun strings(key: String): List<String> {
                val array = json.optJSONArray(key) ?: JSONArray()
                return List(array.length()) { index -> array.optString(index) }
            }
            return ApkCapabilityProfile(
                fileSizeBytes = json.optLong("fileSizeBytes"),
                minSdkVersion = if (json.isNull("minSdkVersion")) null else json.optInt("minSdkVersion"),
                targetSdkVersion = if (json.isNull("targetSdkVersion")) null else json.optInt("targetSdkVersion"),
                requestedPermissions = strings("requestedPermissions"),
                activityCount = json.optInt("activityCount"),
                serviceCount = json.optInt("serviceCount"),
                receiverCount = json.optInt("receiverCount"),
                providerCount = json.optInt("providerCount"),
                dexCount = json.optInt("dexCount"),
                nativeLibraries = strings("nativeLibraries")
            )
        }
    }

    fun saveCaptureSelection(sessionId: String, selection: RuntimeCaptureSelection, now: Long = System.currentTimeMillis()) {
        val values = ContentValues().apply {
            put("session_id", sessionId)
            put("app_lifecycle", if (selection.appLifecycle) 1 else 0)
            put("uid_network_stats", if (selection.uidNetworkStats) 1 else 0)
            put("offline_logcat_import", if (selection.offlineLogcatImport) 1 else 0)
            put("offline_pcap_import", if (selection.offlinePcapImport) 1 else 0)
            put("guest_screen_frames", if (selection.guestScreenFrames) 1 else 0)
            put("java_method_calls", if (selection.javaMethodCalls) 1 else 0)
            put("native_calls", if (selection.nativeCalls) 1 else 0)
            put("file_operations", if (selection.fileOperations) 1 else 0)
            put("updated_at", now)
        }
        writableDatabase.insertWithOnConflict("capture_selections", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun getCaptureSelection(sessionId: String): RuntimeCaptureSelection? {
        readableDatabase.query("capture_selections", null, "session_id = ?", arrayOf(sessionId),
            null, null, null, "1").use { c ->
            if (!c.moveToFirst()) return null
            fun enabled(column: String) = c.getInt(c.getColumnIndexOrThrow(column)) != 0
            return RuntimeCaptureSelection(
                appLifecycle = enabled("app_lifecycle"),
                uidNetworkStats = enabled("uid_network_stats"),
                offlineLogcatImport = enabled("offline_logcat_import"),
                offlinePcapImport = enabled("offline_pcap_import"),
                guestScreenFrames = enabled("guest_screen_frames"),
                javaMethodCalls = enabled("java_method_calls"),
                nativeCalls = enabled("native_calls"),
                fileOperations = enabled("file_operations")
            )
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

    fun countEvents(sessionId: String): Long {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM events WHERE session_id = ?", arrayOf(sessionId)).use { c ->
            return if (c.moveToFirst()) c.getLong(0) else 0L
        }
    }

    fun listEvents(sessionId: String, limit: Int = 5000, offset: Int = 0): List<RuntimeEvent> {
        require(limit in 1..20000)
        require(offset >= 0)
        val result = mutableListOf<RuntimeEvent>()
        readableDatabase.query("events", null, "session_id = ?", arrayOf(sessionId),
            null, null, "timestamp_ms ASC, id ASC", "$limit OFFSET $offset").use { c ->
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
            writableDatabase.delete("capture_selections", "session_id = ?", arrayOf(sessionId))
            writableDatabase.delete("sessions", "session_id = ?", arrayOf(sessionId))
            writableDatabase.setTransactionSuccessful()
        } finally { writableDatabase.endTransaction() }
    }
}