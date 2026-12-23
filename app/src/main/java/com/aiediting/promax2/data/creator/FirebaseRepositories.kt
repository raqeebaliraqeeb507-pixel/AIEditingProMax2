package com.aiediting.promax2.data.creator

import android.content.Context
import android.net.Uri
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.SetOptions
import com.google.firebase.storage.FirebaseStorage
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.tasks.await
import org.json.JSONArray
import org.json.JSONObject

/** False without google-services.json: the app then stays on the local repositories. */
fun firebaseReady(context: Context): Boolean = runCatching { FirebaseApp.initializeApp(context) != null }.getOrDefault(false)

private val cloudScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

private suspend fun uid(): String {
    val auth = FirebaseAuth.getInstance()
    return (auth.currentUser ?: auth.signInAnonymously().await().user!!).uid
}

/** Uploads every on-device URI inside [node] and replaces it with its download URL. */
private suspend fun uploadLocal(node: Any, folder: String) {
    suspend fun url(v: String): String {
        val ref = FirebaseStorage.getInstance().reference.child("$folder/${v.hashCode()}")
        ref.putFile(Uri.parse(v)).await()
        return ref.downloadUrl.await().toString()
    }
    fun local(v: Any?) = v is String && (v.startsWith("content://") || v.startsWith("file://"))
    if (node is JSONObject) {
        for (k in node.keys().asSequence().toList()) {
            val v = node.get(k)
            // Media in a replaceable slot is the publisher's own footage: never upload it.
            if (local(v)) node.put(k, if (node.optBoolean("replaceable")) "" else url(v as String))
            else uploadLocal(v, folder)
        }
    } else if (node is JSONArray) {
        for (i in 0 until node.length()) {
            val v = node.get(i)
            if (local(v)) node.put(i, url(v as String)) else uploadLocal(v, folder)
        }
    }
}

class FirebaseAccountRepository(private val local: AccountRepository) : AccountRepository by local {
    init {
        // Keeps creators/{uid} in step, including a profile saved earlier while offline.
        cloudScope.launch { local.profile.filterNotNull().distinctUntilChanged().collectLatest { push(it) } }
    }

    private suspend fun push(profile: CreatorProfile) {
        try {
            val uid = uid()
            val json = profile.toJson()
            // A failed avatar upload must not block the text fields.
            runCatching { uploadLocal(json, "avatars/$uid") }
            val data = mapOf("json" to json.toString(), "name" to profile.name, "username" to profile.username)
            FirebaseFirestore.getInstance().document("creators/$uid").set(data, SetOptions.merge()).await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w("Firebase", "profile sync failed", e)
        }
    }

    override suspend fun signOut() {
        local.signOut()
        // Signing out an anonymous user would lose ownership of their templates for good.
        val auth = FirebaseAuth.getInstance()
        if (auth.currentUser?.isAnonymous == false) auth.signOut()
    }
}

class FirebaseTemplateRepository(context: Context, private val inner: TemplateRepository) : TemplateRepository by inner {
    private val pending = context.getSharedPreferences("template_uploads", Context.MODE_PRIVATE)
    private val templates get() = FirebaseFirestore.getInstance().collection("templates")

    init {
        // Retry uploads that failed earlier (offline publish).
        cloudScope.launch {
            val ids = pending.all.keys.toSet()
            if (ids.isNotEmpty()) inner.feed().first().filter { it.id in ids }.forEach { upload(it) }
        }
    }

    private fun remote(): Flow<List<Template>> = callbackFlow {
        val listener = templates.orderBy("uses", Query.Direction.DESCENDING).limit(100).addSnapshotListener { snap, _ ->
            if (snap == null) return@addSnapshotListener // error: the local feed stays on screen
            val list = JSONArray()
            snap.documents.forEach { d ->
                runCatching { list.put(JSONObject(d.getString("json")!!).put("uses", d.getLong("uses") ?: 0L)) }
            }
            trySend(parseTemplates(list.toString()))
        }
        awaitClose { listener.remove() }
    }.onStart { emit(emptyList()) }

    override fun feed(): Flow<List<Template>> = combine(inner.feed(), remote()) { mine, cloud ->
        val byId = cloud.associateBy { it.id }
        (mine.map { m -> byId[m.id]?.let { m.copy(uses = maxOf(m.uses, it.uses)) } ?: m } + cloud)
            .distinctBy { it.id }.sortedByDescending { it.uses }
    }

    private suspend fun upload(t: Template) {
        runCatching {
            val uid = uid()
            val json = t.toJson()
            uploadLocal(json, "templates/$uid/${t.id}")
            if (!pending.contains(t.id)) return // deleted while uploading
            val data = mapOf("json" to json.toString(), "owner" to uid, "creatorId" to t.creatorId,
                "uses" to FieldValue.increment(0))
            templates.document(t.id).set(data, SetOptions.merge()).await()
            pending.edit().remove(t.id).apply()
        }.onFailure { android.util.Log.w("Firebase", "template upload failed", it) }
    }

    override suspend fun publish(template: Template) {
        inner.publish(template)
        pending.edit().putBoolean(template.id, true).apply()
        cloudScope.launch { upload(template) }
    }

    override suspend fun delete(templateId: String) {
        inner.delete(templateId)
        pending.edit().remove(templateId).apply()
        cloudScope.launch {
            runCatching {
                val uid = uid()
                templates.document(templateId).delete().await()
                FirebaseStorage.getInstance().reference.child("templates/$uid/$templateId").listAll().await()
                    .items.forEach { it.delete().await() }
            }
        }
    }

    override suspend fun recordUse(templateId: String) {
        inner.recordUse(templateId)
        // Fails harmlessly for bundled samples, which have no document.
        cloudScope.launch { runCatching { uid(); templates.document(templateId).update("uses", FieldValue.increment(1)).await() } }
    }
}
