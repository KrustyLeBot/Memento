package app.memento.portfolio

import app.memento.agenda.Json
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Market data from Yahoo Finance: current quotes (kept in a file of the device, never synced), the CAGR of the stock
 * categories (written into the portfolio's projection rates) and the stock-market history of the holdings.
 * Same requests and rules as the Python core (market.py). Blocking: call off the main thread.
 */
class MarketException(message: String) : Exception(message)

fun interface Http {
    /** (status, body); throws IOException when the network does not answer. */
    fun get(url: String, headers: Map<String, String>): Pair<Int, String>
}

object UrlHttp : Http {
    override fun get(url: String, headers: Map<String, String>): Pair<Int, String> {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 20_000
        c.readTimeout = 20_000
        headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
        try {
            val code = c.responseCode
            val stream = if (code >= 400) c.errorStream else c.inputStream
            return code to (stream?.bufferedReader()?.use { it.readText() } ?: "")
        } finally {
            c.disconnect()
        }
    }
}

object Market {
    // Yahoo rejects requests without a browser-like User-Agent, throttles bursts, and sometimes only one host answers.
    private val HEADERS = mapOf("User-Agent" to "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36", "Accept" to "application/json")
    private val HOSTS = listOf("query1.finance.yahoo.com", "query2.finance.yahoo.com")
    private const val PARALLEL = 4

    enum class Range(val key: String, val label: String, val title: String, val yahoo: String, val interval: String, val hourly: Boolean) {
        WEEK("1S", "1S", "5 derniers jours de bourse", "5d", "1h", true),
        MONTH("1M", "1M", "30 derniers jours", "1mo", "1d", false),
        QUARTER("3M", "3M", "3 derniers mois", "3mo", "1d", false),
        YEAR("1A", "1A", "12 derniers mois", "1y", "1d", false),
        FIVE_YEARS("5A", "5A", "5 dernières années", "5y", "1wk", false),
    }

    private fun chart(http: Http, ticker: String, query: String): Map<*, *> {
        var failure: Exception? = null
        for (host in HOSTS) {
            try {
                val (status, body) = try {
                    http.get("https://$host/v8/finance/chart/${URLEncoder.encode(ticker, "UTF-8")}?$query", HEADERS)
                } catch (e: IOException) {
                    throw MarketException("réseau indisponible (${e.message ?: e.javaClass.simpleName})")
                }
                if (status == 429) throw MarketException("Yahoo refuse les requêtes trop nombreuses pour $ticker, réessaie dans une minute")
                val parsed = try { Json.parse(body) as? Map<*, *> } catch (_: Json.JsonException) { null }
                    ?: throw MarketException("réponse illisible pour $ticker (HTTP $status)")
                val c = parsed["chart"] as? Map<*, *>
                (c?.get("error") as? Map<*, *>)?.let { throw MarketException("$ticker : ${it["description"] ?: "erreur Yahoo"}") }
                return (c?.get("result") as? List<*>)?.firstOrNull() as? Map<*, *> ?: throw MarketException("aucune donnée pour $ticker")
            } catch (e: MarketException) {
                if (failure == null) failure = e
                val m = e.message.orEmpty().lowercase()
                if ("not found" in m || "no data found" in m) break
            }
        }
        throw failure!!
    }

    private fun series(r: Map<*, *>, key: String): List<Double?> =
        (((r["indicators"] as? Map<*, *>)?.get("quote") as? List<*>)?.firstOrNull() as? Map<*, *>)?.get(key)
            .let { it as? List<*> }.orEmpty().map { (it as? Number)?.toDouble() }

    private fun timestamps(r: Map<*, *>): List<Long> = (r["timestamp"] as? List<*>).orEmpty().map { (it as Number).toLong() }

    fun fetchQuote(http: Http, ticker: String): Quote {
        val r = chart(http, ticker, "range=1d&interval=1d")
        val meta = r["meta"] as? Map<*, *>
        return Quote((meta?.get("regularMarketPrice") as? Number)?.toDouble() ?: 0.0, meta?.get("currency")?.toString() ?: "",
            series(r, "open").firstOrNull() ?: 0.0)
    }

    /** (CAGR %, years) over the longest span of valid closes; at least one year of history. */
    fun cagrFromSeries(timestamps: List<Long>, closes: List<Double?>, ticker: String = ""): Pair<Double, Int> {
        val valid = closes.indices.filter { (closes[it] ?: 0.0) > 0 }
        if (timestamps.size < 2 || valid.size < 2) throw MarketException("données insuffisantes pour $ticker")
        val first = valid.first(); val last = valid.last()
        val years = (timestamps[last] - timestamps[first]) / 3600.0 / 8760
        if (years < 1) throw MarketException("moins d'un an d'historique pour $ticker")
        return ((closes[last]!! / closes[first]!!).pow(1 / years) - 1) * 100 to years.roundToInt()
    }

    fun fetchCagr(http: Http, ticker: String): Pair<Double, Int> {
        val r = chart(http, ticker, "range=max&interval=1mo")
        return cagrFromSeries(timestamps(r), series(r, "close"), ticker)
    }

    data class Closes(val ticker: String, val timestamps: List<Long>, val closes: List<Double?>, val gmtoffset: Long)

    fun fetchCloses(http: Http, ticker: String, range: Range): Closes {
        val r = chart(http, ticker, "range=${range.yahoo}&interval=${range.interval}")
        return Closes(ticker, timestamps(r), series(r, "close"), ((r["meta"] as? Map<*, *>)?.get("gmtoffset") as? Number)?.toLong() ?: 0)
    }

    /** [f] over [items], [PARALLEL] at a time; each result or its failure, in order. */
    fun <T, R> mapLimited(items: List<T>, f: (T) -> R): List<Result<R>> {
        if (items.isEmpty()) return emptyList()
        val pool = Executors.newFixedThreadPool(minOf(PARALLEL, items.size))
        try {
            return pool.invokeAll(items.map { Callable { runCatching { f(it) } } }).map { it.get() }
        } finally {
            pool.shutdown()
        }
    }

    /** New quotes for every ticker; unknown ones skipped. All failing (offline): throws, nothing recorded. */
    fun refreshPrices(http: Http, p: Portfolio, prices: Prices): Prices {
        val tickers = p.tickers()
        var quotes = prices.quotes
        if (tickers.isNotEmpty()) {
            val results = mapLimited(tickers) { fetchQuote(http, it) }
            val fresh = tickers.zip(results).mapNotNull { (t, r) -> r.getOrNull()?.let { t to it } }.toMap()
            if (fresh.isEmpty()) throw MarketException("actualisation impossible : ${results.first().exceptionOrNull()?.message}")
            quotes = quotes + fresh
        }
        return Prices(quotes, Instant.now())
    }

    /** One CAGR per category (its ticker with the longest history) and per uncategorised stock ticker. */
    fun refreshCagrs(http: Http, p: Portfolio): Portfolio {
        val tickers = p.tickers(bourseOnly = true)
        val results = tickers.zip(mapLimited(tickers) { fetchCagr(http, it) })
        var out = p
        val best = HashMap<String, Triple<Double, Int, String>>()
        for ((t, r) in results) {
            val (cagr, years) = r.getOrNull() ?: continue
            val cat = p.categories[t]
            if (cat != null) {
                if ((best[cat]?.second ?: -1) < years) best[cat] = Triple(cagr, years, t)
            } else {
                out = out.upsertRate(Portfolio.tickerKey(t), "$t ($years ans)", Finance.round2(cagr), "https://finance.yahoo.com/quote/$t/history/")
            }
        }
        for ((cat, b) in best) {
            out = out.upsertRate(Portfolio.categoryKey(cat), "$cat (${b.second} ans)", Finance.round2(b.first), "https://finance.yahoo.com/quote/${b.third}/history/")
        }
        return out
    }

    fun needsCagrs(p: Portfolio): Boolean = p.tickers(bourseOnly = true).any { p.rate(p.holdingRateKey(it)) == null }

    // ---- history ----

    data class Series(val label: String, val tickers: List<String>, val values: List<Double>)

    data class History(val range: Range, val x: List<Long>, val total: List<Double>, val series: List<Series>, val missing: List<String>)

    /** Stock holdings, shares summed per ticker, grouped by category (or the ticker itself), sorted by label. */
    fun bourseGroups(p: Portfolio): List<Pair<String, List<Pair<String, Double>>>> {
        val shares = LinkedHashMap<String, Double>()
        p.assets.filter { it.type == AssetType.BOURSE }.forEach { a ->
            a.holdings.filter { it.shares > 0 }.forEach { shares.merge(it.ticker, it.shares, Double::plus) }
        }
        return shares.entries.groupBy({ p.categories[it.key] ?: it.key }, { it.key to it.value })
            .toSortedMap().map { (label, hs) -> label to hs.sortedBy { it.first } }
    }

    private fun slot(ts: Long, gmtoffset: Long, hourly: Boolean): Long =
        if (hourly) ts / 3600 * 3600 * 1000
        else Instant.ofEpochSecond(ts + gmtoffset).atZone(ZoneOffset.UTC).toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

    /** Every ticker aligned on the union of their slots; a slot without a quote keeps the last close (the first one before the first quote). */
    fun buildHistory(range: Range, groups: List<Pair<String, List<Pair<String, Double>>>>, quotes: List<Closes>): History {
        val per = HashMap<String, Map<Long, Double>>()
        val slots = sortedSetOf<Long>()
        for (q in quotes) {
            val by = HashMap<Long, Double>()
            q.timestamps.zip(q.closes).forEach { (ts, c) ->
                if (c != null && c > 0) {
                    val s = slot(ts, q.gmtoffset, range.hourly)
                    by[s] = c; slots.add(s)
                }
            }
            if (by.isNotEmpty()) per[q.ticker] = by
        }
        val x = slots.toList()
        val filled = per.mapValues { (_, by) ->
            var last = by.getValue(x.first { it in by })
            x.map { s -> (by[s] ?: last).also { last = it } }
        }
        val series = groups.mapNotNull { (label, hs) ->
            val known = hs.filter { it.first in filled }
            if (known.isEmpty()) null
            else Series(label, known.map { it.first }, x.indices.map { i -> known.sumOf { (t, n) -> n * filled.getValue(t)[i] } })
        }
        val total = x.indices.map { i -> series.sumOf { it.values[i] } }
        val missing = groups.flatMap { (_, hs) -> hs.map { it.first } }.filter { it !in filled }
        return History(range, x, total, series, missing)
    }

    private class Cached(val at: Long, val key: String, val history: History)
    private val historyCache = HashMap<Range, Cached>()

    /** Kept 10 minutes in memory, dropped as soon as a position changes; never written to disk. */
    fun history(http: Http, p: Portfolio, range: Range): History {
        val groups = bourseGroups(p)
        if (groups.isEmpty()) return History(range, emptyList(), emptyList(), emptyList(), emptyList())
        val key = groups.toString()
        synchronized(historyCache) {
            historyCache[range]?.let { if (it.key == key && System.currentTimeMillis() - it.at < 600_000) return it.history }
        }
        val tickers = groups.flatMap { (_, hs) -> hs.map { it.first } }
        val results = mapLimited(tickers) { fetchCloses(http, it, range) }
        val quotes = results.mapNotNull { it.getOrNull() }
        if (quotes.isEmpty()) throw MarketException("historique indisponible : ${results.first().exceptionOrNull()?.message}")
        val h = buildHistory(range, groups, quotes)
        synchronized(historyCache) { historyCache[range] = Cached(System.currentTimeMillis(), key, h) }
        return h
    }
}

/** The quotes cache of the device (app files, not the synced folder). */
data class Prices(val quotes: Map<String, Quote> = emptyMap(), val lastRefresh: Instant? = null) {
    /** Prices refresh once per calendar day. */
    fun stale(now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): Boolean =
        lastRefresh == null || lastRefresh.atZone(zone).toLocalDate() != now.atZone(zone).toLocalDate()

    fun save(file: File) {
        val body = linkedMapOf<String, Any?>(
            "ticker_prices" to quotes.entries.associateTo(LinkedHashMap()) { (t, q) ->
                t to linkedMapOf("price" to q.price, "currency" to q.currency, "day_open" to q.dayOpen)
            },
            "last_refresh" to lastRefresh?.toString(),
        )
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, ".${file.name}.tmp")
        tmp.writeText(Json.write(body) + "\n")
        if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
    }

    companion object {
        fun load(file: File): Prices = try {
            val data = Json.parse(file.readText()) as Map<*, *>
            val quotes = (data["ticker_prices"] as? Map<*, *>).orEmpty().mapNotNull { (t, v) ->
                val q = v as? Map<*, *> ?: return@mapNotNull null
                t.toString() to Quote((q["price"] as? Number)?.toDouble() ?: 0.0, q["currency"]?.toString() ?: "", (q["day_open"] as? Number)?.toDouble() ?: 0.0)
            }.toMap()
            Prices(quotes, (data["last_refresh"] as? String)?.let { runCatching { Instant.parse(it) }.getOrNull() })
        } catch (_: Exception) {
            Prices()
        }
    }
}
