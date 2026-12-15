package app.memento.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The bottom bar of a narrow window (the Fold folded): every entry, in a fixed order, fitted to the width. */
class ModuleBarTest {
    @Test fun roomyWidthShowsFullLabels() {
        val fit = barFit(5, 412f)
        assertFalse(fit.scrolls)
        assertFalse(fit.compactLabels)
    }

    @Test fun coverScreenFitsEveryEntry() {
        // six modules and Réglages on a folded cover screen
        val fit = barFit(7, 360f)
        assertFalse(fit.scrolls)
        assertTrue(fit.compactLabels)
        assertEquals(360f / 7, fit.itemWidth, 0.01f)
    }

    @Test fun tooManyEntriesScrollSideways() {
        val fit = barFit(9, 360f)
        assertTrue(fit.scrolls)
        assertEquals(56f, fit.itemWidth, 0.01f)
    }
}
