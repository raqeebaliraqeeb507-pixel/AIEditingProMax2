package com.aiediting.promax2.ui.me

import android.app.Application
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

    fun setCreatorMode(enabled: Boolean) {
        viewModelScope.launch { ServiceLocator.accounts.setCreatorMode(enabled) }
    }

    fun signOut() {
        viewModelScope.launch { ServiceLocator.accounts.signOut() }
    }

    fun deleteTemplate(id: String) {
        viewModelScope.launch { ServiceLocator.templates.delete(id) }
    }
}
