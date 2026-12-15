package app.memento.portfolio

import java.time.LocalDate

data class Quote(val price: Double, val currency: String = "", val dayOpen: Double = 0.0) {
    val dayChangePct: Double? get() = if (dayOpen > 0) (price - dayOpen) / dayOpen * 100 else null
}

/** One holding as shown, with [index] its place in the asset's list (what edits address). */
data class Line(val index: Int, val ticker: String, val shares: Double, val price: Double, val value: Double, val dayChangePct: Double?, val category: String?)

data class AssetView(val asset: Asset, val value: Double, val lines: List<Line>, val loanMonthly: Double = 0.0, val loanRemaining: Double = 0.0)

data class AccountRate(val asset: Asset, val key: String, val rate: Double?)

data class CategoryRate(val label: String, val key: String, val rate: Double, val override: Double?, val sourceUrl: String)

/** The portfolio valued with the device's quotes: what the screen shows. Same rules as the Python core (portfolio.py). */
data class Summary(
    val total: Double,
    val byType: Map<AssetType, Double>,
    val byCategory: Map<String, Double>, // stock holdings by category (or ticker), largest first
    val assets: List<AssetView>,
    val accountRates: List<AccountRate>,
    val categoryRates: List<CategoryRate>,
) {
    companion object {
        fun of(p: Portfolio, quotes: Map<String, Quote>, today: LocalDate = LocalDate.now()): Summary {
            val byType = LinkedHashMap<AssetType, Double>()
            val byCategory = HashMap<String, Double>()
            val views = ArrayList<AssetView>()
            var total = 0.0
            for (a in p.sortedAssets) {
                var lines = emptyList<Line>()
                var monthly = 0.0; var remaining = 0.0
                val v = when {
                    a.type.tickers -> {
                        lines = a.holdings.mapIndexed { i, h ->
                            val q = quotes[h.ticker]
                            val price = q?.price ?: 0.0
                            val pos = price * h.shares
                            val cat = p.categories[h.ticker]
                            if (a.type == AssetType.BOURSE) byCategory.merge(cat ?: h.ticker, pos, Double::plus)
                            Line(i, h.ticker, h.shares, price, pos, q?.dayChangePct, cat)
                        }.sortedBy { it.ticker }
                        lines.sumOf { it.value }
                    }
                    a.type == AssetType.DETTE -> {
                        a.loan?.let { monthly = it.monthly; remaining = it.remaining(today) }
                        -remaining
                    }
                    else -> a.value
                }
                byType.merge(a.type, v, Double::plus)
                total += v
                views.add(AssetView(a, v, lines, monthly, remaining))
            }
            val accountRates = p.sortedAssets.filter { it.type.rated }.map { AccountRate(it, Portfolio.accountKey(it.type, it.id), p.assetRate(it)) }
            val keys = HashMap<String, String>()
            p.assets.filter { it.type == AssetType.BOURSE }.forEach { a -> a.holdings.forEach { keys[p.categories[it.ticker] ?: it.ticker] = p.holdingRateKey(it.ticker) } }
            val categoryRates = byCategory.keys.sorted().mapNotNull { label ->
                p.rate(keys[label] ?: "")?.let { CategoryRate(label, it.key, it.rate, it.override, it.sourceUrl) }
            }
            val sortedCats = byCategory.entries.sortedByDescending { it.value }.associateTo(LinkedHashMap()) { it.key to it.value }
            return Summary(total, byType, sortedCats, views, accountRates, categoryRates)
        }
    }
}
