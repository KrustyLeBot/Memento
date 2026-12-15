package app.memento.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.memento.MainViewModel
import app.memento.suite.SuiteTopBar
import app.memento.telework.HalfState
import app.memento.telework.Telework
import app.memento.telework.TeleworkController
import app.memento.telework.TeleworkDay
import app.memento.telework.TeleworkYear
import app.memento.telework.fileWeekday
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/** The colours of the half-day states, the same on every platform. */
val OfficeColor = Color(0xFF4C7BD9)
val RemoteColor = Color(0xFF2E9E78)
val LeaveColor = Color(0xFFE0882A)
val HolidayColor = Color(0xFF9A6AD6)

fun HalfState.color(): Color = when (this) {
    HalfState.OFFICE -> OfficeColor
    HalfState.REMOTE -> RemoteColor
    HalfState.LEAVE -> LeaveColor
}

private val WEEKDAYS = listOf(1 to "Lun", 2 to "Mar", 3 to "Mer", 4 to "Jeu", 5 to "Ven")
private val dayFormat = DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", Locale.FRANCE)
private val shortDay = DateTimeFormatter.ofPattern("d MMM", Locale.FRANCE)

/**
 * The Télétravail module: the year's figures against the 40 % threshold, the default remote weekdays, and the year's
 * twelve months by half-day. Tap a day to set it; long-press then slide (or tap others) to select several. Months flow
 * in as many columns as the window holds: one on the folded Fold, two or three unfolded, in portrait or landscape.
 */
@Composable
@OptIn(ExperimentalMaterial3Api::class)
fun TeleworkScreen(vm: MainViewModel) {
    val t = vm.telework
    LaunchedEffect(Unit) { t.load() }
    var selection by remember { mutableStateOf<Set<LocalDate>>(emptySet()) }
    var editing by remember { mutableStateOf<List<LocalDate>?>(null) }
    var menu by remember { mutableStateOf(false) }
    var yearMenu by remember { mutableStateOf(false) }
    BackHandler(enabled = selection.isNotEmpty()) { selection = emptySet() }
    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) vm.importPersonalDashboard(uris)
    }

    Scaffold(
        topBar = {
            if (selection.isNotEmpty()) {
                TopAppBar(
                    title = { Text("${selection.size} jour${if (selection.size > 1) "s" else ""}") },
                    navigationIcon = { IconButton(onClick = { selection = emptySet() }) { Icon(Icons.Default.Close, "Annuler la sélection") } },
                    actions = { TextButton(onClick = { editing = selection.sorted() }) { Text("Modifier") } },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                )
            } else {
                SuiteTopBar("Télétravail") {
                    Box {
                        TextButton(onClick = { yearMenu = true }) {
                            Text(t.year.toString(), style = MaterialTheme.typography.titleMedium)
                            Icon(Icons.Default.ArrowDropDown, null)
                        }
                        DropdownMenu(yearMenu, { yearMenu = false }) {
                            t.years.forEach { y -> DropdownMenuItem({ Text(y.toString()) }, { yearMenu = false; selection = emptySet(); t.showYear(y) }) }
                        }
                    }
                    if (vm.pdImportAvailable) {
                        Box {
                            IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "Menu") }
                            DropdownMenu(menu, { menu = false }) {
                                DropdownMenuItem({ Text("Importer depuis PersonalDashboard") }, {
                                    menu = false
                                    vm.importPersonalDashboard(onFolderMissing = { pickFiles.launch(arrayOf("application/json", "text/*", "*/*")) })
                                }, leadingIcon = { Icon(Icons.Default.Download, null) })
                            }
                        }
                    }
                }
            }
        },
    ) { padding ->
        val s = t.summary
        val data = t.data
        when {
            t.error != null -> Box(Modifier.padding(padding).fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Text(t.error!!, color = MaterialTheme.colorScheme.error)
            }
            s == null || data == null -> Box(Modifier.padding(padding).fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            else -> {
                val grid = rememberLazyGridState()
                LaunchedEffect(s.year) {
                    // the current month in view when the year is this one
                    val today = LocalDate.now()
                    if (today.year == s.year) grid.scrollToItem(2 + today.monthValue - 1)
                }
                val months = remember(s) { s.days.groupBy { it.date.monthValue } }
                val wide = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp >= 600
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(300.dp), state = grid,
                    modifier = Modifier.padding(padding).fillMaxSize(),
                    contentPadding = PaddingValues(12.dp, 8.dp, 12.dp, 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item(span = { GridItemSpan(maxLineSpan) }, key = "stats") { StatsCard(s, wide) }
                    item(span = { GridItemSpan(maxLineSpan) }, key = "defaults") { DefaultsCard(data, t) }
                    items(months.keys.sorted(), key = { "m$it" }) { m ->
                        MonthCard(
                            YearMonth.of(s.year, m), months.getValue(m), selection,
                            onTap = { d ->
                                if (selection.isNotEmpty()) selection = if (d in selection) selection - d else selection + d
                                else editing = listOf(d)
                            },
                            onSelect = { selection = it },
                        )
                    }
                }
            }
        }
    }
    editing?.let { dates ->
        DaysSheet(t, dates, onDone = { applied -> editing = null; if (applied) selection = emptySet() })
    }
}

@Composable
private fun StatsCard(s: TeleworkYear, wide: Boolean) {
    val over = s.overThreshold
    val accent = if (over) MaterialTheme.colorScheme.error else RemoteColor
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer), shape = RoundedCornerShape(24.dp)) {
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(Fmt.num(s.remotePct, 2) + " %", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.SemiBold, color = accent)
                Spacer(Modifier.width(10.dp))
                Text("de télétravail en ${s.year}", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 6.dp))
            }
            ThresholdGauge(s.remotePct, accent)
            Text(
                if (over) "Au-dessus du seuil de 40 % : encore ${Fmt.days(s.toRecover)} jour${if (s.toRecover > 1) "s" else ""} au bureau pour y revenir."
                else "Sous le seuil de 40 % (canton de Genève, fériés compris).",
                style = MaterialTheme.typography.bodyMedium, color = if (over) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            )
            val stats = listOf(
                Triple("Travaillés", Fmt.days(s.worked), null),
                Triple("Bureau", Fmt.days(s.onSite), OfficeColor),
                Triple("Télétravail", Fmt.days(s.remote), RemoteColor),
                Triple("Congés", Fmt.days(s.leave), LeaveColor),
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                stats.forEach { (label, value, color) ->
                    Column(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(vertical = 10.dp, horizontal = 8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (color != null) { LegendDot(color, Modifier.size(8.dp)); Spacer(Modifier.width(5.dp)) }
                            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Text(value, style = if (wide) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            Text(
                "Présence : ${Fmt.num(s.onSitePct, 2)} % · jours comptés par demi-journée",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** The share of remote work on a 0–100 % bar, the 40 % threshold marked. */
@Composable
private fun ThresholdGauge(pct: Double, color: Color) {
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val mark = MaterialTheme.colorScheme.onSurface
    androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(14.dp)) {
        val r = size.height / 2
        drawRoundRect(track, cornerRadius = androidx.compose.ui.geometry.CornerRadius(r, r))
        val w = (pct / 100).coerceIn(0.0, 1.0).toFloat() * size.width
        if (w > 0) drawRoundRect(color, size = androidx.compose.ui.geometry.Size(maxOf(w, size.height), size.height), cornerRadius = androidx.compose.ui.geometry.CornerRadius(r, r))
        val x = size.width * 0.4f
        drawLine(mark, Offset(x, -3f), Offset(x, size.height + 3f), strokeWidth = 2.dp.toPx())
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun DefaultsCard(data: Telework, t: TeleworkController) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Télétravail par défaut", style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                WEEKDAYS.forEach { (d, label) ->
                    val on = d in data.remoteDays
                    FilterChip(selected = on, onClick = { t.setRemoteDays(if (on) data.remoteDays - d else data.remoteDays + d) }, label = { Text(label) })
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Legend(OfficeColor, "Bureau"); Legend(RemoteColor, "Télétravail"); Legend(LeaveColor, "Congé"); Legend(HolidayColor, "Férié")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(MaterialTheme.colorScheme.onSurface))
                    Spacer(Modifier.width(6.dp)); Text("Modifié", style = MaterialTheme.typography.bodySmall)
                }
            }
            Text(
                "Touchez un jour pour le modifier (matin / après-midi). Appui long puis glissez pour sélectionner plusieurs jours.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun Legend(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(12.dp).clip(RoundedCornerShape(3.dp)).background(color.copy(alpha = 0.55f)))
        Spacer(Modifier.width(6.dp)); Text(label, style = MaterialTheme.typography.bodySmall)
    }
}

/**
 * One month, Monday first. Taps go to [onTap]; a long press starts a selection that follows the finger within the
 * month ([onSelect] with the whole selection, the earlier one kept).
 */
@Composable
private fun MonthCard(month: YearMonth, days: List<TeleworkDay>, selection: Set<LocalDate>, onTap: (LocalDate) -> Unit, onSelect: (Set<LocalDate>) -> Unit) {
    val offset = month.atDay(1).dayOfWeek.value - 1
    val rows = (offset + days.size + 6) / 7
    val byIndex = { i: Int -> days.getOrNull(i - offset)?.takeIf { i >= offset } }
    val currentSelection by rememberUpdatedState(selection)
    val tap by rememberUpdatedState(onTap)
    val select by rememberUpdatedState(onSelect)
    val haptic = LocalHapticFeedback.current
    val today = LocalDate.now()
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(12.dp)) {
            val workedRemote = days.sumOf { d -> listOf(d.am, d.pm).count { it == HalfState.REMOTE } }
            val worked = days.sumOf { d -> listOf(d.am, d.pm).count { it == HalfState.REMOTE || it == HalfState.OFFICE } }
            Row(Modifier.fillMaxWidth().padding(start = 4.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(month.month.getDisplayName(TextStyle.FULL_STANDALONE, Locale.FRANCE).replaceFirstChar { it.uppercase() },
                    style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                if (worked > 0) Text("${Fmt.num(workedRemote * 100.0 / worked, 0)} % TT", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row(Modifier.fillMaxWidth()) {
                listOf("L", "M", "M", "J", "V", "S", "D").forEach {
                    Text(it, Modifier.weight(1f), textAlign = TextAlign.Center, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(4.dp))
            Column(
                Modifier.fillMaxWidth()
                    .pointerInput(month) {
                        fun at(p: Offset): TeleworkDay? {
                            val col = (p.x / (size.width / 7f)).toInt().coerceIn(0, 6)
                            val row = (p.y / (size.height / rows.toFloat())).toInt().coerceIn(0, rows - 1)
                            return byIndex(row * 7 + col)
                        }
                        detectTapGestures(onTap = { p -> at(p)?.takeIf { it.workable }?.let { tap(it.date) } })
                    }
                    .pointerInput(month) {
                        fun at(p: Offset): TeleworkDay? {
                            val col = (p.x / (size.width / 7f)).toInt().coerceIn(0, 6)
                            val row = (p.y / (size.height / rows.toFloat())).toInt().coerceIn(0, rows - 1)
                            return byIndex(row * 7 + col)
                        }
                        var base = emptySet<LocalDate>()
                        var anchor: LocalDate? = null
                        detectDragGesturesAfterLongPress(
                            onDragStart = { p ->
                                val d = at(p)?.takeIf { it.workable } ?: return@detectDragGesturesAfterLongPress
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                base = currentSelection
                                anchor = d.date
                                select(base + d.date)
                            },
                            onDrag = { change, _ ->
                                val a = anchor ?: return@detectDragGesturesAfterLongPress
                                val d = at(change.position) ?: return@detectDragGesturesAfterLongPress
                                val (from, to) = if (d.date < a) d.date to a else a to d.date
                                select(base + days.filter { it.workable && it.date >= from && it.date <= to }.map { it.date })
                            },
                            onDragEnd = { anchor = null },
                            onDragCancel = { anchor = null },
                        )
                    },
            ) {
                for (r in 0 until rows) {
                    Row(Modifier.fillMaxWidth()) {
                        for (c in 0..6) {
                            val d = byIndex(r * 7 + c)
                            Box(Modifier.weight(1f).aspectRatio(1f).padding(2.dp)) {
                                if (d != null) DayCell(d, d.date in selection, d.date == today)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DayCell(d: TeleworkDay, selected: Boolean, today: Boolean) {
    val shape = RoundedCornerShape(10.dp)
    val alpha = 0.42f
    Box(
        Modifier.fillMaxSize().clip(shape)
            .then(if (today) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, shape) else Modifier)
            .then(if (selected) Modifier.border(3.dp, MaterialTheme.colorScheme.onSurface, shape) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        when {
            d.holiday != null -> Box(Modifier.fillMaxSize().background(HolidayColor.copy(alpha = 0.30f)))
            d.weekend -> {}
            else -> Column(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f).fillMaxWidth().background((d.am ?: HalfState.OFFICE).color().copy(alpha = alpha)))
                Box(Modifier.height(1.dp).fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer))
                Box(Modifier.weight(1f).fillMaxWidth().background((d.pm ?: HalfState.OFFICE).color().copy(alpha = alpha)))
            }
        }
        Text(
            d.date.dayOfMonth.toString(), fontSize = 13.sp,
            fontWeight = if (today) FontWeight.Bold else FontWeight.Medium,
            color = if (d.weekend) MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f) else MaterialTheme.colorScheme.onSurface,
        )
        if (d.overridden) {
            Box(Modifier.align(Alignment.TopEnd).padding(3.dp).size(5.dp).clip(CircleShape).background(MaterialTheme.colorScheme.onSurface))
        }
    }
}

/** The halves' choices of the sheet: keep (several days only), the weekday's default, or a state. */
private sealed interface HalfChoice {
    data object Keep : HalfChoice
    data object Default : HalfChoice
    data class Set(val state: HalfState) : HalfChoice
}

private fun HalfChoice.toModel(): Telework.Choice = when (this) {
    HalfChoice.Keep -> Telework.Choice.Keep
    HalfChoice.Default -> Telework.Choice.Default
    is HalfChoice.Set -> Telework.Choice.Set(state)
}

/** Sets the morning and afternoon of [dates]; quick buttons set the whole day. [onDone] says whether it applied. */
@Composable
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
private fun DaysSheet(t: TeleworkController, dates: List<LocalDate>, onDone: (Boolean) -> Unit) {
    val single = dates.size == 1
    val tw = t.data ?: return
    val ov = if (single) tw.overrides[dates[0]] else null
    var am by remember(dates) { mutableStateOf<HalfChoice>(if (single) ov?.am?.let { HalfChoice.Set(it) } ?: HalfChoice.Default else HalfChoice.Keep) }
    var pm by remember(dates) { mutableStateOf<HalfChoice>(if (single) ov?.pm?.let { HalfChoice.Set(it) } ?: HalfChoice.Default else HalfChoice.Keep) }
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val apply = { a: HalfChoice, p: HalfChoice -> t.apply(dates, a.toModel(), p.toModel()); onDone(true) }
    ModalBottomSheet(onDismissRequest = { onDone(false) }, sheetState = state) {
        Column(Modifier.navigationBarsPadding().padding(horizontal = 20.dp).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Column {
                Text(
                    if (single) dayFormat.format(dates[0]).replaceFirstChar { it.uppercase() }
                    else "${dates.size} jours, du ${shortDay.format(dates.first())} au ${shortDay.format(dates.last())}",
                    style = MaterialTheme.typography.titleLarge,
                )
                if (single) {
                    val def = if (dates[0].fileWeekday() in tw.remoteDays) "Télétravail" else "Bureau"
                    Text("Par défaut ce jour-là : $def", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Text("Journée entière", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                HalfState.entries.forEach { st ->
                    OutlinedButton(onClick = { apply(HalfChoice.Set(st), HalfChoice.Set(st)) }) {
                        Box(Modifier.size(10.dp).clip(CircleShape).background(st.color())); Spacer(Modifier.width(8.dp)); Text(st.label)
                    }
                }
                OutlinedButton(onClick = { apply(HalfChoice.Default, HalfChoice.Default) }) { Text("Par défaut") }
            }
            HalfPicker("Matin", am, allowKeep = !single) { am = it }
            HalfPicker("Après-midi", pm, allowKeep = !single) { pm = it }
            Button(onClick = { apply(am, pm) }, Modifier.fillMaxWidth()) { Text("Appliquer") }
        }
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun HalfPicker(title: String, value: HalfChoice, allowKeep: Boolean, onChange: (HalfChoice) -> Unit) {
    val options = buildList<Pair<HalfChoice, String>> {
        if (allowKeep) add(HalfChoice.Keep to "Inchangé")
        add(HalfChoice.Default to "Défaut")
        HalfState.entries.forEach { add(HalfChoice.Set(it) to it.label) }
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            options.forEach { (choice, label) ->
                FilterChip(
                    selected = value == choice, onClick = { onChange(choice) }, label = { Text(label) },
                    leadingIcon = if (choice is HalfChoice.Set) ({ Box(Modifier.size(10.dp).clip(CircleShape).background(choice.state.color())) }) else null,
                )
            }
        }
    }
}
