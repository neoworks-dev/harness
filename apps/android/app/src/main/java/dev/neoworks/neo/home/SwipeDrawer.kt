// The sidebar, only where there is room for it: on a tablet or an unfolded phone it stays beside
// the page, as on the desktop. On a phone there is none; the tabs lead to the pages.
package dev.neoworks.neo.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.neoworks.ui.NeoTheme

@Composable
fun DockedSidebar(sidebar: @Composable () -> Unit, content: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (maxWidth < DOCKED_WIDTH) {
            content()
            return@BoxWithConstraints
        }
        CompositionLocalProvider(LocalSidebarDocked provides true) {
            Row(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxHeight().width(DOCKED_SIDEBAR)) { sidebar() }
                Box(Modifier.fillMaxHeight().width(1.dp).background(NeoTheme.colors.line))
                Box(Modifier.fillMaxHeight().weight(1f)) { content() }
            }
        }
    }
}

/** At least this wide, the sidebar is docked beside the page. */
private val DOCKED_WIDTH = 840.dp
private val DOCKED_SIDEBAR = 320.dp

/** The sidebar is beside the page: it leads to the pages, and no tabs show. */
val LocalSidebarDocked = compositionLocalOf { false }
