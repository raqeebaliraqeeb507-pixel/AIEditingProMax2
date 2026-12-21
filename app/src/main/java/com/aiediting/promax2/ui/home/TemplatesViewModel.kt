package com.aiediting.promax2.ui.home

import android.app.Application
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aiediting.promax2.data.creator.ServiceLocator
import com.aiediting.promax2.data.creator.Template
import com.aiediting.promax2.data.creator.TemplateTags
import kotlinx.coroutines.launch

/** One row of the Top Creators leaderboard. */
data class TopCreator(
    val id: String, val name: String, val username: String, val avatarUri: String?,
    val followers: Int, val uses: Int
)

class TemplatesViewModel(app: Application) : AndroidViewModel(app) {

    private val prefs = app.getSharedPreferences("follows", Context.MODE_PRIVATE)

    var all by mutableStateOf<List<Template>>(emptyList())
        private set

    /** Creator ids the user follows (stored on the device until cloud accounts are connected). */
    var following by mutableStateOf(prefs.getStringSet("ids", emptySet())?.toSet() ?: emptySet())
        private set

    /** null = All, [TemplateTags.MINE] = templates I published, otherwise a tag. */
    var tag by mutableStateOf<String?>(null)

    init {
        viewModelScope.launch {
            ServiceLocator.templates.feed().collect { all = it }
        }
    }

    val visible: List<Template>
        get() = when (val t = tag) {
            null -> all
            TemplateTags.MINE -> all.filter { !it.isSample }
            else -> all.filter { t in it.tags }
        }

    /** Creators ranked by total template uses. */
    val topCreators: List<TopCreator>
        get() = all.groupBy { it.creatorId }.map { (id, list) ->
            val f = list.first()
            TopCreator(
                id, f.creatorName, f.creatorUsername, f.creatorAvatarUri,
                list.maxOf { it.creatorFollowers } + if (id in following) 1 else 0,
                list.sumOf { it.uses }
            )
        }.sortedByDescending { it.uses }.take(8)

    fun toggleFollow(creatorId: String) {
        following = if (creatorId in following) following - creatorId else following + creatorId
        prefs.edit().putStringSet("ids", following).apply()
    }
}
