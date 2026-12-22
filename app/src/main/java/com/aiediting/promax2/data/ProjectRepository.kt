package com.aiediting.promax2.data

import android.content.Context
import androidx.core.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** One atomically written JSON file per project in filesDir/projects. */
class ProjectRepository(context: Context) {

    private val app = context.applicationContext
    private val dir = File(app.filesDir, "projects").apply { mkdirs() }

    init { migrate() }

    private fun file(id: String) = AtomicFile(File(dir, "$id.json"))

    private fun read(id: String): Project? =
        runCatching { JSONObject(String(file(id).readFully())).toProject() }.getOrNull()

    private fun write(p: Project): Boolean {
        val f = file(p.id)
        val out = runCatching { f.startWrite() }.getOrNull() ?: return false
        return try {
            out.write(p.toJson().toString().toByteArray())
            f.finishWrite(out)
            true
        } catch (e: Exception) {
            f.failWrite(out)
            false
        }
    }

    /** Moves projects from the old SharedPreferences array; keeps it if anything fails. */
    private fun migrate() = synchronized(LOCK) {
        val prefs = app.getSharedPreferences("projects_store", Context.MODE_PRIVATE)
        val raw = prefs.getString("projects_json", null) ?: return@synchronized
        val ok = runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { write(arr.getJSONObject(it).toProject()) }.all { it }
        }.getOrDefault(false)
        if (ok) prefs.edit().remove("projects_json").apply()
    }

    fun loadAll(): List<Project> = synchronized(LOCK) {
        dir.list().orEmpty().map { it.removeSuffix(".bak") }.filter { it.endsWith(".json") }.distinct()
            .mapNotNull { read(it.removeSuffix(".json")) }.sortedByDescending { it.updatedAt }
    }

    fun get(id: String): Project? = synchronized(LOCK) { read(id) }

    fun upsert(project: Project) {
        synchronized(LOCK) { write(project) }
    }

    fun delete(id: String) = synchronized(LOCK) { file(id).delete() }

    fun rename(id: String, newName: String) {
        val p = get(id) ?: return
        upsert(p.copy(name = newName, updatedAt = System.currentTimeMillis()))
    }

    private companion object {
        val LOCK = Any()
    }
}
