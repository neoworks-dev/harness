// The sheet that asks the user for what an agent wants from the phone (a photo, a file): what for,
// a button that opens the system's picker, and a way to say not now. It sits over whatever screen
// is open, so a request is never missed; the system pickers need no permission.
package dev.neoworks.neo.phone

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.neoworks.neo.R
import dev.neoworks.ui.Button
import dev.neoworks.ui.ButtonVariant
import dev.neoworks.ui.NeoTheme
import dev.neoworks.ui.Text
import dev.neoworks.ui.tokens.NeoTypography

/** Shows the oldest waiting request; the next one comes up once it is answered. */
@Composable
fun PhoneRequestHost(requests: PhoneRequests) {
    val pending by requests.pending.collectAsState()
    val request = pending.firstOrNull() ?: return
    key(request.id) { PickSheet(request, onAnswer = { requests.answer(request, it) }) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PickSheet(request: PickRequest, onAnswer: (String?) -> Unit) {
    val colors = NeoTheme.colors
    val photo = request.kind == PickKind.Photo
    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { onAnswer(it?.toString()) }
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { onAnswer(it?.toString()) }
    // Closing the sheet is saying not now: the agent is waiting for an answer either way.
    ModalBottomSheet(onDismissRequest = { onAnswer(null) }, containerColor = colors.canvas) {
        Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                stringResource(if (photo) R.string.pick_photo_title else R.string.pick_file_title),
                style = NeoTypography.Title.copy(fontWeight = FontWeight.Medium),
            )
            Text(
                request.prompt ?: stringResource(if (photo) R.string.pick_photo_default else R.string.pick_file_default),
                style = NeoTypography.Body,
            )
            Text(request.computer, style = NeoTypography.Caption, color = colors.faint)
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = {
                        if (photo) {
                            pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        } else {
                            pickFile.launch(arrayOf(request.type ?: "*/*"))
                        }
                    },
                    modifier = Modifier.weight(1f),
                    variant = ButtonVariant.Primary,
                ) { Text(if (photo) "Choose a photo" else "Choose a file") }
                Button(onClick = { onAnswer(null) }, modifier = Modifier.weight(1f), variant = ButtonVariant.Surface) { Text("Not now") }
            }
        }
    }
}
