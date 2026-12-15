package app.memento.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.DirectionsRun
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.HomeWork
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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

/** How the bottom bar lays out its entries in a given width: always all of them, always in the same order. */
data class BarFit(val itemWidth: Float, val scrolls: Boolean, val compactLabels: Boolean)

private const val ROOMY_ITEM = 64f
private const val MIN_ITEM = 48f
private const val SCROLL_ITEM = 56f

/**
 * Every entry (the modules, then Réglages) shares the width; labels get smaller below 64 dp a slot, and only below
 * 48 dp (more modules than a folded cover screen can hold) does the bar scroll sideways, its order still fixed.
 * Pure, so the folded Fold's narrow cover screen is tested.
 */
fun barFit(entries: Int, widthDp: Float): BarFit {
    val slot = widthDp / entries.coerceAtLeast(1)
    return when {
        slot >= ROOMY_ITEM -> BarFit(slot, scrolls = false, compactLabels = false)
        slot >= MIN_ITEM -> BarFit(slot, scrolls = false, compactLabels = true)
        else -> BarFit(SCROLL_ITEM, scrolls = true, compactLabels = true)
    }
}

/**
 * Bottom bar between the modules, shown on the home screen of each module and on the settings ([current] null):
 * every module in the order of the settings, then Réglages; tapping one never moves the others.
 */
@Composable
fun ModuleBar(modules: List<Module>, current: Module?, onSelect: (Module) -> Unit, onSettings: () -> Unit, modifier: Modifier = Modifier) {
    Surface(modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceContainer, tonalElevation = 3.dp) {
        BoxWithConstraints(Modifier.navigationBarsPadding().padding(horizontal = 4.dp)) {
            val fit = barFit(modules.size + 1, maxWidth.value)
            val scroll = rememberScrollState()
            Row(
                Modifier.fillMaxWidth().height(72.dp).then(if (fit.scrolls) Modifier.horizontalScroll(scroll) else Modifier),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val item = Modifier.width(fit.itemWidth.dp)
                modules.forEach { m ->
                    BarItem(m.icon, m.label, m == current, fit.compactLabels, item) { if (m != current) onSelect(m) }
                }
                BarItem(Icons.Default.Settings, "Réglages", current == null, fit.compactLabels, item) { if (current != null) onSettings() }
            }
            if (fit.scrolls) {
                // keeps the current entry in view; the order itself never changes
                val index = if (current == null) modules.size else modules.indexOf(current)
                val px = with(LocalDensity.current) { (fit.itemWidth.dp * index).roundToPx() }
                LaunchedEffect(index) { scroll.animateScrollTo((px - scroll.viewportSize / 2).coerceAtLeast(0)) }
            }
        }
    }
}

@Composable
private fun BarItem(icon: ImageVector, label: String, selected: Boolean, compact: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier.fillMaxHeight().selectable(selected = selected, role = Role.Tab, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            Modifier.width(if (compact) 44.dp else 56.dp).height(30.dp).clip(RoundedCornerShape(15.dp))
                .background(if (selected) colors.secondaryContainer else Color.Transparent),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, tint = if (selected) colors.onSecondaryContainer else colors.onSurfaceVariant)
        }
        Spacer(Modifier.height(4.dp))
        Text(
            label, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = if (compact) 10.sp else 11.sp, letterSpacing = if (compact) 0.sp else 0.3.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            ),
            color = if (selected) colors.onSurface else colors.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 1.dp),
        )
    }
}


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
