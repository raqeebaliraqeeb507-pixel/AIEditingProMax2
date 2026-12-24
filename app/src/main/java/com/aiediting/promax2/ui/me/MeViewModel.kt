package com.aiediting.promax2.ui.me

import android.app.Application
import android.content.Context
import androidx.credentials.exceptions.GetCredentialCancellationException
import com.aiediting.promax2.data.creator.LocalAccountRepository
import kotlin.coroutines.cancellation.CancellationException
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aiediting.promax2.data.creator.CreatorProfile
import com.aiediting.promax2.data.creator.ServiceLocator
import com.aiediting.promax2.data.creator.Template
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

@OptIn(ExperimentalCoroutinesApi::class)
class MeViewModel(app: Application) : AndroidViewModel(app) {

    var profile by mutableStateOf<CreatorProfile?>(null)
        private set
    var loaded by mutableStateOf(false)
        private set
    var myTemplates by mutableStateOf<List<Template>>(emptyList())
        private set

    private val extras = app.getSharedPreferences("creator_extras", Context.MODE_PRIVATE)
    var tiktok by mutableStateOf(extras.getString("tiktok", "").orEmpty())
        private set
    fun saveTiktok(value: String) {
        tiktok = value.trim()
        extras.edit().putString("tiktok", tiktok).apply()
    }

    val totalUses: Int get() = myTemplates.sumOf { it.uses }

    init {
        val accounts = ServiceLocator.accounts
        viewModelScope.launch {
            accounts.profile.collect { profile = it; loaded = true }
        }
        viewModelScope.launch {
            accounts.profile
                .flatMapLatest { p -> if (p == null) flowOf(emptyList()) else ServiceLocator.templates.myTemplates(p.id) }
                .collect { myTemplates = it }
        }
    }

    fun saveProfile(name: String, username: String, bio: String, avatarUri: String?) {
        val clean = username.lowercase().filter { it.isLetterOrDigit() || it == '.' || it == '_' }
        viewModelScope.launch {
            val existing = profile
            ServiceLocator.accounts.saveProfile(
                (existing ?: CreatorProfile(name = name.trim(), username = clean)).copy(
                    name = name.trim(), username = clean, bio = bio.trim(), avatarUri = avatarUri
                )
            )
        }
    }

    fun signInWithGoogle(activity: Context, onMessage: (String) -> Unit) {
        val accounts = ServiceLocator.accounts as? LocalAccountRepository ?: return
        viewModelScope.launch {
            try {
                if (!accounts.signInWithGoogle(activity)) onMessage("Google isn't set up; using a local profile")
            } catch (e: GetCredentialCancellationException) {
                // User closed the sheet.
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onMessage(e.message ?: "Google sign-in failed")
            }
        }
    }

    fun setCreatorMode(enabled: Boolean) {
        viewModelScope.launch { ServiceLocator.accounts.setCreatorMode(enabled) }
    }

    fun signOut() {
        saveTiktok("")
        viewModelScope.launch { ServiceLocator.accounts.signOut() }
    }

    fun deleteTemplate(id: String) {
        viewModelScope.launch { ServiceLocator.templates.delete(id) }
    }
}
