// The home screen widget: the chats that wait on the user and those running, each with its project,
// and how many of each. A tap on a chat opens it; on the head, the app. Redrawn when the chats change
// (NeoApp follows them).
package dev.neoworks.neo.glance

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import dev.neoworks.neo.NeoApp
import kotlinx.coroutines.flow.map

class SessionsWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val app = context.applicationContext as NeoApp
        provideContent {
            val sessions = app.sessionStore.sessions
            val overview = androidx.compose.runtime.produceState(overviewOf(sessions.value, limit = 8)) {
                sessions.map { overviewOf(it, limit = 8) }.collect { value = it }
            }.value
            GlanceTheme { Content(context, overview) }
        }
    }

    companion object {
        suspend fun refresh(context: Context) = SessionsWidget().updateAll(context)
    }
}

class SessionsWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = SessionsWidget()
}

@Composable
private fun Content(context: Context, overview: Overview) {
    val text = GlanceTheme.colors.onSurface
    val muted = GlanceTheme.colors.onSurfaceVariant
    Column(
        GlanceModifier.fillMaxSize().background(GlanceTheme.colors.widgetBackground).cornerRadius(20.dp).padding(14.dp),
    ) {
        Row(
            GlanceModifier.fillMaxWidth().clickable(actionStartActivity(openIntent(context, null))),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("neo", style = TextStyle(color = text, fontSize = 16.sp, fontWeight = FontWeight.Bold))
            Spacer(GlanceModifier.width(8.dp))
            Text(overview.summary, style = TextStyle(color = muted, fontSize = 13.sp))
        }
        Spacer(GlanceModifier.size(8.dp))
        if (overview.rows.isEmpty()) {
            Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Nothing running", style = TextStyle(color = muted, fontSize = 13.sp))
            }
        } else {
            LazyColumn {
                items(overview.rows, itemId = { it.id.hashCode().toLong() }) { row -> ChatRow(context, row) }
            }
        }
    }
}

@Composable
private fun ChatRow(context: Context, row: GlanceRow) {
    val dot = if (row.waiting) ColorProvider(Color(0xFFE5A50A)) else ColorProvider(Color(0xFF3584E4))
    Row(
        GlanceModifier.fillMaxWidth().padding(vertical = 6.dp).clickable(actionStartActivity(openIntent(context, row.id))),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(GlanceModifier.size(8.dp).cornerRadius(4.dp).background(dot)) {}
        Spacer(GlanceModifier.width(10.dp))
        Column(GlanceModifier.defaultWeight()) {
            Text(row.title, style = TextStyle(color = GlanceTheme.colors.onSurface, fontSize = 14.sp, fontWeight = FontWeight.Medium), maxLines = 1)
            Text(
                listOfNotNull(row.project, if (row.waiting) "waiting on you" else "working").joinToString(" · "),
                style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 12.sp),
                maxLines = 1,
            )
        }
    }
}
