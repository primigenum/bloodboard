package primigenum.blood.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// K31b: ExtractedText offsets are the only inputs for the service selection; the request
// hints stay bounded because EditorSession never reads the extracted text itself.
class K31ExtractSelectionTest {

    @Test
    fun extractedOffsetsAddStartOffsetAndKeepNonEmptySelection() {
        assertEquals(EditorExtract(102, 105), extractedSelectionOffsets(100, 2, 5))
        assertEquals(EditorExtract(130, 127), extractedSelectionOffsets(128, 2, -1))
        assertEquals(EditorExtract(53, 53), extractedSelectionOffsets(50, 3, 3))
        // A host that ignores the hints still reports offsets in the full document.
        assertEquals(
            EditorExtract(6000, 6004),
            extractedSelectionOffsets(0, 6000, 6004),
        )
    }

    @Test
    fun extractedOffsetsRejectNegativeResults() {
        assertNull(extractedSelectionOffsets(-10, 0, 0))
        assertNull(extractedSelectionOffsets(0, -1, 4))
        assertNull(extractedSelectionOffsets(0, 3, -1))
        assertNull(extractedSelectionOffsets(10, -20, -5))
        assertEquals(EditorExtract(0, 10), extractedSelectionOffsets(10, -10, 0))
    }

    @Test
    fun extractedRequestHintsStayBounded() {
        assertTrue(EXTRACTED_TEXT_HINT_MAX_CHARS in 1..4096)
        assertTrue(EXTRACTED_TEXT_HINT_MAX_CHARS < 1_000_000)
        assertTrue(EXTRACTED_TEXT_HINT_MAX_LINES in 1..4)
    }
}
