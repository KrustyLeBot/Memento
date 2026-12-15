package app.memento.portfolio

import app.memento.JsonDoc
import app.memento.agenda.Json
import app.memento.agenda.MemoryFs
import app.memento.telework.GenevaHolidays
import app.memento.telework.HalfState
import app.memento.telework.Halves
import app.memento.telework.Telework
import app.memento.telework.TeleworkYear
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.time.LocalDate

/**
 * Portfolio and Télétravail against the shared vectors of `testdata/portfolio/` (expected.json was computed by
 * PersonalDashboard's own code; windows/tests/test_portfolio.py checks the same values).
 */
class PortfolioTest {
    private val dir = File("../testdata/portfolio")
    private val today = LocalDate.of(2026, 12, 15)

    @Suppress("UNCHECKED_CAST")
    private fun json(name: String) = Json.parse(File(dir, name).readText()) as Map<String, Any?>
    private val expected = json("expected.json")
    private fun portfolio() = Portfolio.parse(json("portfolio.json"))
    private fun quotes() = Prices.load(File(dir, "prices.json")).quotes

    private fun num(v: Any?) = (v as Number).toDouble()

    @Test fun summaryMatchesPersonalDashboard() {
        val s = Summary.of(portfolio(), quotes(), today)
        assertEquals(num(expected["total"]), s.total, 0.01)
        (expected["by_type"] as Map<*, *>).forEach { (k, v) -> assertEquals(num(v), s.byType.getValue(AssetType.of(k as String)!!), 0.01) }
        assertEquals(listOf("MSCI World", "AIR.PA"), s.byCategory.keys.toList())
        (expected["by_category"] as Map<*, *>).forEach { (k, v) -> assertEquals(num(v), s.byCategory.getValue(k as String), 0.01) }
        (expected["account_values"] as Map<*, *>).forEach { (k, v) ->
            assertEquals(num(v), s.assets.first { it.asset.id == (k as String).toInt() }.value, 0.01)
        }
        val loan = s.assets.first { it.asset.type == AssetType.DETTE }
        val e = (expected["dettes"] as Map<*, *>)["6"] as Map<*, *>
        assertEquals(num(e["monthly_payment"]), loan.loanMonthly, 0.001)
        assertEquals(num(e["remaining_capital"]), loan.loanRemaining, 0.01)
        assertEquals(mapOf("Appartement" to null, "Livret A" to 2.4, "Assurance vie" to 2.5), s.accountRates.associate { it.asset.name to it.rate })
        assertEquals(mapOf("AIR.PA" to (11.3 to 6.0), "MSCI World" to (8.12 to null)), s.categoryRates.associate { it.label to (it.rate to it.override) })
    }

    @Test fun projectionMatchesPersonalDashboard() {
        val proj = Projection.of(portfolio(), quotes(), today).assets.associateBy { it.asset.id }
        val rows = expected["projection"] as List<*>
        assertEquals(rows.size, proj.size)
        for (r in rows) {
            r as Map<*, *>
            val a = proj.getValue(num(r["id"]).toInt())
            assertEquals(num(r["current"]), a.current, 0.01)
            if (a.rate != null) assertEquals(num(r["rate"]), a.rate!!, 0.001)
            (r["values"] as Map<*, *>).forEach { (y, v) -> assertEquals("${a.asset.name} +$y", num(v), a.values.getValue((y as String).toInt()), 0.01) }
        }
    }

    @Test fun fileRoundTripKeepsUnknownKeys() {
        val out = portfolio().toJson()
        @Suppress("UNCHECKED_CAST")
        val asset7 = (out["assets"] as List<Map<String, Any?>>).first { it["id"] == 7L }
        assertEquals("kept", asset7["note"])
        assertEquals(Json.write(out), Json.write(Portfolio.parse(Json.parse(Json.write(out)) as Map<String, Any?>).toJson()))
    }

    @Test fun changes() {
        var (p, id) = portfolio().addAsset(AssetType.LIVRET, "LDDS", 5000.0, rate = 3.0)
        assertEquals(8, id)
        assertEquals(3.0, p.rate("livret_8")!!.override)
        p = p.updateAsset(8, "LDDS perso", 6000.0, rate = null)
        assertEquals(6000.0, p.asset(8).value, 0.0)
        assertNull(p.rate("livret_8")!!.override)
        p = p.deleteAsset(8)
        assertNull(p.rate("livret_8"))
        p = p.setHolding(3, null, " msft ", 2.0)
        assertEquals("MSFT", p.asset(3).holdings.last().ticker)
        p = p.setCategory("AIR.PA", "Europe")
        assertEquals("category_europe", p.holdingRateKey("AIR.PA"))
        p = p.setCategory("AIR.PA", " ")
        assertFalse("AIR.PA" in p.categories)
        val loan = Loan(LocalDate.of(2026, 1, 10), 48, 0.0, 12000.0)
        assertEquals(11500.0, loan.remaining(LocalDate.of(2026, 3, 15)), 0.001)
    }

    @Test fun teleworkMatchesPersonalDashboard() {
        val s = TeleworkYear.compute(2026, Telework.parse(json("telework.json")))
        val e = expected["telework_2026"] as Map<*, *>
        assertEquals(listOf(e["worked"], e["remote"], e["on_site"], e["leave"]).map { num(it) }, listOf(s.worked, s.remote, s.onSite, s.leave))
        assertEquals(num(e["remote_pct"]), s.remotePct, 0.0)
        assertEquals(num(e["on_site_pct"]), s.onSitePct, 0.0)
        assertEquals(e["over"], s.overThreshold)
        assertEquals(num(e["to_recover"]), s.toRecover, 0.0)
        val holidays = (e["holidays"] as List<*>).map { (it as Map<*, *>)["date"] as String }.sorted()
        assertEquals(holidays, GenevaHolidays.of(2026).keys.map { it.toString() }.sorted())
        val over = TeleworkYear.compute(2025, Telework(setOf(1, 3, 5)))
        val o = expected["telework_2025_over"] as Map<*, *>
        assertEquals(listOf(o["worked"], o["remote"], o["remote_pct"], o["to_recover"]).map { num(it) }, listOf(over.worked, over.remote, over.remotePct, over.toRecover))
        assertTrue(over.overThreshold)
    }

    @Test fun teleworkApply() {
        val d1 = LocalDate.of(2026, 3, 2); val d2 = LocalDate.of(2026, 3, 3)
        var tw = Telework().apply(listOf(d1, d2), Telework.Choice.Set(HalfState.LEAVE), Telework.Choice.Keep)
        assertEquals(Halves(HalfState.LEAVE, null), tw.overrides[d1])
        tw = tw.apply(listOf(d1), Telework.Choice.Keep, Telework.Choice.Set(HalfState.REMOTE))
        assertEquals(Halves(HalfState.LEAVE, HalfState.REMOTE), tw.overrides[d1])
        tw = tw.apply(listOf(d1, d2), Telework.Choice.Default, Telework.Choice.Default)
        assertTrue(tw.overrides.isEmpty())
        val back = Telework.parse(Json.parse(Json.write(Telework(setOf(1), mapOf(d1 to Halves(HalfState.OFFICE, null))).toJson())) as Map<String, Any?>)
        assertEquals(Halves(HalfState.OFFICE, null), back.overrides[d1])
    }

    @Test fun historyAlignment() {
        val groups = listOf("MSCI World" to listOf("A" to 2.0, "B" to 1.0), "C" to listOf("C" to 1.0), "Z" to listOf("Z" to 1.0))
        val day = 86400L
        val quotes = listOf(
            Market.Closes("A", listOf(0, day, 2 * day), listOf(10.0, null, 12.0), 0),
            Market.Closes("B", listOf(day, 2 * day), listOf(5.0, 6.0), 0),
            Market.Closes("C", listOf(2 * day), listOf(100.0), 0),
        )
        val h = Market.buildHistory(Market.Range.MONTH, groups, quotes)
        assertEquals(listOf(0L, day * 1000, 2 * day * 1000), h.x)
        assertEquals(listOf(25.0, 25.0, 30.0), h.series[0].values)
        assertEquals(listOf(125.0, 125.0, 130.0), h.total)
        assertEquals(listOf("Z"), h.missing)
    }

    @Test fun cagrAndRefresh() {
        val year = 3600L * 8760
        assertEquals(10.0, Market.cagrFromSeries(listOf(0, 2 * year), listOf(100.0, 121.0)).first, 1e-9)
        val http = Http { url, _ ->
            when {
                "UNKNOWN" in url -> 404 to """{"chart":{"error":{"description":"No data found"}}}"""
                "range=1d" in url -> 200 to """{"chart":{"result":[{"meta":{"regularMarketPrice":10,"currency":"EUR"},"indicators":{"quote":[{"open":[9]}]}}]}}"""
                else -> 200 to """{"chart":{"result":[{"timestamp":[0,${2 * year}],"indicators":{"quote":[{"close":[100,121]}]}}]}}"""
            }
        }
        var p = portfolio().setHolding(3, null, "UNKNOWN", 1.0)
        val prices = Market.refreshPrices(http, p, Prices())
        assertEquals(10.0, prices.quotes.getValue("CW8.PA").price, 0.0)
        assertFalse("UNKNOWN" in prices.quotes)
        assertFalse(prices.stale())
        p = Market.refreshCagrs(http, p)
        assertEquals(10.0, p.rate("category_msci_world")!!.rate, 0.0)
        assertEquals(6.0, p.rate("ticker_AIR.PA")!!.override)
        val offline = Http { _, _ -> throw IOException("offline") }
        assertTrue(runCatching { Market.refreshPrices(offline, p, Prices()) }.isFailure)
    }

    @Test fun jsonDocRefusesUnseenVersions() {
        val fs = MemoryFs()
        val doc = JsonDoc(fs, Telework.PATH, retryDelayMs = 0)
        assertNull(doc.load())
        doc.save(mapOf("remote_days" to listOf(1L)))
        val other = JsonDoc(fs, Telework.PATH)
        other.load()
        other.save(mapOf("remote_days" to listOf(2L)))
        assertTrue(runCatching { doc.save(mapOf("remote_days" to listOf(3L))) }.exceptionOrNull() is JsonDoc.ExternalChangeException)
        fs.writeText(Telework.PATH, "{broken")
        assertTrue(runCatching { JsonDoc(fs, Telework.PATH, retryDelayMs = 0).load() }.exceptionOrNull() is JsonDoc.UnreadableException)
    }

    @Test fun importOnlyOnce() {
        val fs = MemoryFs()
        assertTrue(PdImport.available(fs))
        assertEquals(PdImport.Result(7, 5), PdImport.run(fs, File(dir, "portfolio.json").readText(), File(dir, "telework.json").readText()))
        assertFalse(PdImport.available(fs))
        assertTrue(runCatching { PdImport.run(fs, "{}", null) }.exceptionOrNull() is PdImport.Refused)
    }
}
