package app.memento.telework

import java.time.DayOfWeek
import java.time.LocalDate
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToLong

/**
 * Télétravail: remote work by half-day against the Geneva 40 % threshold, in telework/telework.json
 * (`{"remote_days": [4, 5], "overrides": {"2026-03-02": {"am": "leave", "pm": ""}}}`, 0 = Sunday … 6 = Saturday).
 * The same rules as the Python core (core/telework.py) and PersonalDashboard; unknown keys of the file are kept.
 */
enum class HalfState(val key: String, val label: String) {
    LEAVE("leave", "Congé"), REMOTE("remote", "Télétravail"), OFFICE("office", "Bureau");

    companion object {
        fun of(key: Any?): HalfState? = entries.firstOrNull { it.key == key }
    }
}

/** An override: null halves follow the default of the weekday. */
data class Halves(val am: HalfState?, val pm: HalfState?)

data class Telework(
    val remoteDays: Set<Int> = DEFAULT_REMOTE_DAYS,
    val overrides: Map<LocalDate, Halves> = emptyMap(),
    val extra: Map<String, Any?> = emptyMap(),
) {
    fun toJson(): Map<String, Any?> = LinkedHashMap(extra).apply {
        put("remote_days", remoteDays.sorted().map { it.toLong() })
        put("overrides", overrides.toSortedMap().entries.associateTo(LinkedHashMap()) { (d, h) ->
            d.toString() to linkedMapOf("am" to (h.am?.key ?: ""), "pm" to (h.pm?.key ?: ""))
        })
    }

    /**
     * Sets the halves of [dates]: [Choice.Keep] leaves a half as it is, [Choice.Default] follows the weekday's default,
     * else the state.
     */
    fun apply(dates: Collection<LocalDate>, am: Choice, pm: Choice): Telework {
        val out = LinkedHashMap(overrides)
        for (d in dates) {
            val cur = out[d] ?: Halves(null, null)
            val next = Halves(am.on(cur.am), pm.on(cur.pm))
            if (next.am == null && next.pm == null) out.remove(d) else out[d] = next
        }
        return copy(overrides = out)
    }

    sealed interface Choice {
        fun on(cur: HalfState?): HalfState?
        data object Keep : Choice { override fun on(cur: HalfState?) = cur }
        data object Default : Choice { override fun on(cur: HalfState?): HalfState? = null }
        data class Set(val state: HalfState) : Choice { override fun on(cur: HalfState?) = state }
    }

    companion object {
        const val PATH = "telework/telework.json"
        val DEFAULT_REMOTE_DAYS = setOf(4, 5)

        fun parse(data: Map<String, Any?>?): Telework {
            if (data == null) return Telework()
            val days = (data["remote_days"] as? List<*>)?.mapNotNull { (it as? Number)?.toInt()?.takeIf { d -> d in 0..6 } }?.toSet()
            val overrides = LinkedHashMap<LocalDate, Halves>()
            (data["overrides"] as? Map<*, *>)?.forEach { (k, v) ->
                val d = runCatching { LocalDate.parse(k.toString()) }.getOrNull() ?: return@forEach
                val m = v as? Map<*, *> ?: return@forEach
                val h = Halves(HalfState.of(m["am"]), HalfState.of(m["pm"]))
                if (h.am != null || h.pm != null) overrides[d] = h
            }
            return Telework(days ?: DEFAULT_REMOTE_DAYS, overrides, data.filterKeys { it != "remote_days" && it != "overrides" })
        }
    }
}

/** 0 = Sunday … 6 = Saturday, the numbering of the file. */
fun LocalDate.fileWeekday(): Int = dayOfWeek.value % 7

object GenevaHolidays {
    /** Easter Sunday (Meeus/Jones/Butcher). */
    fun easter(year: Int): LocalDate {
        val a = year % 19; val b = year / 100; val c = year % 100
        val d = b / 4; val e = b % 4
        val f = (b + 8) / 25; val g = (b - f + 1) / 3
        val h = (19 * a + b - d - g + 15) % 30
        val i = c / 4; val k = c % 4
        val l = (32 + 2 * e + 2 * i - h - k) % 7
        val m = (a + 11 * h + 22 * l) / 451
        val month = (h + l - 7 * m + 114) / 31
        val day = (h + l - 7 * m + 114) % 31 + 1
        return LocalDate.of(year, month, day)
    }

    /** The Thursday after the first Sunday of September. */
    fun jeuneGenevois(year: Int): LocalDate {
        val sep1 = LocalDate.of(year, 9, 1)
        val untilSunday = (7 - sep1.dayOfWeek.value) % 7
        return sep1.plusDays(untilSunday + 4L)
    }

    fun of(year: Int): Map<LocalDate, String> {
        val e = easter(year)
        return sortedMapOf(
            LocalDate.of(year, 1, 1) to "Nouvel An",
            e.minusDays(2) to "Vendredi saint",
            e to "Pâques",
            e.plusDays(1) to "Lundi de Pâques",
            e.plusDays(39) to "Ascension",
            e.plusDays(49) to "Pentecôte",
            e.plusDays(50) to "Lundi de Pentecôte",
            LocalDate.of(year, 8, 1) to "Fête nationale",
            jeuneGenevois(year) to "Jeûne genevois",
            LocalDate.of(year, 12, 25) to "Noël",
            LocalDate.of(year, 12, 31) to "Restauration genevoise",
        )
    }
}

data class TeleworkDay(
    val date: LocalDate,
    val weekend: Boolean,
    val holiday: String?,
    val am: HalfState?, // effective; null when not worked
    val pm: HalfState?,
    val overridden: Boolean,
) {
    val workable: Boolean get() = !weekend && holiday == null
}

data class TeleworkYear(
    val year: Int,
    val days: List<TeleworkDay>,
    val worked: Double,
    val remote: Double,
    val onSite: Double,
    val leave: Double,
    val remotePct: Double,
    val onSitePct: Double,
    val overThreshold: Boolean,
    val toRecover: Double,
) {
    companion object {
        const val THRESHOLD_PCT = 40.0

        fun compute(year: Int, tw: Telework): TeleworkYear {
            val holidays = GenevaHolidays.of(year)
            val days = ArrayList<TeleworkDay>(366)
            var worked = 0; var remote = 0; var leave = 0
            var d = LocalDate.of(year, 1, 1)
            while (d.year == year) {
                val weekend = d.dayOfWeek == DayOfWeek.SATURDAY || d.dayOfWeek == DayOfWeek.SUNDAY
                val holiday = holidays[d]
                val ov = tw.overrides[d]
                var am: HalfState? = null; var pm: HalfState? = null
                if (!weekend && holiday == null) {
                    val def = if (d.fileWeekday() in tw.remoteDays) HalfState.REMOTE else HalfState.OFFICE
                    am = ov?.am ?: def
                    pm = ov?.pm ?: def
                    for (st in listOf(am, pm)) when (st) {
                        HalfState.LEAVE -> leave++
                        HalfState.REMOTE -> { worked++; remote++ }
                        HalfState.OFFICE -> worked++
                    }
                }
                days.add(TeleworkDay(d, weekend, holiday, am, pm, ov != null && !weekend && holiday == null))
                d = d.plusDays(1)
            }
            fun pct(n: Int) = if (worked > 0) (n.toDouble() / worked * 10000).roundToLong() / 100.0 else 0.0
            val remotePct = pct(remote)
            val over = remotePct > THRESHOLD_PCT
            val toRecover = if (over) max(0.0, ceil(remote - THRESHOLD_PCT / 100 * worked)) / 2 else 0.0
            return TeleworkYear(year, days, worked / 2.0, remote / 2.0, (worked - remote) / 2.0, leave / 2.0,
                remotePct, pct(worked - remote), over, toRecover)
        }
    }
}
