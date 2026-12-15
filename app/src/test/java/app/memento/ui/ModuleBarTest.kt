package app.memento.ui

import app.memento.Module
import org.junit.Assert.assertEquals
import org.junit.Test

/** The bottom bar of a narrow window (the Fold folded): five entries at most, the current module always in it. */
class ModuleBarTest {
    @Test fun fewModulesAllShown() {
        val few = listOf(Module.NOTES, Module.AGENDA, Module.CONTACTS)
        assertEquals(few to emptyList<Module>(), barModules(few, Module.NOTES))
    }

    @Test fun overflowGoesToMore() {
        val all = Module.entries.toList()
        val (shown, more) = barModules(all, Module.NOTES)
        assertEquals(listOf(Module.NOTES, Module.AGENDA, Module.ACTIVITIES, Module.CONTACTS), shown)
        assertEquals(listOf(Module.TELEWORK, Module.PORTFOLIO), more)
    }

    @Test fun currentModuleTakesTheLastSlot() {
        val (shown, more) = barModules(Module.entries.toList(), Module.PORTFOLIO)
        assertEquals(listOf(Module.NOTES, Module.AGENDA, Module.ACTIVITIES, Module.PORTFOLIO), shown)
        assertEquals(listOf(Module.CONTACTS, Module.TELEWORK), more)
    }
}
