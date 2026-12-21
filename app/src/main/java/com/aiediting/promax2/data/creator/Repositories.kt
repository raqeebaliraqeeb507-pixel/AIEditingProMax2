package com.aiediting.promax2.data.creator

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
        accounts = LocalAccountRepository(app)
        templates = LocalTemplateRepository(app)
    }
}
