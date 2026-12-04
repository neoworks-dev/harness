package dev.neoworks.neo.pairing

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.adamglin.PhosphorIcons
import com.adamglin.phosphoricons.Regular
import com.adamglin.phosphoricons.regular.QrCode
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions

/** Pairing: scan the QR code `bun run pair` shows, or paste its `neo://pair?…` link. */
@Composable
fun PairingScreen(onPaired: (Pairing) -> Unit) {
    var link by remember { mutableStateOf("") }
    var scanError by remember { mutableStateOf<String?>(null) }
    val pasted = Pairing.parse(link)

    val scan = rememberLauncherForActivityResult(ScanContract()) { result ->
        val contents = result.contents
        when {
            contents != null -> {
                val pairing = Pairing.parse(contents)
                if (pairing != null) onPaired(pairing) else scanError = "That is not a neo pairing code."
            }
            result.originalIntent?.getBooleanExtra("MISSING_CAMERA_PERMISSION", false) == true ->
                scanError = "The camera is not allowed. Paste the link instead."
            else -> Unit
        }
    }

    Scaffold { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(24.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(PhosphorIcons.Regular.QrCode, null, Modifier.size(64.dp), MaterialTheme.colorScheme.primary)
            Text("Pair with your desktop", style = MaterialTheme.typography.headlineSmall)
            Text(
                "Run `bun run pair` on the desktop and scan the code it shows.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(
                onClick = {
                    scanError = null
                    scan.launch(
                        ScanOptions()
                            .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                            .setPrompt("Scan the code from bun run pair")
                            .setBeepEnabled(false)
                            .setOrientationLocked(false),
                    )
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Scan QR code") }
            scanError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }

            Text("or paste the link", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(
                link,
                { link = it },
                Modifier.fillMaxWidth(),
                label = { Text("neo://pair?…") },
                isError = link.isNotBlank() && pasted == null,
                supportingText = if (link.isNotBlank() && pasted == null) {
                    { Text("Not a pairing link") }
                } else {
                    null
                },
                maxLines = 4,
            )
            OutlinedButton(
                onClick = { pasted?.let(onPaired) },
                enabled = pasted != null,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Pair") }
        }
    }
}
