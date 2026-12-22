package com.aiediting.promax2.data.creator

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

private val Context.creatorStore: DataStore<Preferences> by preferencesDataStore(name = "creator_store")

private val PROFILE_KEY = stringPreferencesKey("profile")
private val MINE_KEY = stringPreferencesKey("my_templates")
private val USES_KEY = stringPreferencesKey("template_uses")

internal fun parseTemplates(raw: String?): List<Template> {
    if (raw.isNullOrEmpty()) return emptyList()
    return runCatching {
        val arr = JSONArray(raw)
        (0 until arr.length()).mapNotNull { runCatching { arr.getJSONObject(it).toTemplate() }.getOrNull() }
    }.getOrDefault(emptyList())
}

private fun serializeTemplates(list: List<Template>): String =
    JSONArray().also { a -> list.forEach { a.put(it.toJson()) } }.toString()

private fun parseUses(raw: String?): Map<String, Int> {
    if (raw.isNullOrEmpty()) return emptyMap()
    return runCatching {
        val o = JSONObject(raw)
        o.keys().asSequence().associateWith { o.getInt(it) }
    }.getOrDefault(emptyMap())
}

class LocalAccountRepository(context: Context) : AccountRepository {
    private val store = context.applicationContext.creatorStore

    override val profile: Flow<CreatorProfile?> = store.data.map { p ->
        p[PROFILE_KEY]?.let { runCatching { JSONObject(it).toProfile() }.getOrNull() }
    }

    override suspend fun saveProfile(profile: CreatorProfile) {
        store.edit { it[PROFILE_KEY] = profile.toJson().toString() }
    }

    override suspend fun setCreatorMode(enabled: Boolean) {
        store.edit { prefs ->
            val current = prefs[PROFILE_KEY]?.let { runCatching { JSONObject(it).toProfile() }.getOrNull() }
            if (current != null) prefs[PROFILE_KEY] = current.copy(isCreator = enabled).toJson().toString()
        }
    }

    override suspend fun signOut() {
        store.edit { it.remove(PROFILE_KEY) }
    }
}

class LocalTemplateRepository(context: Context) : TemplateRepository {
    private val store = context.applicationContext.creatorStore

    override fun feed(): Flow<List<Template>> = store.data.map { p ->
        val mine = parseTemplates(p[MINE_KEY])
        val extraUses = parseUses(p[USES_KEY])
        (SampleTemplates.all + mine)
            .map { it.copy(uses = it.uses + (extraUses[it.id] ?: 0)) }
            .sortedByDescending { it.uses }
    }

    override fun myTemplates(creatorId: String): Flow<List<Template>> = feed().map { list ->
        list.filter { !it.isSample && it.creatorId == creatorId }.sortedByDescending { it.createdAt }
    }

    override suspend fun publish(template: Template) {
        store.edit { p ->
            val mine = parseTemplates(p[MINE_KEY]).filter { it.id != template.id }
            p[MINE_KEY] = serializeTemplates(mine + template)
        }
    }

    override suspend fun delete(templateId: String) {
        store.edit { p ->
            p[MINE_KEY] = serializeTemplates(parseTemplates(p[MINE_KEY]).filter { it.id != templateId })
            val uses = parseUses(p[USES_KEY]) - templateId
            p[USES_KEY] = JSONObject(uses).toString()
        }
    }

    override suspend fun recordUse(templateId: String) {
        store.edit { p ->
            val uses = parseUses(p[USES_KEY]).toMutableMap()
            uses[templateId] = (uses[templateId] ?: 0) + 1
            p[USES_KEY] = JSONObject(uses as Map<*, *>).toString()
        }
    }
}

