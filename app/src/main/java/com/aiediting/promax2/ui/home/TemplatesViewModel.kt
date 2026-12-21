package com.aiediting.promax2.ui.home

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aiediting.promax2.data.creator.ServiceLocator
import com.aiediting.promax2.data.creator.Template
import com.aiediting.promax2.data.creator.TemplateTags
import kotlinx.coroutines.launch

class TemplatesViewModel(app: Application) : AndroidViewModel(app) {

    var all by mutableStateOf<List<Template>>(emptyList())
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
}
