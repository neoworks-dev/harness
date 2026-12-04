package dev.neoworks.neo.session

import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ListItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/** Shell: one row per view item, its kind and label. The renderer replaces this. */
@Composable
fun SessionScreen(viewModel: SessionViewModel, onBack: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    Scaffold { padding ->
        LazyColumn(Modifier.padding(padding)) {
            items(state.view?.items.orEmpty(), key = { it.ref }) { item ->
                ListItem(
                    headlineContent = { Text(item.label ?: item.kind) },
                    supportingContent = { Text(item.component::class.simpleName ?: "") },
                )
            }
        }
    }
}
