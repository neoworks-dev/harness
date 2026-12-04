// The two things the UI tells the notification side: that it wants the permission, and which
// session is on screen. Both are one line in a screen.
package dev.neoworks.neo.notify

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import dev.neoworks.neo.NeoApp

/**
 * Asks for the notification permission (Android 13+) when the composable enters the composition
 * and it isn't granted; does nothing on older versions or once granted. Put it in the sessions
 * screen (or at the root of the navigation) once paired.
 */
@Composable
fun RequestNotificationPermission() {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        if (Notifications.needsPermission() && !granted) launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}

/**
 * Reports [session] as the one on screen while this composable is in the composition, so it makes
 * no notification and the one it had is dropped. Put it in the session screen.
 */
@Composable
fun ForegroundSession(session: String) {
    val notifier = (LocalContext.current.applicationContext as NeoApp).notifier
    DisposableEffect(session) {
        notifier.foregroundSession = session
        onDispose { if (notifier.foregroundSession == session) notifier.foregroundSession = null }
    }
}
