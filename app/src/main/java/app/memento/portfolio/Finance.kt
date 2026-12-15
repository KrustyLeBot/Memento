package app.memento.portfolio

import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sign

/** Amortised loans (asset type "dette"): the formulas of PersonalDashboard and of the Python core (finance.py). */
object Finance {
    /** Half away from zero, as the old backend, so amounts match it to the cent. */
    fun round2(v: Double): Double = sign(v) * floor(abs(v) * 100 + 0.5) / 100

    fun monthlyPayment(borrowed: Double, taegPct: Double, months: Int): Double {
        if (months <= 0) return 0.0
        val r = taegPct / 12 / 100
        if (r == 0.0) return borrowed / months
        return borrowed * r / (1 - (1 + r).pow(-months))
    }

    /** Principal still owed on [asOf]; payments fall on the 1st of each month from the month after [start]. */
    fun remainingCapital(start: LocalDate, months: Int, taegPct: Double, borrowed: Double, asOf: LocalDate): Double {
        val r = taegPct / 12 / 100
        val m = monthlyPayment(borrowed, taegPct, months)
        val first = start.withDayOfMonth(1).plusMonths(1)
        if (asOf.isBefore(first)) return borrowed
        val paid = (asOf.year - first.year) * 12 + (asOf.monthValue - first.monthValue) + 1
        if (paid >= months) return 0.0
        if (r == 0.0) return max(0.0, borrowed - m * paid)
        val remaining = borrowed * (1 + r).pow(paid) - m * ((1 + r).pow(paid) - 1) / r
        return max(0.0, round2(remaining))
    }
}
