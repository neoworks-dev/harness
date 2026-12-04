package dev.neoworks.neo.pairing

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Shell: paste the link `bun run pair` prints. */
@Composable
fun PairingScreen(onPaired: (Pairing) -> Unit) {
    var link by remember { mutableStateOf("") }
    val pairing = Pairing.parse(link)
    Scaffold { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Pair with your desktop")
            OutlinedTextField(link, { link = it }, label = { Text("neo://pair?…") })
            Button(onClick = { pairing?.let(onPaired) }, enabled = pairing != null) { Text("Pair") }
        }
    }
}
