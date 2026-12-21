package com.audnext.reader

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.audnext.reader.feature.editEmailCode
import com.audnext.reader.feature.emailDigits
import com.audnext.reader.feature.tabAfterDrag
import org.junit.Assert.*
import org.junit.Test

class ReadingMotionTest {
    @Test
    fun pastedCodeIsFilteredBeforeTruncation() {
        assertEquals("123456", emailDigits(" 12 3-４５６\n"))
        assertEquals("012345", emailDigits("0 12345 67"))
        assertEquals("", emailDigits(" — "))
    }

    @Test
    fun pastedWholeCodeReplacesPartialEntryEvenWithCursorInMiddle() {
        val partial = TextFieldValue("98", TextRange(1))
        val edit = editEmailCode(partial, TextFieldValue("9123 4568", TextRange(8)))
        assertEquals("123456", edit.text)
        assertEquals(TextRange(6), edit.selection)
    }

    @Test
    fun backspaceSelectionAndLeadingZeroSurviveEditing() {
        val before = TextFieldValue("001234", TextRange(2, 4))
        val after = editEmailCode(before, TextFieldValue("00 934", TextRange(4)))
        assertEquals("00934", after.text)
        assertEquals(TextRange(3), after.selection)
        val deleted = editEmailCode(after, TextFieldValue("0034", TextRange(2)))
        assertEquals("0034", deleted.text)
        assertEquals(TextRange(2), deleted.selection)
    }

    @Test
    fun fullCodeIsNotTruncatedByAnExtraKey() {
        val before = TextFieldValue("123456", TextRange(2))
        assertEquals(before, editEmailCode(before, TextFieldValue("1293456", TextRange(3))))
    }

    @Test
    fun horizontalSelectionHonoursDirectionAndStopsAtEdges() {
        assertEquals(2, tabAfterDrag(1, 3, -90f, 80f, false))
        assertEquals(0, tabAfterDrag(1, 3, -90f, 80f, true))
        assertEquals(2, tabAfterDrag(2, 3, -200f, 80f, false))
        assertEquals(0, tabAfterDrag(0, 3, 200f, 80f, false))
        assertEquals(1, tabAfterDrag(1, 3, 79f, 80f, false))
        assertEquals(0, tabAfterDrag(0, 1, -90f, 80f, false))
    }
}
