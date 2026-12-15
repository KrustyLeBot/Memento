package app.memento

import app.memento.agenda.Json

/**
 * A JSON file of the synced folder rewritten as a whole (portfolio/portfolio.json, telework/telework.json), with the
 * rules of the Python side (core/jsondoc.py): a missing file is empty data; a file that cannot be parsed is read again
 * once (a sync may be replacing it), then reported and never overwritten; a write never replaces a version this
 * process has not read ([ExternalChangeException]: the caller reloads).
 */
class JsonDoc(private val fs: Fs, val path: String, private val retryDelayMs: Long = 300) {
    class UnreadableException(message: String) : Exception(message)
    class ExternalChangeException(message: String) : Exception(message)

    private var seen: String? = null
    private var read = false

    val exists: Boolean get() = fs.exists(path)

    @Suppress("UNCHECKED_CAST")
    fun load(): Map<String, Any?>? {
        for (attempt in 0..1) {
            val text = fs.readText(path)
            if (text == null || text.isBlank()) {
                seen = text; read = true
                return null
            }
            val parsed = try {
                Json.parse(text)
            } catch (e: Json.JsonException) {
                if (attempt == 1) throw UnreadableException("${name()} est illisible : ${e.message}")
                Thread.sleep(retryDelayMs)
                continue
            }
            if (parsed !is Map<*, *>) throw UnreadableException("${name()} est illisible : un objet JSON est attendu")
            seen = text; read = true
            return parsed as Map<String, Any?>
        }
        error("unreachable")
    }

    fun changedOnDisk(): Boolean = read && fs.readText(path) != seen

    fun save(data: Map<String, Any?>) {
        if (!read) throw ExternalChangeException("${name()} n'a pas été lu avant d'être écrit")
        if (fs.readText(path) != seen) {
            throw ExternalChangeException("${name()} a été modifié sur un autre appareil : données rechargées, refais ta modification.")
        }
        val body = Json.write(data) + "\n"
        fs.writeText(path, body)
        seen = body
    }

    private fun name() = path.substringAfterLast('/')
}
