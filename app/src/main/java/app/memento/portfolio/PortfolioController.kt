package app.memento.portfolio

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.memento.JsonDoc
import app.memento.NoteRepository
import app.memento.Settings
import app.memento.Snack
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The Portfolio module: the file's data, the device's quotes, what the screen shows (summary, projection, history)
 * and the edits, each saved at once. Quotes refresh once per calendar day when the module opens (or on demand);
 * a failed refresh keeps the page and records nothing, so the next opening retries.
 */
class PortfolioController(
    app: Application,
    private val repo: NoteRepository,
    private val settings: Settings,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val say: (Snack) -> Unit,
    private val syncing: () -> Boolean,
    private val http: Http = UrlHttp,
) {
    enum class View(val label: String) { CHARTS("Répartition"), PROJECTION("Projection"), HISTORY("Historique") }

    sealed interface HistoryState {
        data object Loading : HistoryState
        data class Ready(val history: Market.History) : HistoryState
        data class Failed(val message: String) : HistoryState
    }

    private val pricesFile = File(app.filesDir, "portfolio/prices.json")
    private var doc: JsonDoc? = null

    var portfolio by mutableStateOf<Portfolio?>(null)
        private set
    var prices by mutableStateOf(Prices())
        private set
    var summary by mutableStateOf<Summary?>(null)
        private set
    var projection by mutableStateOf<Projection?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var refreshing by mutableStateOf(false)
        private set
    var refreshError by mutableStateOf<String?>(null)
        private set
    var view by mutableStateOf(View.CHARTS)
    var confidential by mutableStateOf(settings.portfolioConfidential)
        private set
    var range by mutableStateOf(Market.Range.entries.firstOrNull { it.key == settings.portfolioRange } ?: Market.Range.MONTH)
        private set
    val histories = mutableStateMapOf<Market.Range, HistoryState>()

    fun toggleConfidential() {
        confidential = !confidential
        settings.portfolioConfidential = confidential
    }

    /** Reads the file (again when it changed on disk, or [force]) and the quotes cache; refreshes stale quotes. */
    fun load(force: Boolean = false) {
        scope.launch {
            val result = withContext(io) {
                val cur = doc
                if (portfolio != null && !force && cur != null && !cur.changedOnDisk()) return@withContext null
                val d = JsonDoc(repo.fs, Portfolio.PATH)
                runCatching { Triple(d, Portfolio.parse(d.load()), Prices.load(pricesFile)) }
            } ?: return@launch
            result.onSuccess { (d, p, q) ->
                doc = d; prices = q; error = null
                show(p)
                if (q.stale() && p.tickers().isNotEmpty()) refresh()
            }.onFailure { error = it.message }
        }
    }

    private fun show(p: Portfolio) {
        portfolio = p
        val q = prices.quotes
        summary = Summary.of(p, q)
        projection = Projection.of(p, q)
    }

    private var refreshJob: Job? = null

    /** New quotes, then the CAGR of the stock categories (as PersonalDashboard's "Actualiser"). */
    fun refresh() {
        if (refreshJob?.isActive == true) return
        val p = portfolio ?: return
        refreshing = true
        refreshError = null
        refreshJob = scope.launch {
            try {
                val fresh = withContext(Dispatchers.IO) { runCatching { Market.refreshPrices(http, p, prices) } }
                fresh.onFailure { refreshError = it.message }
                fresh.onSuccess { q ->
                    prices = q
                    withContext(io) { runCatching { q.save(pricesFile) } }
                    show(portfolio ?: p)
                    if (p.tickers(bourseOnly = true).isNotEmpty() && !syncing()) {
                        val rated = withContext(Dispatchers.IO) { runCatching { Market.refreshCagrs(http, portfolio ?: p) } }.getOrNull()
                        if (rated != null && rated.rates != (portfolio ?: p).rates) change(quiet = true) { cur -> rated.rates.fold(cur) { acc, r -> acc.upsertRate(r.key, r.label, r.rate, r.sourceUrl) } }
                    }
                    histories.clear()
                }
            } finally {
                refreshing = false
            }
        }
    }

    fun showRange(r: Market.Range, retry: Boolean = false) {
        range = r
        settings.portfolioRange = r.key
        val cur = histories[r]
        if (cur is HistoryState.Ready && !retry || cur is HistoryState.Loading) return
        val p = portfolio ?: return
        histories[r] = HistoryState.Loading
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { Market.history(http, p, r) } }
            histories[r] = result.fold({ HistoryState.Ready(it) }, { HistoryState.Failed(it.message ?: "historique indisponible") })
        }
    }

    // ---- edits ----

    fun saveAsset(id: Int?, type: AssetType, name: String, value: Double, loan: Loan?, rate: Double?) = change {
        if (id == null) it.addAsset(type, name, value, loan, rate).first else it.updateAsset(id, name, value, loan, rate)
    }

    fun deleteAsset(id: Int) {
        val before = portfolio ?: return
        val name = before.asset(id).name
        change { it.deleteAsset(id) }
        say(Snack("« $name » supprimé", undo = { change { before } }))
    }

    fun setHolding(assetId: Int, index: Int?, ticker: String, shares: Double) {
        change { it.setHolding(assetId, index, ticker, shares) }
        val t = Portfolio.cleanTicker(ticker)
        if (t !in prices.quotes) refreshQuote(t)
    }

    fun deleteHolding(assetId: Int, index: Int) {
        val before = portfolio ?: return
        val t = before.asset(assetId).holdings[index].ticker
        change { it.deleteHolding(assetId, index) }
        say(Snack("Position $t supprimée", undo = { change { before } }))
    }

    fun setCategory(ticker: String, category: String) = change { it.setCategory(ticker, category) }

    fun setRateOverride(key: String, rate: Double?) = change { it.setRateOverride(key, rate) }

    /** A new ticker gets its price at once, without waiting for the next daily refresh. */
    private fun refreshQuote(ticker: String) {
        scope.launch {
            val q = withContext(Dispatchers.IO) { runCatching { Market.fetchQuote(http, ticker) } }
            q.onSuccess { quote ->
                prices = prices.copy(quotes = prices.quotes + (ticker to quote))
                withContext(io) { runCatching { prices.save(pricesFile) } }
                portfolio?.let { show(it) }
            }.onFailure { say(Snack("$ticker : ${it.message}")) }
        }
    }

    private fun change(quiet: Boolean = false, f: (Portfolio) -> Portfolio) {
        if (syncing()) { if (!quiet) say(Snack("Synchronisation en cours : réessaie dans quelques secondes")); return }
        val cur = portfolio ?: return
        val d = doc ?: return
        val next = try { f(cur) } catch (e: Exception) { say(Snack(e.message ?: "Modification impossible")); return }
        show(next)
        histories.clear()
        scope.launch {
            val failure = withContext(io) { runCatching { d.save(next.toJson()) }.exceptionOrNull() }
            if (failure != null) {
                say(Snack(failure.message ?: "Enregistrement impossible"))
                load(force = true)
            }
        }
    }
}
