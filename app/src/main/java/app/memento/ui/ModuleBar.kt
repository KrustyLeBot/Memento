package app.memento.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.DirectionsRun
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.HomeWork
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import app.memento.Module

val Module.icon: ImageVector
    get() = when (this) {
        Module.NOTES -> Icons.Default.EditNote
        Module.AGENDA -> Icons.Default.CalendarMonth
        Module.ACTIVITIES -> Icons.Default.DirectionsRun
        Module.CONTACTS -> Icons.Default.Person
        Module.TELEWORK -> Icons.Default.HomeWork
        Module.PORTFOLIO -> Icons.Default.AccountBalanceWallet
    }

/** Entries of the bottom bar on a narrow screen: five at most, the settings last, the rest under "Plus". */
private const val BAR_SLOTS = 5

/**
 * The modules shown in the bar when they do not all fit: the first ones, the current module always among them, the
 * others (and the settings) in the "Plus" sheet. Pure, so the folded Fold's narrow cover screen is tested.
 */
fun barModules(modules: List<Module>, current: Module?): Pair<List<Module>, List<Module>> {
    if (modules.size < BAR_SLOTS) return modules to emptyList()
    val shown = modules.take(BAR_SLOTS - 1).toMutableList()
    if (current != null && current !in shown) shown[shown.size - 1] = current
    return shown to modules.filter { it !in shown }
}

/**
 * Bottom bar between the modules, shown on the home screen of each module and on the settings ([current] null).
 * With more modules than slots, the last entry, "Plus", opens a sheet with the others and the settings.
 */
@Composable
@OptIn(ExperimentalMaterial3Api::class)
fun ModuleBar(modules: List<Module>, current: Module?, onSelect: (Module) -> Unit, onSettings: () -> Unit, modifier: Modifier = Modifier) {
    val (shown, more) = barModules(modules, current)
    var sheet by remember { mutableStateOf(false) }
    NavigationBar(modifier) {
        shown.forEach { m ->
            NavigationBarItem(
                selected = m == current,
                onClick = { if (m != current) onSelect(m) },
                icon = { Icon(m.icon, null) },
                label = { BarLabel(m.label) },
            )
        }
        if (more.isEmpty()) {
            NavigationBarItem(
                selected = current == null,
                onClick = { if (current != null) onSettings() },
                icon = { Icon(Icons.Default.Settings, null) },
                label = { BarLabel("Réglages") },
            )
        } else {
            NavigationBarItem(
                selected = current == null,
                onClick = { sheet = true },
                icon = { Icon(Icons.Default.MoreHoriz, null) },
                label = { BarLabel("Plus") },
            )
        }
    }
    if (sheet) {
        val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(onDismissRequest = { sheet = false }, sheetState = state) {
            Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 8.dp)) {
                val colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                more.forEach { m ->
                    ListItem(
                        headlineContent = { Text(m.label) },
                        leadingContent = { Icon(m.icon, null) },
                        colors = colors,
                        modifier = Modifier.fillMaxWidth().clickableRow { sheet = false; onSelect(m) },
                    )
                }
                ListItem(
                    headlineContent = { Text("Réglages") },
                    leadingContent = { Icon(Icons.Default.Settings, null) },
                    colors = colors,
                    modifier = Modifier.fillMaxWidth().clickableRow { sheet = false; if (current != null) onSettings() },
                )
            }
        }
    }
}

private fun Modifier.clickableRow(onClick: () -> Unit) = clickable(onClick = onClick)

/** Wide screens (the Fold unfolded, a tablet, landscape): every module in a rail on the left, the settings at its foot. */
@Composable
fun ModuleRail(modules: List<Module>, current: Module?, onSelect: (Module) -> Unit, onSettings: () -> Unit, modifier: Modifier = Modifier) {
    NavigationRail(modifier, containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        // scrolls when the window is too low for every entry (landscape on a small tablet)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(top = 4.dp)) {
            modules.forEach { m ->
                NavigationRailItem(
                    selected = m == current,
                    onClick = { if (m != current) onSelect(m) },
                    icon = { Icon(m.icon, null) },
                    label = { BarLabel(m.label) },
                    modifier = Modifier.padding(vertical = 2.dp),
                )
            }
        }
        NavigationRailItem(
            selected = current == null,
            onClick = { if (current != null) onSettings() },
            icon = { Icon(Icons.Default.Settings, null) },
            label = { BarLabel("Réglages") },
            modifier = Modifier.padding(bottom = 8.dp),
        )
    }
}

/** A slightly smaller label that never wraps or gets cut mid-word. */
@Composable
private fun BarLabel(text: String) {
    Text(text, maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelSmall)
}
