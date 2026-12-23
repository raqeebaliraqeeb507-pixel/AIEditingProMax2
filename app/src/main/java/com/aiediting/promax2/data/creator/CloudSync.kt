package com.aiediting.promax2.data.creator

import android.content.Context
import android.net.Uri
import com.aiediting.promax2.data.*
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Firebase over REST (no SDK or Gradle plugin). Enabled only when assets/cloud_config.json holds
 * {"projectId","apiKey","storageBucket"}; otherwise every call is a no-op (local mode).
 */
class CloudSync private constructor(private val app: Context) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val config = runCatching {
        JSONObject(app.assets.open("cloud_config.json").bufferedReader().use { it.readText() })
    }.getOrNull()?.takeIf { c -> listOf("projectId", "apiKey", "storageBucket").all { c.optString(it).isNotEmpty() } }
    val enabled get() = config != null
    private val prefs = app.getSharedPreferences("cloud_sync", Context.MODE_PRIVATE)
    private var token = ""
    private var uid = ""
    private var tokenUntil = 0L
    private val pending = HashMap<String, Job>()

    private fun cfg(k: String) = config!!.getString(k)
    private fun docs() = "https://firestore.googleapis.com/v1/projects/${cfg("projectId")}/databases/(default)/documents"
    private fun files() = "https://firebasestorage.googleapis.com/v0/b/${cfg("storageBucket")}/o"

    private fun <T> request(url: String, method: String, type: String?, body: ((java.io.OutputStream) -> Unit)?,
                            auth: Boolean, read: (java.io.InputStream) -> T): T {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 10000; c.readTimeout = 30000
            if (method == "PATCH") { c.requestMethod = "POST"; c.setRequestProperty("X-HTTP-Method-Override", "PATCH") }
            else c.requestMethod = method
            if (auth) c.setRequestProperty("Authorization", "Bearer ${idToken()}")
            if (body != null) { c.doOutput = true; c.setRequestProperty("Content-Type", type); c.outputStream.use(body) }
            check(c.responseCode in 200..299) { "HTTP ${c.responseCode}" }
            return c.inputStream.use(read)
        } finally { c.disconnect() }
    }

    private fun json(url: String, method: String = "GET", body: String? = null, auth: Boolean = true,
                     type: String = "application/json") =
        request(url, method, type, body?.let { b -> { o -> o.write(b.toByteArray()) } }, auth) {
            JSONObject(it.bufferedReader().readText().ifEmpty { "{}" })
        }

    /** Anonymous auth; the refresh token is kept so the same uid is reused. */
    @Synchronized
    private fun idToken(): String {
        if (System.currentTimeMillis() < tokenUntil) return token
        val refresh = prefs.getString("refresh", null)
        if (refresh == null) {
            val r = json("https://identitytoolkit.googleapis.com/v1/accounts:signUp?key=${cfg("apiKey")}",
                "POST", "{\"returnSecureToken\":true}", auth = false)
            token = r.getString("idToken"); uid = r.getString("localId")
            prefs.edit().putString("refresh", r.getString("refreshToken")).apply()
        } else {
            val r = json("https://securetoken.googleapis.com/v1/token?key=${cfg("apiKey")}", "POST",
                "grant_type=refresh_token&refresh_token=${Uri.encode(refresh)}", auth = false,
                type = "application/x-www-form-urlencoded")
            token = r.getString("id_token"); uid = r.getString("user_id")
        }
        tokenUntil = System.currentTimeMillis() + 50 * 60_000
        return token
    }

    private fun put(doc: String, value: String, updatedAt: Long) {
        val fields = JSONObject()
            .put("json", JSONObject().put("stringValue", value))
            .put("updatedAt", JSONObject().put("integerValue", updatedAt.toString()))
            .put("owner", JSONObject().put("stringValue", idToken().let { uid }))
        json("${docs()}/$doc", "PATCH", JSONObject().put("fields", fields).toString())
    }

    private fun value(doc: JSONObject) = doc.getJSONObject("fields").getJSONObject("json").getString("stringValue")

    /** Debounced live draft upload, including media up to 100 MB per file. */
    @Synchronized
    fun pushDraft(p: Project) {
        if (!enabled) return
        pending.remove(p.id)?.cancel()
        pending[p.id] = scope.launch {
            delay(3000)
            runCatching {
                idToken()
                val media = JSONObject()
                val uris = p.videoClips.map { it.uri } + p.audioClips.map { it.uri } + p.overlays.mapNotNull { it.uri } +
                    listOf(p.adjustments.lutPath).filter { it.isNotEmpty() } + p.overlays.map { it.fontName }.filter { it.startsWith("/") }
                uris.distinct().forEach { u -> runCatching { upload(u) }.getOrNull()?.let { media.put(u, it) } }
                ensureActive()
                put("users/$uid/drafts/${p.id}", ProjectCodec.encode(p).put("media", media).toString(), p.updatedAt)
            }
        }
    }

    private fun upload(source: String): String? {
        val uri = if (source.startsWith("/")) Uri.fromFile(File(source)) else Uri.parse(source)
        val path = "users/$uid/media/${source.hashCode()}_${uri.lastPathSegment.orEmpty().takeLast(40).replace(Regex("[^A-Za-z0-9._-]"), "_")}"
        if (prefs.getBoolean(path, false)) return path
        val size = app.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: return null
        if (size > 100L * 1024 * 1024) return null
        request("${files()}?uploadType=media&name=${Uri.encode(path)}", "POST", "application/octet-stream",
            { out -> app.contentResolver.openInputStream(uri)!!.use { it.copyTo(out) } }, true) { }
        prefs.edit().putBoolean(path, true).apply()
        return path
    }

    /** The cloud copy of [local] if it is newer, with missing media downloaded; else null. */
    suspend fun pullDraft(local: Project): Project? = withContext(Dispatchers.IO) {
        if (!enabled) return@withContext null
        runCatching {
            idToken()
            val o = JSONObject(value(json("${docs()}/users/$uid/drafts/${local.id}")))
            if (o.getLong("updatedAt") <= local.updatedAt) return@runCatching null
            val media = o.optJSONObject("media") ?: JSONObject()
            val map = HashMap<String, String>()
            media.keys().forEach { u ->
                val readable = runCatching {
                    if (u.startsWith("/")) File(u).exists()
                    else app.contentResolver.openInputStream(Uri.parse(u))!!.use { true }
                }.getOrDefault(false)
                if (!readable) {
                    val path = media.getString(u)
                    val name = path.substringAfterLast('/')
                    // Keeps "/derived/vo_" names so ducking still recognises voiceovers.
                    val dest = File(File(app.filesDir, "derived").apply { mkdirs() },
                        Uri.parse(u).lastPathSegment?.substringAfterLast('/')?.takeIf { it.startsWith("vo_") || it.startsWith("tts_") } ?: name)
                    request("${files()}/${Uri.encode(path)}?alt=media", "GET", null, null, true) { input ->
                        dest.outputStream().use { input.copyTo(it) }
                    }
                    map[u] = if (u.startsWith("/")) dest.absolutePath else Uri.fromFile(dest).toString()
                }
            }
            ProjectCodec.decode(o) { map[it] ?: it }
        }.getOrNull()
    }

    fun pushTemplate(t: Template) {
        if (enabled) runCatching { put("templates/${t.id}", t.toJson().toString(), System.currentTimeMillis()) }
    }

    fun deleteTemplate(id: String) {
        if (enabled) runCatching { request("${docs()}/templates/$id", "DELETE", null, null, true) { } }
    }

    fun pullTemplates(): List<Template>? = if (!enabled) null else runCatching {
        val arr = json("${docs()}/templates?pageSize=100").optJSONArray("documents") ?: JSONArray()
        parseTemplates(JSONArray().also { a ->
            for (i in 0 until arr.length()) runCatching { a.put(JSONObject(value(arr.getJSONObject(i)))) }
        }.toString())
    }.getOrNull()

    companion object {
        @Volatile private var instance: CloudSync? = null
        fun get(context: Context) = instance ?: synchronized(this) {
            instance ?: CloudSync(context.applicationContext).also { instance = it }
        }
    }
}
