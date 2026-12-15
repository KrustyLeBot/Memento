package app.memento.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.memento.portfolio.Asset
import app.memento.portfolio.AssetType
import app.memento.portfolio.Finance
import app.memento.portfolio.Loan
import app.memento.portfolio.PortfolioController
import java.time.LocalDate

private fun numText(v: Double?): String = when {
    v == null -> ""
    v == Math.floor(v) && kotlin.math.abs(v) < 1e15 -> v.toLong().toString()
    else -> v.toString().replace('.', ',')
}

private val decimalKeyboard = KeyboardOptions(keyboardType = KeyboardType.Decimal)

/** Adds an asset ([asset] null) or edits one: type (at creation), name, value, loan terms, projection rate; delete. */
@Composable
@OptIn(ExperimentalLayoutApi::class)
fun AssetDialog(c: PortfolioController, asset: Asset?, onDismiss: () -> Unit) {
    val p = c.portfolio
    var type by remember { mutableStateOf(asset?.type ?: AssetType.LIVRET) }
    var name by remember { mutableStateOf(asset?.name ?: "") }
    var value by remember { mutableStateOf(numText(asset?.value?.takeIf { it != 0.0 })) }
    val loan = asset?.loan
    var start by remember { mutableStateOf((loan?.startDate ?: LocalDate.now().withDayOfMonth(1)).toString()) }
    var months by remember { mutableStateOf((loan?.months ?: 240).toString()) }
    var taeg by remember { mutableStateOf(numText(loan?.taeg ?: 3.5)) }
    var borrowed by remember { mutableStateOf(numText(loan?.borrowed)) }
    var rate by remember { mutableStateOf(numText(if (asset != null && p != null) p.assetRate(asset) else null)) }
    var confirmDelete by remember { mutableStateOf(false) }

    val startDate = runCatching { LocalDate.parse(start.trim()) }.getOrNull()
    val newLoan = if (type == AssetType.DETTE) {
        val m = months.trim().toIntOrNull(); val t = Fmt.parse(taeg); val b = Fmt.parse(borrowed)
        if (startDate != null && m != null && m > 0 && t != null && b != null) Loan(startDate, m, t, b) else null
    } else null
    val valid = name.isNotBlank() && when {
        type == AssetType.DETTE -> newLoan != null
        type.tickers -> true
        else -> value.isBlank() || Fmt.parse(value) != null
    } && (!type.rated || rate.isBlank() || Fmt.parse(rate) != null)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (asset == null) "Ajouter un actif" else "Modifier l'actif") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (asset == null) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        AssetType.entries.forEach { t -> FilterChip(selected = type == t, onClick = { type = t }, label = { Text(t.label) }) }
                    }
                } else {
                    Text(type.label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                }
                OutlinedTextField(
                    name, { name = it }, label = { Text("Nom") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    placeholder = {
                        Text(when (type) {
                            AssetType.DETTE -> "Prêt immobilier, crédit auto…"
                            AssetType.BOURSE -> "PEA, CTO…"
                            AssetType.CRYPTO -> "Ledger, Binance…"
                            AssetType.STRUCTURE -> "Produit structuré CAC 40…"
                            else -> "Appartement, Livret A…"
                        })
                    },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                )
                when {
                    type.tickers -> Text(
                        if (type == AssetType.CRYPTO) "Les positions se gèrent ensuite en touchant le compte. Symboles Yahoo Finance : BTC-EUR, ETH-EUR…"
                        else "Les positions se gèrent ensuite en touchant le compte. Symboles Yahoo Finance, avec .PA pour Euronext Paris : CW8.PA, WPEA.PA…",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    type == AssetType.DETTE -> {
                        OutlinedTextField(start, { start = it }, label = { Text("Début (AAAA-MM-JJ)") }, singleLine = true, isError = startDate == null, modifier = Modifier.fillMaxWidth())
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(months, { months = it }, label = { Text("Durée (mois)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                            OutlinedTextField(taeg, { taeg = it }, label = { Text("TAEG (%)") }, singleLine = true, keyboardOptions = decimalKeyboard, modifier = Modifier.weight(1f))
                        }
                        OutlinedTextField(borrowed, { borrowed = it }, label = { Text("Montant emprunté (€)") }, singleLine = true, keyboardOptions = decimalKeyboard, modifier = Modifier.fillMaxWidth())
                        newLoan?.let { l ->
                            val y = l.months / 12; val m = l.months % 12
                            Text(
                                "Mensualité : ${Fmt.eur(Finance.monthlyPayment(l.borrowed, l.taeg, l.months))}/mois sur $y an${if (y > 1) "s" else ""}${if (m > 0) " $m mois" else ""}\nReste dû aujourd'hui : ${Fmt.eur(l.remaining(LocalDate.now()))}",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    else -> OutlinedTextField(value, { value = it }, label = { Text("Valeur (€)") }, singleLine = true, keyboardOptions = decimalKeyboard, modifier = Modifier.fillMaxWidth())
                }
                if (type.rated) {
                    OutlinedTextField(
                        rate, { rate = it }, label = { Text("Rendement (%/an)") }, singleLine = true, keyboardOptions = decimalKeyboard,
                        supportingText = { Text("Pour la projection. Vide : 0 %/an.") }, modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = {
                c.saveAsset(asset?.id, type, name, Fmt.parse(value) ?: 0.0, newLoan, if (type.rated) Fmt.parse(rate) else null)
                onDismiss()
            }) { Text("Enregistrer") }
        },
        dismissButton = {
            Row {
                if (asset != null) TextButton(onClick = { confirmDelete = true }) { Text("Supprimer", color = MaterialTheme.colorScheme.error) }
                TextButton(onClick = onDismiss) { Text("Annuler") }
            }
        },
    )
    if (confirmDelete && asset != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Supprimer « ${asset.name} » ?") },
            text = { Text(if (asset.type.tickers) "L'actif et toutes ses positions seront supprimés." else "L'actif sera supprimé.") },
            confirmButton = { TextButton(onClick = { c.deleteAsset(asset.id); confirmDelete = false; onDismiss() }) { Text("Supprimer", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Annuler") } },
        )
    }
}

/** A projection rate: the user's value, or empty for the automatic one (the CAGR, or 0 % for an asset). */
@Composable
fun RateDialog(d: PortfolioDialog.EditRate, onSave: (Double?) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(numText(d.current)) }
    val parsed = Fmt.parse(text)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(d.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    text, { text = it }, label = { Text("Taux (%/an)") }, singleLine = true, keyboardOptions = decimalKeyboard,
                    isError = text.isNotBlank() && parsed == null, modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text(if (d.auto != null) "auto : ${Fmt.num(d.auto, 2)}" else "0") },
                )
                Text(
                    if (d.auto != null) "Vide : le CAGR historique calculé depuis Yahoo (${Fmt.rate(d.auto)})." else "Vide : 0 %/an.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = { TextButton(enabled = text.isBlank() || parsed != null, onClick = { onSave(if (text.isBlank()) null else parsed) }) { Text("Enregistrer") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annuler") } },
    )
}

/** The holdings of a stock or crypto account: each with its category (the grouping of the charts), add, edit, delete. */
@Composable
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
fun HoldingsSheet(c: PortfolioController, assetId: Int, onDismiss: () -> Unit) {
    val view = c.summary?.assets?.firstOrNull { it.asset.id == assetId }
    if (view == null) {
        androidx.compose.runtime.LaunchedEffect(Unit) { onDismiss() }
        return
    }
    val categories = c.portfolio?.categories.orEmpty()
    var editing by remember { mutableStateOf<Int?>(null) } // -1: a new holding
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state) {
        Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 20.dp).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(view.asset.name, style = MaterialTheme.typography.titleLarge)
                    Text(Fmt.eur(view.value, c.confidential, 2), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                FilledTonalButton(onClick = { editing = -1 }) { Icon(Icons.Default.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Position") }
            }
            if (editing == -1) HoldingForm(c, assetId, null, categories) { editing = null }
            if (view.lines.isEmpty() && editing == null) {
                Text("Aucune position pour ce compte.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            view.lines.forEach { l ->
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                if (editing == l.index) {
                    HoldingForm(c, assetId, l.index, categories) { editing = null }
                } else {
                    Row(Modifier.fillMaxWidth().clickable { editing = l.index }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(l.ticker, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                            Text(
                                "${Fmt.shares(l.shares, c.confidential)} parts · ${if (l.price > 0) Fmt.eur(l.price, c.confidential, 2) else "cours inconnu"}" + (l.category?.let { " · $it" } ?: ""),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(Fmt.eur(l.value, c.confidential), style = MaterialTheme.typography.bodyLarge)
                        IconButton(onClick = { c.deleteHolding(assetId, l.index) }) { Icon(Icons.Default.Delete, "Supprimer ${l.ticker}") }
                    }
                }
            }
        }
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun HoldingForm(c: PortfolioController, assetId: Int, index: Int?, categories: Map<String, String>, onDone: () -> Unit) {
    val h = index?.let { c.portfolio?.asset(assetId)?.holdings?.getOrNull(it) }
    var ticker by remember { mutableStateOf(h?.ticker ?: "") }
    var shares by remember { mutableStateOf(numText(h?.shares)) }
    var category by remember { mutableStateOf(h?.let { categories[it.ticker] } ?: "") }
    val known = categories.values.distinct().sorted()
    val n = Fmt.parse(shares)
    val isStock = c.portfolio?.asset(assetId)?.type == AssetType.BOURSE
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(ticker, { ticker = it.uppercase() }, label = { Text("Ticker") }, placeholder = { Text("CW8.PA") }, singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters), modifier = Modifier.weight(1.2f))
            OutlinedTextField(shares, { shares = it }, label = { Text("Parts") }, singleLine = true, keyboardOptions = decimalKeyboard, modifier = Modifier.weight(1f))
        }
        if (isStock) {
            OutlinedTextField(category, { category = it }, label = { Text("Catégorie (regroupe les graphiques)") }, placeholder = { Text("MSCI World") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            if (known.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    known.forEach { k -> SuggestionChip(onClick = { category = k }, label = { Text(k) }) }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = onDone) { Text("Annuler") }
            TextButton(enabled = ticker.isNotBlank() && n != null && n > 0, onClick = {
                c.setHolding(assetId, index, ticker, n!!)
                if (isStock) c.setCategory(ticker.trim().uppercase(), category)
                onDone()
            }) { Text(if (index == null) "Ajouter" else "Enregistrer") }
        }
    }
}
