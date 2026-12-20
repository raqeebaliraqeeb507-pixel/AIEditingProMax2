package com.aiediting.promax2.data

import android.content.Context
import org.json.JSONArray

/** Persists projects as a JSON array in SharedPreferences. Small, dependency-free, good enough for a foundation. */
class ProjectRepository(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences("projects_store", Context.MODE_PRIVATE)

    @Synchronized
    fun loadAll(): List<Project> {
        val raw = prefs.getString(KEY, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { arr.getJSONObject(it).toProject() }
        }.getOrDefault(emptyList()).sortedByDescending { it.updatedAt }
    }

    @Synchronized
    fun get(id: String): Project? = loadAll().firstOrNull { it.id == id }

    @Synchronized
    fun upsert(project: Project) {
        val others = loadAll().filter { it.id != project.id }
        persist(others + project)
    }

    @Synchronized
    fun delete(id: String) {
        persist(loadAll().filter { it.id != id })
    }

    @Synchronized
    fun rename(id: String, newName: String) {
        val p = get(id) ?: return
        upsert(p.copy(name = newName, updatedAt = System.currentTimeMillis()))
    }

    private fun persist(list: List<Project>) {
        val arr = JSONArray()
        list.forEach { arr.put(it.toJson()) }
        prefs.edit().putString(KEY, arr.toString()).apply()
    }

    private companion object {
        const val KEY = "projects_json"
    }
}
