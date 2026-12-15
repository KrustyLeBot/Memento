package app.memento.ui

import java.text.NumberFormat
import java.util.Locale
import kotlin.math.abs

/** Amounts of the Portfolio and Télétravail screens, French style; [HIDDEN] replaces amounts in confidential mode. */
object Fmt {
    const val HIDDEN = "••••"
    private val fr = Locale.FRANCE

    fun eur(v: Double, hidden: Boolean = false, decimals: Int = 0): String {
        if (hidden) return HIDDEN
        val f = NumberFormat.getCurrencyInstance(fr)
        f.maximumFractionDigits = decimals
        f.minimumFractionDigits = decimals
        return f.format(if (abs(v) < 0.5 && decimals == 0) 0.0 else v).replace(' ', ' ')
    }

    fun signedEur(v: Double, hidden: Boolean = false): String = if (hidden) HIDDEN else (if (v > 0) "+" else "") + eur(v)

    /** Axis labels: 1,2 M€, 350 k€, 900 €. */
    fun compactEur(v: Double): String {
        val a = abs(v)
        return when {
            a >= 1e6 -> num(v / 1e6, if (a >= 1e7) 0 else 1) + " M€"
            a >= 1e3 -> num(v / 1e3, if (a >= 1e4) 0 else 1) + " k€"
            else -> num(v, 0) + " €"
        }
    }

    fun num(v: Double, decimals: Int): String {
        val f = NumberFormat.getNumberInstance(fr)
        f.maximumFractionDigits = decimals
        f.minimumFractionDigits = 0
        return f.format(v).replace(' ', ' ')
    }

    /** Shares: up to 6 decimals, without trailing zeros. */
    fun shares(v: Double, hidden: Boolean = false): String = if (hidden) "••" else num(v, 6)

    fun pct(v: Double?, signed: Boolean = true): String {
        if (v == null || v.isNaN() || v.isInfinite()) return "—"
        val f = NumberFormat.getNumberInstance(fr)
        f.maximumFractionDigits = 2; f.minimumFractionDigits = 2
        return (if (signed && v > 0) "+" else "") + f.format(v) + " %"
    }

    fun rate(v: Double): String = num(v, 2) + " %/an"

    /** Half-day totals: 12, 12,5. */
    fun days(v: Double): String = if (v == Math.floor(v)) v.toLong().toString() else num(v, 1)

    /** A number typed by the user, comma or point. */
    fun parse(text: String): Double? = text.trim().replace(" ", "").replace(' ', ' ').replace(" ", "").replace(',', '.').toDoubleOrNull()
}
