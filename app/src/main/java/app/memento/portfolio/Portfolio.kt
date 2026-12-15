package app.memento.portfolio

import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * Portfolio: net worth by asset, in portfolio/portfolio.json (PersonalDashboard's format, imported as is; see the
 * Python core's portfolio.py for the layout). Asset ids are stable (rate keys such as `livret_12` name them); holdings
 * are addressed by their index in the asset. Unknown keys are kept. Immutable: every change returns a new value.
 */
enum class AssetType(val key: String, val label: String) {
    IMMOBILIER("immobilier", "Immobilier"),
    FOND_EURO("fond_euro", "Fonds euro"),
    LIVRET("livret", "Livret"),
    BOURSE("bourse", "Bourse"),
    CRYPTO("crypto", "Crypto"),
    STRUCTURE("structure", "Produit structuré"),
    DETTE("dette", "Dette");

    val tickers: Boolean get() = this == BOURSE || this == CRYPTO
    /** One projection rate typed on the asset itself. */
    val rated: Boolean get() = this == LIVRET || this == FOND_EURO || this == STRUCTURE || this == IMMOBILIER

    companion object {
        fun of(key: String?): AssetType? = entries.firstOrNull { it.key == key }
    }
}

data class Holding(val ticker: String, val shares: Double)

data class Loan(val startDate: LocalDate, val months: Int, val taeg: Double, val borrowed: Double) {
    val monthly: Double get() = Finance.monthlyPayment(borrowed, taeg, months)
    fun remaining(on: LocalDate): Double = Finance.remainingCapital(startDate, months, taeg, borrowed, on)
}

data class Asset(
    val id: Int,
    val type: AssetType,
    val name: String,
    val value: Double = 0.0,
    val createdAt: String = "",
    val updatedAt: String = "",
    val holdings: List<Holding> = emptyList(),
    val loan: Loan? = null,
    val extra: Map<String, Any?> = emptyMap(),
)

data class Rate(val key: String, val label: String, val rate: Double, val sourceUrl: String = "", val override: Double? = null) {
    val effective: Double get() = override ?: rate
}

data class Portfolio(
    val assets: List<Asset> = emptyList(),
    val categories: Map<String, String> = emptyMap(),
    val rates: List<Rate> = emptyList(),
    val extra: Map<String, Any?> = emptyMap(),
) {
    fun asset(id: Int): Asset = assets.firstOrNull { it.id == id } ?: throw NoSuchElementException("actif introuvable")

    val sortedAssets: List<Asset> get() = assets.sortedWith(compareBy({ it.type.ordinal }, { it.name.lowercase() }))

    fun rate(key: String): Rate? = rates.firstOrNull { it.key == key }

    fun holdingRateKey(ticker: String): String = categories[ticker]?.let { categoryKey(it) } ?: tickerKey(ticker)

    fun tickers(bourseOnly: Boolean = false): List<String> =
        assets.filter { it.type.tickers && (!bourseOnly || it.type == AssetType.BOURSE) }.flatMap { a -> a.holdings.map { it.ticker } }.distinct()

    /** The rate typed on a single-rate asset; null when never set (0 % in the projection). */
    fun assetRate(a: Asset): Double? {
        val r = rate(accountKey(a.type, a.id)) ?: return null
        return r.override ?: r.rate.takeIf { it != 0.0 }
    }

    // ---- changes ----

    fun addAsset(type: AssetType, name: String, value: Double = 0.0, loan: Loan? = null, rate: Double? = null): Pair<Portfolio, Int> {
        require(name.isNotBlank()) { "le nom est obligatoire" }
        val now = nowIso()
        val id = (assets.maxOfOrNull { it.id } ?: 0) + 1
        val a = Asset(id, type, name.trim(), 0.0, now, now)
        return copy(assets = assets + a).withFields(id, value, loan, rate) to id
    }

    fun updateAsset(id: Int, name: String, value: Double = 0.0, loan: Loan? = null, rate: Double? = null): Portfolio {
        require(name.isNotBlank()) { "le nom est obligatoire" }
        return replace(id) { it.copy(name = name.trim(), updatedAt = nowIso()) }.withFields(id, value, loan, rate)
    }

    private fun withFields(id: Int, value: Double, loan: Loan?, rate: Double?): Portfolio {
        var out = replace(id) { a ->
            a.copy(
                value = if (a.type.tickers || a.type == AssetType.DETTE) 0.0 else value,
                loan = if (a.type == AssetType.DETTE && loan != null) loan else a.loan,
            )
        }
        val a = out.asset(id)
        if (a.type.rated) {
            val key = accountKey(a.type, a.id)
            val r = (out.rate(key) ?: Rate(key, a.name, 0.0)).copy(label = a.name, override = rate)
            out = out.copy(rates = out.rates.filter { it.key != key } + r)
        }
        return out
    }

    fun deleteAsset(id: Int): Portfolio {
        val a = asset(id)
        val key = accountKey(a.type, a.id)
        return copy(assets = assets.filter { it.id != id }, rates = rates.filter { it.key != key })
    }

    /** Adds a holding ([index] null) or replaces the one at [index]. */
    fun setHolding(assetId: Int, index: Int?, ticker: String, shares: Double): Portfolio {
        val t = cleanTicker(ticker)
        require(t.isNotEmpty()) { "le ticker est obligatoire" }
        return replace(assetId) { a ->
            val hs = a.holdings.toMutableList()
            if (index == null) hs.add(Holding(t, shares)) else hs[index] = Holding(t, shares)
            a.copy(holdings = hs, updatedAt = nowIso())
        }
    }

    fun deleteHolding(assetId: Int, index: Int): Portfolio =
        replace(assetId) { a -> a.copy(holdings = a.holdings.filterIndexed { i, _ -> i != index }, updatedAt = nowIso()) }

    fun setCategory(ticker: String, category: String): Portfolio {
        val c = category.trim()
        return copy(categories = if (c.isEmpty()) categories - ticker else categories + (ticker to c))
    }

    fun setRateOverride(key: String, override: Double?): Portfolio =
        copy(rates = rates.map { if (it.key == key) it.copy(override = override) else it })

    /** A computed rate (CAGR): the user's override is kept. */
    fun upsertRate(key: String, label: String, rate: Double, sourceUrl: String): Portfolio {
        val cur = rate(key)
        return if (cur == null) copy(rates = rates + Rate(key, label, rate, sourceUrl))
        else copy(rates = rates.map { if (it.key == key) it.copy(label = label, rate = rate, sourceUrl = sourceUrl) else it })
    }

    private fun replace(id: Int, f: (Asset) -> Asset): Portfolio {
        asset(id)
        return copy(assets = assets.map { if (it.id == id) f(it) else it })
    }

    // ---- file ----

    fun toJson(): Map<String, Any?> = LinkedHashMap(extra).apply {
        put("assets", assets.map { a ->
            LinkedHashMap(a.extra).apply {
                put("id", a.id.toLong()); put("type", a.type.key); put("name", a.name); put("value", a.value)
                put("created_at", a.createdAt); put("updated_at", a.updatedAt)
                put("holdings", a.holdings.map { linkedMapOf("ticker" to it.ticker, "shares" to it.shares) })
                a.loan?.let {
                    put("dette", linkedMapOf("start_date" to it.startDate.toString(), "duration_months" to it.months.toLong(),
                        "taeg" to it.taeg, "amount_borrowed" to it.borrowed))
                }
            }
        })
        put("ticker_categories", categories.toSortedMap())
        put("projection_rates", rates.map {
            linkedMapOf("key" to it.key, "label" to it.label, "rate" to it.rate, "source_url" to it.sourceUrl, "rate_override" to it.override)
        })
    }

    companion object {
        const val PATH = "portfolio/portfolio.json"
        private val KNOWN = setOf("id", "type", "name", "value", "created_at", "updated_at", "holdings", "dette")

        fun nowIso(): String = Instant.now().truncatedTo(ChronoUnit.MILLIS).toString()
        fun cleanTicker(raw: String): String = raw.trim().uppercase()
        fun categoryKey(category: String) = "category_" + category.lowercase().replace(" ", "_")
        fun tickerKey(ticker: String) = "ticker_$ticker"
        fun accountKey(type: AssetType, id: Int) = "${type.key}_$id"

        private fun num(v: Any?): Double = (v as? Number)?.toDouble()?.takeIf { !it.isNaN() } ?: (v as? String)?.toDoubleOrNull() ?: 0.0

        fun parse(data: Map<String, Any?>?): Portfolio {
            if (data == null) return Portfolio()
            val assets = (data["assets"] as? List<*>).orEmpty().mapNotNull { raw ->
                val a = raw as? Map<*, *> ?: return@mapNotNull null
                val id = (a["id"] as? Number)?.toInt() ?: return@mapNotNull null
                val type = AssetType.of(a["type"] as? String) ?: return@mapNotNull null
                val d = a["dette"] as? Map<*, *>
                val loan = d?.let {
                    runCatching { Loan(LocalDate.parse(it["start_date"].toString()), num(it["duration_months"]).toInt(), num(it["taeg"]), num(it["amount_borrowed"])) }.getOrNull()
                }
                val holdings = (a["holdings"] as? List<*>).orEmpty().mapNotNull { h ->
                    val m = h as? Map<*, *> ?: return@mapNotNull null
                    val t = cleanTicker(m["ticker"]?.toString() ?: "").ifEmpty { return@mapNotNull null }
                    Holding(t, num(m["shares"]))
                }
                @Suppress("UNCHECKED_CAST")
                Asset(id, type, a["name"]?.toString() ?: "", num(a["value"]), a["created_at"]?.toString() ?: "",
                    a["updated_at"]?.toString() ?: "", holdings, loan, (a as Map<String, Any?>).filterKeys { it !in KNOWN })
            }
            val categories = (data["ticker_categories"] as? Map<*, *>).orEmpty()
                .mapNotNull { (k, v) -> v?.toString()?.takeIf { it.isNotBlank() }?.let { k.toString() to it } }.toMap()
            val rates = (data["projection_rates"] as? List<*>).orEmpty().mapNotNull { raw ->
                val r = raw as? Map<*, *> ?: return@mapNotNull null
                val key = r["key"]?.toString()?.ifEmpty { null } ?: return@mapNotNull null
                Rate(key, r["label"]?.toString() ?: "", num(r["rate"]), r["source_url"]?.toString() ?: "", r["rate_override"]?.let { num(it) })
            }
            return Portfolio(assets, categories, rates, data.filterKeys { it != "assets" && it != "ticker_categories" && it != "projection_rates" })
        }
    }
}
