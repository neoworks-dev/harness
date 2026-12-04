package dev.neoworks.neo.sessions

import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ListItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/** Shell: the sessions as plain rows. */
@Composable
fun SessionsScreen(viewModel: SessionsViewModel, onOpen: (String) -> Unit, onPair: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    Scaffold { padding ->
        LazyColumn(Modifier.padding(padding)) {
            item {
                ListItem(
                    headlineContent = { Text(state.connection.toString()) },
                    trailingContent = { TextButton(onClick = onPair) { Text("Pair") } },
                )
            }
            items(state.sessions, key = { it.id }) { session ->
                ListItem(
                    headlineContent = { Text(session.title ?: session.id) },
                    supportingContent = { Text(session.preview ?: session.cwd, maxLines = 1) },
                    trailingContent = { Text(session.state) },
                    modifier = Modifier.clickable { onOpen(session.id) },
                )
            }
        }
    }
}
