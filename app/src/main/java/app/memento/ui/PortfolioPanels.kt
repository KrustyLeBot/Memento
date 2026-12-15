package app.memento.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.memento.portfolio.AssetType
import app.memento.portfolio.Market
import app.memento.portfolio.PortfolioController
import app.memento.portfolio.Projection
import app.memento.portfolio.Summary
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

// ---- split charts ----

@Composable
fun SplitCharts(s: Summary, hidden: Boolean, sideBySide: Boolean) {
    val byType = s.byType.filterValues { it > 0 }.entries.map { it.key.label to it.value }
    val byCat = s.byCategory.filterValues { it > 0 }.entries.map { it.key to it.value }
    if (sideBySide && byCat.isNotEmpty()) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            DonutCard("Par type d'actif", byType, hidden, 0, Modifier.weight(1f))
            DonutCard("Bourse par catégorie", byCat, hidden, 3, Modifier.weight(1f))
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            DonutCard("Par type d'actif", byType, hidden, 0)
            if (byCat.isNotEmpty()) DonutCard("Bourse par catégorie", byCat, hidden, 3)
        }
    }
}

@Composable
private fun DonutCard(title: String, slices: List<Pair<String, Double>>, hidden: Boolean, colorOffset: Int, modifier: Modifier = Modifier) {
    var selected by remember(slices.map { it.first }) { mutableStateOf<Int?>(null) }
    val total = slices.sumOf { it.second }
    val colors = slices.indices.map { financeColor(it + colorOffset) }
    SectionCard(title, modifier) {
        if (slices.isEmpty()) {
            Text("Aucune valeur positive", color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@SectionCard
        }
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            DonutChart(slices.map { it.second }, colors, selected, { selected = if (it == selected) null else it }, Modifier.widthIn(max = 240.dp).fillMaxWidth()) {
                val sel = selected
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = 40.dp)) {
                    Text(if (sel == null) "Total" else slices[sel].first, style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                    Text(Fmt.eur(if (sel == null) total else slices[sel].second, hidden), style = MaterialTheme.typography.titleMedium, maxLines = 1)
                    if (sel != null) Text(Fmt.pct(slices[sel].second / total * 100, signed = false), style = MaterialTheme.typography.labelMedium, color = colors[sel])
                }
            }
        }
        Column {
            slices.forEachIndexed { i, (label, v) ->
                val on = selected == null || selected == i
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { selected = if (selected == i) null else i }.padding(vertical = 6.dp, horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LegendDot(colors[i].copy(alpha = if (on) 1f else 0.35f), Modifier.size(10.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        fontWeight = if (selected == i) FontWeight.SemiBold else null)
                    Text(Fmt.pct(v / total * 100, signed = false), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (!hidden) {
                        Spacer(Modifier.width(10.dp))
                        Text(Fmt.eur(v), style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.End, modifier = Modifier.widthIn(min = 72.dp))
                    }
                }
            }
        }
    }
}

// ---- projection rates ----

@Composable
fun RatesCard(s: Summary, open: (PortfolioDialog) -> Unit) {
    if (s.accountRates.isEmpty() && s.categoryRates.isEmpty()) return
    SectionCard("Taux de projection") {
        Text("Touchez un taux pour le modifier.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        s.accountRates.forEach { r ->
            RateRow(r.asset.name, r.asset.type.label, if (r.rate != null) Fmt.rate(r.rate!!) else "non défini", r.rate != null) {
                open(PortfolioDialog.EditRate(r.key, r.asset.name, r.rate, null))
            }
        }
        if (s.accountRates.isNotEmpty() && s.categoryRates.isNotEmpty()) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        s.categoryRates.forEach { r ->
            val sub = if (r.override != null) "CAGR auto ${Fmt.rate(r.rate)}" else "CAGR historique"
            RateRow(r.label, sub, Fmt.rate(r.override ?: r.rate), r.override != null) {
                open(PortfolioDialog.EditRate(r.key, r.label, r.override, r.rate))
            }
        }
    }
}

@Composable
private fun RateRow(name: String, sub: String, value: String, set: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(vertical = 6.dp, horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Surface(
            shape = RoundedCornerShape(50),
            color = if (set) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest,
        ) {
            Text(value, Modifier.padding(horizontal = 10.dp, vertical = 4.dp), style = MaterialTheme.typography.labelMedium,
                color = if (set) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

// ---- projection ----

@Composable
fun ProjectionPanel(c: PortfolioController, wide: Boolean) {
    val p = c.projection ?: return
    val hidden = c.confidential
    val x = listOf(0.0) + Projection.YEARS.map { it.toDouble() }
    var picked by remember { mutableStateOf<Int?>(x.lastIndex) }
    val assets = p.assets
    val series = assets.mapIndexed { i, a ->
        ChartSeries(a.asset.name, financeColor(i), listOf(a.current) + Projection.YEARS.map { a.values.getValue(it) })
    } + ChartSeries("Total", MaterialTheme.colorScheme.primary, x.indices.map { i -> if (i == 0) p.total(0) else p.total(Projection.YEARS[i - 1]) }, emphasized = true)
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val pickedYear = picked?.let { x[it].toInt() } ?: 20
        SectionCard("Projection du patrimoine") {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(if (pickedYear == 0) "Aujourd'hui" else "Dans $pickedYear an${if (pickedYear > 1) "s" else ""}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(Fmt.eur(p.total(pickedYear), hidden), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                val diff = p.total(pickedYear) - p.total(0)
                if (pickedYear > 0) Text("${Fmt.signedEur(diff, hidden)} par rapport à aujourd'hui", style = MaterialTheme.typography.bodySmall, color = changeColor(diff))
            }
            LineChart(
                x, series, picked, { picked = it },
                xLabel = { if (it == 0.0) "Auj." else if (it.toInt() in setOf(1, 5, 10, 20) || wide) "+${it.toInt()}" else "" },
                yLabel = { if (hidden) "" else Fmt.compactEur(it) },
                modifier = Modifier.fillMaxWidth().height(if (wide) 300.dp else 240.dp),
            )
            Text("Touchez ou glissez sur la courbe pour choisir l'année.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        SectionCard("Par actif") {
            val cols = listOf(0, 5, 10, 20)
            if (wide) {
                Row(Modifier.fillMaxWidth()) {
                    Text("Actif", Modifier.weight(1.6f), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    cols.forEach { y -> Text(if (y == 0) "Auj." else "+$y ans", Modifier.weight(1f), textAlign = TextAlign.End, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    Text("Taux", Modifier.weight(0.9f), textAlign = TextAlign.End, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            assets.forEachIndexed { i, a ->
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                val v = { y: Int -> if (y == 0) a.current else a.values.getValue(y) }
                val rate = a.rate?.let { Fmt.rate(it) } ?: if (a.asset.type == AssetType.DETTE) "échéancier" else "stable"
                if (wide) {
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Row(Modifier.weight(1.6f), verticalAlignment = Alignment.CenterVertically) {
                            LegendDot(financeColor(i), Modifier.size(8.dp)); Spacer(Modifier.width(8.dp))
                            Column {
                                Text(a.asset.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(a.asset.type.label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        cols.forEach { y -> Text(Fmt.eur(v(y), hidden), Modifier.weight(1f), textAlign = TextAlign.End, style = MaterialTheme.typography.bodyMedium) }
                        Text(rate, Modifier.weight(0.9f), textAlign = TextAlign.End, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            LegendDot(financeColor(i), Modifier.size(8.dp)); Spacer(Modifier.width(8.dp))
                            Text(a.asset.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(rate, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Row(Modifier.fillMaxWidth().padding(start = 16.dp, top = 2.dp)) {
                            listOf(0, 10, 20).forEach { y ->
                                Column(Modifier.weight(1f)) {
                                    Text(if (y == 0) "Auj." else "+$y ans", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text(Fmt.eur(v(y), hidden), style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
            }
            HorizontalDivider()
            Row(Modifier.fillMaxWidth().padding(top = 2.dp)) {
                Text("Total", Modifier.weight(if (wide) 1.6f else 1f), style = MaterialTheme.typography.titleSmall)
                if (wide) {
                    cols.forEach { y -> Text(Fmt.eur(p.total(y), hidden), Modifier.weight(1f), textAlign = TextAlign.End, style = MaterialTheme.typography.titleSmall) }
                    Spacer(Modifier.weight(0.9f))
                } else {
                    Text("${Fmt.eur(p.total(0), hidden)} → ${Fmt.eur(p.total(20), hidden)}", style = MaterialTheme.typography.titleSmall)
                }
            }
        }
    }
}

// ---- history ----

private val dayShort = DateTimeFormatter.ofPattern("d MMM", Locale.FRANCE)
private val dayLong = DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.FRANCE)
private val monthYear = DateTimeFormatter.ofPattern("MMM yy", Locale.FRANCE)
private val hourShort = DateTimeFormatter.ofPattern("EEE HH'h'", Locale.FRANCE)
private val hourLong = DateTimeFormatter.ofPattern("EEE d MMM HH:mm", Locale.FRANCE)

/** Day slots are UTC midnights of the exchange's day; hour slots are real instants (shown in the device's zone). */
fun historySlot(range: Market.Range, ms: Long, long: Boolean): String {
    val i = Instant.ofEpochMilli(ms)
    return if (range.hourly) (if (long) hourLong else hourShort).format(i.atZone(ZoneId.systemDefault()))
    else (if (long) dayLong else if (range == Market.Range.FIVE_YEARS) monthYear else dayShort).format(i.atZone(ZoneOffset.UTC))
}

@Composable
fun HistoryPanel(c: PortfolioController) {
    LaunchedEffect(c.range) { c.showRange(c.range) }
    val hidden = c.confidential
    SectionCard("Historique boursier") {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Market.Range.entries.forEach { r ->
                FilterChip(selected = c.range == r, onClick = { c.showRange(r, retry = c.histories[r] is PortfolioController.HistoryState.Failed) }, label = { Text(r.label) })
            }
        }
        when (val st = c.histories[c.range]) {
            null, PortfolioController.HistoryState.Loading -> Box(Modifier.fillMaxWidth().height(260.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            is PortfolioController.HistoryState.Failed -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(st.message, color = MaterialTheme.colorScheme.error)
                TextButton(onClick = { c.showRange(c.range, retry = true) }) { Text("Réessayer") }
            }
            is PortfolioController.HistoryState.Ready -> HistoryContent(st.history, hidden)
        }
    }
}

@Composable
private fun HistoryContent(h: Market.History, hidden: Boolean) {
    if (h.x.size < 2) {
        Text("Aucune position en bourse à retracer.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    val total = "__total__"
    var selected by remember(h) { mutableStateOf(total) }
    var lo by remember(h) { mutableStateOf(0) }
    var hi by remember(h) { mutableStateOf(h.x.lastIndex) }
    var picked by remember(h) { mutableStateOf<Int?>(null) }
    val rows = listOf(Triple(total, "Total bourse", h.total)) + h.series.map { Triple(it.label, it.label, it.values) }
    val row = rows.firstOrNull { it.first == selected } ?: rows.first()
    val values = row.third
    val start = values[lo]
    val endIndex = picked ?: hi
    val end = values[endIndex]
    val diff = end - start
    val pct = if (start > 0) diff / start * 100 else null
    val trend = if (values[hi] < start) LossColor else GainColor

    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(row.second, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(Fmt.eur(end, hidden), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        Text("${Fmt.signedEur(diff, hidden)} · ${Fmt.pct(pct)}", style = MaterialTheme.typography.bodyMedium, color = if (diff < 0) LossColor else GainColor)
        Text(
            "${historySlot(h.range, h.x[lo], true)} → ${historySlot(h.range, h.x[endIndex], true)}",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    Box {
        HistoryChart(
            values, lo, hi, trend, picked, { picked = it }, { a, b -> lo = a; hi = b },
            yLabel = if (hidden) null else { v -> Fmt.compactEur(v) },
            xLabel = { historySlot(h.range, h.x[it], false) },
            modifier = Modifier.fillMaxWidth().height(240.dp),
        )
        if (lo > 0 || hi < h.x.lastIndex) {
            AssistChip(onClick = { lo = 0; hi = h.x.lastIndex; picked = null }, label = { Text("Tout afficher") }, modifier = Modifier.align(Alignment.TopStart))
        }
    }
    Text("Glissez pour lire une date, pincez pour zoomer. Valeur des positions actuelles aux cours passés.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (h.missing.isNotEmpty()) {
        Text("Sans historique Yahoo, non comptés : ${h.missing.joinToString()}.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }
    Column {
        rows.forEach { (key, label, vs) ->
            val a = vs[lo]; val b = vs[hi]
            val p = if (a > 0) (b - a) / a * 100 else null
            val on = key == selected
            val sub = h.series.firstOrNull { it.label == key }?.tickers?.takeIf { !(it.size == 1 && it[0] == key) }?.joinToString()
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                    .clickable { selected = key; picked = null }
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(width = 3.dp, height = 28.dp).clip(RoundedCornerShape(2.dp)).background(if (on) trend else Color.Transparent))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(label, style = MaterialTheme.typography.bodyMedium, fontWeight = if (on || key == total) FontWeight.SemiBold else null, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (sub != null) Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(Fmt.eur(b, hidden), style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.width(10.dp))
                Text(Fmt.pct(p), style = MaterialTheme.typography.bodySmall, color = changeColor(p), modifier = Modifier.widthIn(min = 64.dp), textAlign = TextAlign.End)
            }
        }
    }
}
