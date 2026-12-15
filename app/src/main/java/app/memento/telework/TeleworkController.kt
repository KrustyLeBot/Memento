package app.memento.telework

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.memento.JsonDoc
import app.memento.NoteRepository
import app.memento.Snack
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

/** The Télétravail module: the year shown, the file's data, and the edits (each one saved at once). */
class TeleworkController(
    private val repo: NoteRepository,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val say: (Snack) -> Unit,
    private val syncing: () -> Boolean,
) {
    private var doc: JsonDoc? = null

    var data by mutableStateOf<Telework?>(null)
        private set
    var year by mutableStateOf(LocalDate.now().year)
        private set
    var summary by mutableStateOf<TeleworkYear?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    val years: List<Int> get() = LocalDate.now().year.let { y -> (y + 1 downTo y - 5).toList() }

    /** Reads the file (again when it changed on disk, or [force]). */
    fun load(force: Boolean = false) {
        scope.launch {
            val result = withContext(io) {
                val cur = doc
                if (data != null && !force && cur != null && !cur.changedOnDisk()) return@withContext null
                val d = JsonDoc(repo.fs, Telework.PATH)
                runCatching { d to Telework.parse(d.load()) }
            } ?: return@launch
            result.onSuccess { (d, tw) -> doc = d; data = tw; error = null; recompute() }
                .onFailure { error = it.message }
        }
    }

    fun showYear(y: Int) {
        year = y
        recompute()
    }

    private fun recompute() {
        val tw = data ?: return
        val y = year
        scope.launch { summary = withContext(io) { TeleworkYear.compute(y, tw) } }
    }

    fun apply(dates: Collection<LocalDate>, am: Telework.Choice, pm: Telework.Choice) = change { it.apply(dates, am, pm) }

    fun setRemoteDays(days: Set<Int>) = change { it.copy(remoteDays = days) }

    private fun change(f: (Telework) -> Telework) {
        if (syncing()) { say(Snack("Synchronisation en cours : réessaie dans quelques secondes")); return }
        val cur = data ?: return
        val d = doc ?: return
        val next = f(cur)
        data = next
        recompute()
        scope.launch {
            val failure = withContext(io) { runCatching { d.save(next.toJson()) }.exceptionOrNull() }
            if (failure != null) {
                say(Snack(failure.message ?: "Enregistrement impossible"))
                load(force = true)
            }
        }
    }
}
