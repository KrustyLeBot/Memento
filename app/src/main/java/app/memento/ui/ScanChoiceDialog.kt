package app.memento.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.NoteAdd
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import app.memento.MainViewModel

/** After a scan made outside a note: a new note, or just a PDF in the phone's Download folder. */
@Composable
fun ScanChoiceDialog(vm: MainViewModel) {
    val pages = vm.pendingScan ?: return
    AlertDialog(
        onDismissRequest = {}, // a tap beside the dialog must not lose the scan
        title = { Text("Document scanné") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${pages.size} page${if (pages.size > 1) "s" else ""}. Que faire de ce scan ?")
                Choice(Icons.AutoMirrored.Filled.NoteAdd, "Créer une note", !vm.savingScan) { vm.saveScanAsNote() }
                Choice(Icons.Default.Download, "Enregistrer le PDF dans Téléchargements", !vm.savingScan) { vm.saveScanToDownloads() }
                if (vm.savingScan) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        },
        confirmButton = { TextButton(onClick = { vm.discardScan() }, enabled = !vm.savingScan) { Text("Abandonner le scan") } },
    )
}

@Composable
private fun Choice(icon: ImageVector, label: String, enabled: Boolean, onClick: () -> Unit) {
    FilledTonalButton(onClick, Modifier.fillMaxWidth(), enabled = enabled) {
        Icon(icon, null, Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Text(label, Modifier.weight(1f))
    }
}
