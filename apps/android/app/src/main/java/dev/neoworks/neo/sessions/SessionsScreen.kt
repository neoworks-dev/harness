package dev.neoworks.neo.sessions

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.neoworks.neo.bus.BusState
import dev.neoworks.neo.ui.Neo
import kotlinx.coroutines.delay

/** The sessions: what waits for an answer first, then the rest by activity. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SessionsScreen(viewModel: SessionsViewModel, onOpen: (String) -> Unit, onPair: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    // Paired by now: questions and finished turns need the permission (Android 13+).
    dev.neoworks.neo.notify.RequestNotificationPermission()
    val groups = remember(state.sessions) { groupSessions(state.sessions) }
    // refresh() has no completion signal: the indicator stays a moment, the list updates when the reply comes.
    var refreshing by remember { mutableStateOf(false) }
    LaunchedEffect(refreshing) {
        if (refreshing) {
            delay(800)
            refreshing = false
        }
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("neo") },
                actions = {
                    IconButton(onClick = onPair) { Icon(Icons.Filled.QrCodeScanner, "Pair with a desktop") }
                },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding)) {
            ConnectionBanner(state.connection, onPair)
            PullToRefreshBox(
                isRefreshing = refreshing,
                onRefresh = {
                    refreshing = true
                    viewModel.refresh()
                },
                modifier = Modifier.weight(1f).fillMaxWidth(),
            ) {
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (state.sessions.isEmpty()) {
                        item(key = "empty") { EmptyState(state.connection, state.loading) }
                    }
                    if (groups.needsAnswer.isNotEmpty()) {
                        item(key = "header:ask") { SectionHeader("Needs your answer", highlight = true) }
                        items(groups.needsAnswer, key = { it.info.id }) { SessionCard(it, onOpen) }
                    }
                    if (groups.others.isNotEmpty()) {
                        if (groups.needsAnswer.isNotEmpty()) item(key = "header:rest") { SectionHeader("Sessions") }
                        items(groups.others, key = { it.info.id }) { SessionCard(it, onOpen) }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionHeader(text: String, highlight: Boolean = false) {
    Text(
        text,
        Modifier.padding(start = 4.dp, top = 4.dp),
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
        color = if (highlight) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun EmptyState(connection: BusState, loading: Boolean) {
    Box(Modifier.fillMaxWidth().padding(vertical = 48.dp), contentAlignment = Alignment.Center) {
        when {
            connection is BusState.Connected && loading -> CircularProgressIndicator()
            connection is BusState.Connected -> Text(
                "No sessions yet. Start one on your desktop.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            else -> Text("Sessions appear when connected.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Says what the connection is doing, with a way to pair again, unless it is up. */
@Composable
private fun ConnectionBanner(connection: BusState, onPair: () -> Unit) {
    val failed = connection is BusState.Failed
    val text = when (connection) {
        is BusState.Connected -> return
        is BusState.Connecting -> "Connecting to your desktop…"
        is BusState.Disconnected -> "Not connected to your desktop."
        is BusState.Failed -> connection.reason
    }
    Surface(
        Modifier.fillMaxWidth(),
        color = if (failed) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer,
        contentColor = if (failed) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Row(
            Modifier.padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (connection is BusState.Connecting) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = onPair) { Text(if (failed) "Pair again" else "Pair") }
        }
    }
}

@Composable
private fun SessionCard(row: SessionRow, onOpen: (String) -> Unit) {
    val session = row.info
    val asking = session.asking ?: 0
    val unseen = session.unseen == true
    Card(
        onClick = { onOpen(session.id) },
        modifier = Modifier.fillMaxWidth().padding(start = (row.depth.coerceAtMost(3) * 20).dp),
        colors = CardDefaults.cardColors(
            containerColor = if (asking > 0) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
        ),
        border = if (asking > 0) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (unseen) {
                    Box(Modifier.size(8.dp).background(MaterialTheme.colorScheme.primary, CircleShape))
                }
                Text(
                    session.title ?: session.id,
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = if (unseen || asking > 0) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (session.running) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            }
            val where = listOfNotNull(
                if (session.parent != null) "subagent" else null,
                shortPath(session.cwd),
                session.harness,
            ).joinToString(" · ")
            Text(
                where,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            session.preview?.takeIf { it.isNotBlank() }?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            val added = session.added ?: 0
            val removed = session.removed ?: 0
            if (asking > 0 || added > 0 || removed > 0) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (asking > 0) {
                        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primary) {
                            Text(
                                if (asking == 1) "Needs your answer" else "$asking need your answer",
                                Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onPrimary,
                            )
                        }
                    }
                    if (added > 0) Text("+$added", style = MaterialTheme.typography.labelMedium, color = Neo.colors.success)
                    if (removed > 0) Text("−$removed", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}
