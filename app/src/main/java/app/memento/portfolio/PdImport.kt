package app.memento.portfolio

import app.memento.Fs
import app.memento.agenda.Json
import app.memento.telework.Telework

/**
 * One-time import of PersonalDashboard's data (its portfolio.json and telework.json, our formats) into the Mémento
 * folder. Offered only while neither file of Mémento exists, so it never overwrites anything. Same as pdimport.py.
 */
object PdImport {
    class Refused(message: String) : Exception(message)

    data class Result(val assets: Int, val overrides: Int)

    fun available(fs: Fs): Boolean = !fs.exists(Portfolio.PATH) && !fs.exists(Telework.PATH)

    private fun parse(name: String, text: String?): Map<String, Any?>? {
        if (text.isNullOrBlank()) return null
        val v = try { Json.parse(text) } catch (e: Json.JsonException) { throw Refused("$name est illisible : ${e.message}") }
        @Suppress("UNCHECKED_CAST")
        return v as? Map<String, Any?> ?: throw Refused("$name n'est pas un fichier de PersonalDashboard")
    }

    fun run(fs: Fs, portfolioText: String?, teleworkText: String?): Result {
        if (!available(fs)) throw Refused("Des données Portfolio ou Télétravail existent déjà : import impossible")
        val p = parse("portfolio.json", portfolioText)
        val t = parse("telework.json", teleworkText)
        if (p == null && t == null) throw Refused("Ni portfolio.json ni telework.json trouvés")
        val portfolio = Portfolio.parse(p)
        val telework = Telework.parse(t)
        if (p != null) fs.writeText(Portfolio.PATH, Json.write(portfolio.toJson()) + "\n")
        if (t != null) fs.writeText(Telework.PATH, Json.write(telework.toJson()) + "\n")
        return Result(portfolio.assets.size, telework.overrides.size)
    }
}
