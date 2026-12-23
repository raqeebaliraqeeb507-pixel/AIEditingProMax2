package com.aiediting.promax2.data.creator

import com.aiediting.promax2.data.SettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import android.content.Context
import kotlinx.coroutines.flow.Flow

/**
 * Account + creator profile. The local implementation keeps one profile on the device.
 * A Firebase implementation would wrap FirebaseAuth (uid -> profile.id) and a Firestore `creators/{uid}` doc.
 */
interface AccountRepository {
    val profile: Flow<CreatorProfile?>
    suspend fun saveProfile(profile: CreatorProfile)
    suspend fun setCreatorMode(enabled: Boolean)
    suspend fun signOut()
}

/**
 * Template Flex storage. The local implementation uses DataStore plus bundled sample templates.
 * A Firebase implementation would use Firestore `templates/{id}` + Storage for covers and fixed clips.
 */
interface TemplateRepository {
    /** Every template visible in the feed, most used first. */
    fun feed(): Flow<List<Template>>

    /** Templates published by [creatorId]. */
    fun myTemplates(creatorId: String): Flow<List<Template>>

    suspend fun publish(template: Template)
    suspend fun delete(templateId: String)

    /** Called when a user starts a project from a template. */
    suspend fun recordUse(templateId: String)
}

/**
 * The single place that decides which backend the app uses.
 * To go live: create Firebase implementations of the two interfaces and assign them in [init].
 * See docs/FIREBASE.md.
 */
object ServiceLocator {
    lateinit var accounts: AccountRepository
        private set
    lateinit var templates: TemplateRepository
        private set

    @Synchronized
    fun init(context: Context) {
        if (::accounts.isInitialized) return
        val app = context.applicationContext
        val localAccounts = LocalAccountRepository(app)
        val localTemplates = CloudTemplateRepository(LocalTemplateRepository(app), SettingsStore(app))
        val firebase = firebaseReady(app)
        accounts = if (firebase) FirebaseAccountRepository(localAccounts) else localAccounts
        templates = if (firebase) FirebaseTemplateRepository(app, localTemplates) else localTemplates
    }
}

/**
 * Local templates plus an optional shared feed. Blank or non-HTTPS settings, or any network error, leave
 * the app purely local. Server table: templates(id text primary key, data jsonb). Only template data is
 * shared, not media files. Restrict update/delete with row level security before sharing the anon key.
 */
class CloudTemplateRepository(
    private val local: TemplateRepository,
    private val settings: SettingsStore
) : TemplateRepository by local {

    private fun call(method: String, query: String, body: String? = null): String? {
        val base = settings.cloudBaseUrl
        val key = settings.cloudAnonKey
        if (!base.startsWith("https://") || key.isBlank()) return null
        return runCatching {
            val c = URL("$base/rest/v1/templates$query").openConnection() as HttpURLConnection
            try {
                c.requestMethod = method
                c.connectTimeout = 8000
                c.readTimeout = 8000
                c.setRequestProperty("apikey", key)
                c.setRequestProperty("Authorization", "Bearer $key")
                if (body != null) {
                    c.doOutput = true
                    c.setRequestProperty("Content-Type", "application/json")
                    c.setRequestProperty("Prefer", "resolution=merge-duplicates")
                    c.outputStream.use { it.write(body.toByteArray()) }
                }
                if (c.responseCode !in 200..299) null else c.inputStream.bufferedReader().use { it.readText() }
            } finally {
                c.disconnect()
            }
        }.getOrNull()
    }

    private fun remote(): List<Template> {
        val rows = call("GET", "?select=data") ?: return emptyList()
        return runCatching {
            val a = JSONArray(rows)
            parseTemplates(JSONArray().also { out ->
                for (i in 0 until a.length()) out.put(a.getJSONObject(i).getJSONObject("data"))
            }.toString())
        }.getOrDefault(emptyList())
    }

    override fun feed(): Flow<List<Template>> =
        combine(local.feed(), flow { emit(emptyList()); emit(remote()) }.flowOn(Dispatchers.IO)) { mine, cloud ->
            (mine + cloud).distinctBy { it.id }.sortedByDescending { it.uses }
        }

    override suspend fun publish(template: Template) {
        local.publish(template)
        withContext(Dispatchers.IO) { call("POST", "", JSONObject().put("id", template.id).put("data", template.toJson()).toString()) }
    }

    override suspend fun delete(templateId: String) {
        local.delete(templateId)
        withContext(Dispatchers.IO) { call("DELETE", "?id=eq.$templateId") }
    }
}
