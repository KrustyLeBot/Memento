package app.memento.portfolio

import java.time.LocalDate
import kotlin.math.pow

/**
 * Wealth projection over 1–20 years: each asset grows at its rate compounded yearly; stocks at their categories'
 * CAGR weighted by value; crypto stays flat; a loan follows its schedule. Same as the Python core (projection.py).
 */
data class ProjectedAsset(val asset: Asset, val current: Double, val values: Map<Int, Double>, val rate: Double?)

data class Projection(val assets: List<ProjectedAsset>) {
    fun total(year: Int): Double = if (year == 0) assets.sumOf { it.current } else assets.sumOf { it.values.getValue(year) }

    companion object {
        val YEARS = listOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 20)

        fun of(p: Portfolio, quotes: Map<String, Quote>, today: LocalDate = LocalDate.now()): Projection {
            fun price(t: String) = quotes[t]?.price ?: 0.0
            val out = ArrayList<ProjectedAsset>()
            for (a in p.sortedAssets) {
                when (a.type) {
                    AssetType.CRYPTO -> {
                        val cur = a.holdings.sumOf { price(it.ticker) * it.shares }
                        out.add(ProjectedAsset(a, cur, YEARS.associateWith { cur }, null))
                        continue
                    }
                    AssetType.DETTE -> {
                        val loan = a.loan ?: continue
                        out.add(ProjectedAsset(a, -loan.remaining(today), YEARS.associateWith { -loan.remaining(today.plusYears(it.toLong())) }, null))
                        continue
                    }
                    else -> {}
                }
                val cur: Double
                val rate: Double
                if (a.type == AssetType.BOURSE) {
                    var total = 0.0; var weighted = 0.0
                    for (h in a.holdings) {
                        val pos = price(h.ticker) * h.shares
                        total += pos
                        p.rate(p.holdingRateKey(h.ticker))?.let { weighted += it.effective * pos }
                    }
                    cur = total
                    rate = if (total > 0) Finance.round2(weighted / total) else 0.0
                } else {
                    cur = a.value
                    rate = p.rate(Portfolio.accountKey(a.type, a.id))?.effective ?: 0.0
                }
                out.add(ProjectedAsset(a, cur, YEARS.associateWith { Finance.round2(cur * (1 + rate / 100).pow(it)) }, rate))
            }
            return Projection(out)
        }
    }
}
