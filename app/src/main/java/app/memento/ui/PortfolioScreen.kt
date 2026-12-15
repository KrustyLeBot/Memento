package app.memento.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.memento.MainViewModel
import app.memento.portfolio.Asset
import app.memento.portfolio.AssetType
import app.memento.portfolio.AssetView
import app.memento.portfolio.PortfolioController
import app.memento.portfolio.PortfolioController.View
import app.memento.portfolio.Summary
import app.memento.suite.SuiteTopBar
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** From this content width the portfolio shows two panes: the charts (or projection, history) and the assets. */
private val TWO_PANES = 720.dp

/** What a dialog of the portfolio edits. */
sealed interface PortfolioDialog {
    data class EditAsset(val asset: Asset?) : PortfolioDialog
    data class Holdings(val assetId: Int) : PortfolioDialog
    data class EditRate(val key: String, val title: String, val current: Double?, val auto: Double?) : PortfolioDialog
}

/**
 * The Portfolio module: net worth, its split by asset type and stock category, the projection rates, the assets with
 * their holdings, the projection and the stock-market history. One column on a phone (the Fold folded), two panes when
 * the window is wide enough (unfolded in landscape, a tablet).
 */
@Composable
@OptIn(ExperimentalMaterial3Api::class)
fun PortfolioScreen(vm: MainViewModel) {
    val c = vm.portfolio
    LaunchedEffect(Unit) { c.load() }
    var dialog by remember { mutableStateOf<PortfolioDialog?>(null) }
    var menu by remember { mutableStateOf(false) }
    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) vm.importPersonalDashboard(uris)
    }
    val startImport = { vm.importPersonalDashboard(onFolderMissing = { pickFiles.launch(arrayOf("application/json", "text/*", "*/*")) }) }

    Scaffold(
        topBar = {
            SuiteTopBar("Portfolio") {
                IconButton(onClick = { c.toggleConfidential() }) {
                    Icon(if (c.confidential) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                        if (c.confidential) "Afficher les montants" else "Masquer les montants")
                }
                if (c.refreshing) {
                    Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp) }
                } else {
                    IconButton(onClick = { c.refresh() }, enabled = c.portfolio != null) { Icon(Icons.Default.Refresh, "Actualiser les cours") }
                }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "Menu") }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem({ Text("Ajouter un actif") }, { menu = false; dialog = PortfolioDialog.EditAsset(null) }, leadingIcon = { Icon(Icons.Default.Add, null) })
                        if (vm.pdImportAvailable) {
                            DropdownMenuItem({ Text("Importer depuis PersonalDashboard") }, { menu = false; startImport() }, leadingIcon = { Icon(Icons.Default.Download, null) })
                        }
                    }
                }
            }
        },
        floatingActionButton = {
            if (c.view == View.CHARTS && c.portfolio?.assets?.isNotEmpty() == true) {
                FloatingActionButton(onClick = { dialog = PortfolioDialog.EditAsset(null) }, Modifier.liftAboveSnackbar()) { Icon(Icons.Default.Add, "Ajouter un actif") }
            }
        },
    ) { padding ->
        BoxWithConstraints(Modifier.padding(padding).fillMaxSize()) {
            val s = c.summary
            when {
                c.error != null -> Message(c.error!!, error = true)
                s == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                c.portfolio?.assets.isNullOrEmpty() -> EmptyPortfolio(vm.pdImportAvailable, onImport = startImport, onAdd = { dialog = PortfolioDialog.EditAsset(null) })
                maxWidth >= TWO_PANES -> Row(Modifier.fillMaxSize()) {
                    LazyColumn(Modifier.weight(1.1f).fillMaxSize(), contentPadding = PaddingValues(16.dp, 8.dp, 8.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        item { Header(c, s) }
                        viewContent(c, s, wide = true) { dialog = it }
                    }
                    LazyColumn(Modifier.weight(1f).fillMaxSize(), contentPadding = PaddingValues(8.dp, 8.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        assets(c, s) { dialog = it }
                    }
                }
                else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp, 8.dp, 12.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    item { Header(c, s) }
                    viewContent(c, s, wide = maxWidth >= 520.dp) { dialog = it }
                    if (c.view == View.CHARTS) assets(c, s) { dialog = it }
                }
            }
        }
    }
    when (val d = dialog) {
        is PortfolioDialog.EditAsset -> AssetDialog(c, d.asset, onDismiss = { dialog = null })
        is PortfolioDialog.Holdings -> HoldingsSheet(c, d.assetId, onDismiss = { dialog = null })
        is PortfolioDialog.EditRate -> RateDialog(d, onSave = { c.setRateOverride(d.key, it); dialog = null }, onDismiss = { dialog = null })
        null -> {}
    }
}

private fun LazyListScope.viewContent(c: PortfolioController, s: Summary, wide: Boolean, open: (PortfolioDialog) -> Unit) {
    item { ViewTabs(c, hasStocks = s.byCategory.isNotEmpty()) }
    when (c.view) {
        View.CHARTS -> {
            item { SplitCharts(s, c.confidential, sideBySide = wide) }
            item { RatesCard(s, open) }
        }
        View.PROJECTION -> item { ProjectionPanel(c, wide) }
        View.HISTORY -> item { HistoryPanel(c) }
    }
}

@Composable
private fun Message(text: String, error: Boolean = false) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Text(text, color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun EmptyPortfolio(canImport: Boolean, onImport: () -> Unit, onAdd: () -> Unit) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 420.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Aucun actif", style = MaterialTheme.typography.headlineSmall)
            Text(
                "Ajoute tes comptes, livrets, biens et emprunts pour suivre ton patrimoine, sa répartition et sa projection.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (canImport) {
                Button(onClick = onImport, Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.Download, null); Spacer(Modifier.size(8.dp)); Text("Importer depuis PersonalDashboard")
                }
                OutlinedButton(onClick = onAdd, Modifier.fillMaxWidth()) { Text("Ajouter un actif") }
            } else {
                Button(onClick = onAdd, Modifier.fillMaxWidth()) { Icon(Icons.Default.Add, null); Spacer(Modifier.size(8.dp)); Text("Ajouter un actif") }
            }
        }
    }
}

private val refreshFormat = DateTimeFormatter.ofPattern("d MMM 'à' HH:mm", Locale.FRANCE)

@Composable
private fun Header(c: PortfolioController, s: Summary) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer), shape = RoundedCornerShape(24.dp)) {
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("Patrimoine net", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onPrimaryContainer)
            Text(
                Fmt.eur(s.total, c.confidential), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onPrimaryContainer, maxLines = 1,
            )
            val last = c.prices.lastRefresh
            val line = when {
                c.refreshing -> "Actualisation des cours…"
                last != null -> "Cours du " + refreshFormat.format(last.atZone(ZoneId.systemDefault()))
                else -> "Cours jamais actualisés"
            }
            Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f))
            c.refreshError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        }
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun ViewTabs(c: PortfolioController, hasStocks: Boolean) {
    val views = View.entries.filter { it != View.HISTORY || hasStocks }
    if (c.view !in views) LaunchedEffect(Unit) { c.view = View.CHARTS }
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        views.forEachIndexed { i, v ->
            SegmentedButton(
                selected = c.view == v, onClick = { c.view = v },
                shape = SegmentedButtonDefaults.itemShape(i, views.size),
                label = { Text(v.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            )
        }
    }
}

// ---- assets ----

private fun LazyListScope.assets(c: PortfolioController, s: Summary, open: (PortfolioDialog) -> Unit) {
    val groups = s.assets.groupBy { it.asset.type }
    for ((type, views) in groups) {
        item(key = "group-${type.key}") {
            Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(type.label, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
                Text(Fmt.eur(s.byType[type] ?: 0.0, c.confidential), style = MaterialTheme.typography.titleMedium,
                    color = if (type == AssetType.DETTE) LossColor else MaterialTheme.colorScheme.onSurface)
            }
        }
        if (type.tickers) {
            items(views, key = { "a-${it.asset.id}" }) { v -> AccountCard(v, c.confidential, open) }
        } else {
            item(key = "list-${type.key}") {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                    views.forEachIndexed { i, v ->
                        if (i > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                        SimpleAssetRow(v, c.confidential) { open(PortfolioDialog.EditAsset(v.asset)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun SimpleAssetRow(v: AssetView, hidden: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(v.asset.name, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            v.asset.loan?.let { l ->
                Text("${Fmt.eur(v.loanMonthly, hidden)}/mois · ${l.months} mois · ${Fmt.num(l.taeg, 2)} % TAEG",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.size(12.dp))
        Text(Fmt.eur(v.value, hidden), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium,
            color = if (v.value < 0) LossColor else MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun AccountCard(v: AssetView, hidden: Boolean, open: (PortfolioDialog) -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Row(
            Modifier.fillMaxWidth().clickable { open(PortfolioDialog.Holdings(v.asset.id)) }.padding(start = 16.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(v.asset.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${v.lines.size} position${if (v.lines.size > 1) "s" else ""}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(Fmt.eur(v.value, hidden), style = MaterialTheme.typography.titleSmall)
            IconButton(onClick = { open(PortfolioDialog.EditAsset(v.asset)) }) { Icon(Icons.Default.Edit, "Modifier le compte", Modifier.size(20.dp)) }
        }
        if (v.lines.isEmpty()) {
            Text(
                "Aucune position : touche le compte pour en ajouter.", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 16.dp, bottom = 14.dp),
            )
        }
        v.lines.forEach { l ->
            HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
            Row(
                Modifier.fillMaxWidth().clickable { open(PortfolioDialog.Holdings(v.asset.id)) }.padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(l.ticker, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    val sub = buildString {
                        append(Fmt.shares(l.shares, hidden)).append(" × ").append(if (l.price > 0) Fmt.eur(l.price, hidden, 2) else "—")
                        l.category?.let { append(" · ").append(it) }
                    }
                    Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(Fmt.eur(l.value, hidden), style = MaterialTheme.typography.bodyMedium)
                    Text(Fmt.pct(l.dayChangePct), style = MaterialTheme.typography.bodySmall, color = changeColor(l.dayChangePct))
                }
            }
        }
        Spacer(Modifier.height(4.dp))
    }
}

@Composable
fun changeColor(v: Double?): Color = when {
    v == null || v == 0.0 -> MaterialTheme.colorScheme.onSurfaceVariant
    v > 0 -> GainColor
    else -> LossColor
}

@Composable
fun SectionCard(title: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null, content: @Composable () -> Unit) {
    Card(modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                action?.invoke()
            }
            content()
        }
    }
}
