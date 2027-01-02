package primigenum.blood.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoCapitalizeTest {

    private val classText = 0x00000001
    private val variationUri = 0x00000010
    private val variationEmail = 0x00000020
    private val variationEmailSubject = 0x00000030
    private val variationPassword = 0x00000080
    private val variationVisiblePassword = 0x00000090
    private val variationWebEmail = 0x000000d0
    private val variationWebPassword = 0x000000e0
    private val flagCapCharacters = 0x00001000
    private val flagCapWords = 0x00002000
    private val flagCapSentences = 0x00004000
    private val flagNoSuggestions = 0x00080000

    private fun textType(variation: Int = 0, flags: Int = 0): Int = classText or variation or flags

    @Test
    fun sentenceStartArmsOnEmptyAndAfterSentencePunctuation() {
        assertTrue(AutoCapitalize.sentenceStart(""))
        assertTrue(AutoCapitalize.sentenceStart("   "))
        assertTrue(AutoCapitalize.sentenceStart("hola. "))
        assertTrue(AutoCapitalize.sentenceStart("hola! "))
        assertTrue(AutoCapitalize.sentenceStart("hola? "))
        assertTrue(AutoCapitalize.sentenceStart("hola."))
        assertTrue(AutoCapitalize.sentenceStart("hola. mundo. "))
        assertTrue(AutoCapitalize.sentenceStart("¿Qué? "))
        assertTrue(AutoCapitalize.sentenceStart("¡Hola! "))
        assertTrue(AutoCapitalize.sentenceStart("¿"))
    }

    @Test
    fun sentenceStartArmsAfterAttachedSignOnPredictedWord() {
        assertTrue(AutoCapitalize.sentenceStart("palabra."))
        assertTrue(AutoCapitalize.sentenceStart("palabra?"))
        assertTrue(AutoCapitalize.sentenceStart("palabra!"))
        assertTrue(AutoCapitalize.sentenceStart("palabra.\u201d"))
        assertFalse(AutoCapitalize.sentenceStart("palabra,"))
        assertFalse(AutoCapitalize.sentenceStart("palabra;"))
        assertFalse(AutoCapitalize.sentenceStart("palabra\u2026"))
    }

    @Test
    fun sentenceStartHandlesLineBreaks() {
        assertTrue(AutoCapitalize.sentenceStart("hola\n"))
        assertTrue(AutoCapitalize.sentenceStart("hola.\n"))
        assertTrue(AutoCapitalize.sentenceStart("hola.\n  "))
        assertTrue(AutoCapitalize.sentenceStart("\n"))
        assertFalse(AutoCapitalize.sentenceStart("\nhola"))
    }

    @Test
    fun sentenceStartDoesNotArmMidWordOrInDecimals() {
        assertFalse(AutoCapitalize.sentenceStart("hola"))
        assertFalse(AutoCapitalize.sentenceStart("hola "))
        assertFalse(AutoCapitalize.sentenceStart("hola, "))
        assertFalse(AutoCapitalize.sentenceStart("hola; "))
        assertFalse(AutoCapitalize.sentenceStart("hola: "))
        assertFalse(AutoCapitalize.sentenceStart("hola. mundo"))
        assertFalse(AutoCapitalize.sentenceStart("3.14 "))
        assertFalse(AutoCapitalize.sentenceStart("3.14"))
        assertFalse(AutoCapitalize.sentenceStart("3."))
        assertFalse(AutoCapitalize.sentenceStart("3. "))
        assertFalse(AutoCapitalize.sentenceStart("hola 3.14 "))
    }

    @Test
    fun sentenceStartHandlesQuotesAndUnknownInput() {
        assertTrue(AutoCapitalize.sentenceStart("\"hola.\" "))
        assertTrue(AutoCapitalize.sentenceStart("«hola.» "))
        assertFalse(AutoCapitalize.sentenceStart("\"hola\" "))
        assertFalse(AutoCapitalize.sentenceStart("hola\" "))
        assertFalse(AutoCapitalize.sentenceStart(null))
    }

    @Test
    fun normalTextFieldDefaultsToSentencesAndRespectsCapFlags() {
        assertEquals(CapsMode.SENTENCES, CapsTraits.from(0, textType()).mode)
        assertEquals(CapsMode.SENTENCES, CapsTraits.from(0, textType(flags = flagCapSentences)).mode)
        assertEquals(CapsMode.WORDS, CapsTraits.from(0, textType(flags = flagCapWords)).mode)
        assertEquals(CapsMode.CHARACTERS, CapsTraits.from(0, textType(flags = flagCapCharacters)).mode)
        assertEquals(
            CapsMode.CHARACTERS,
            CapsTraits.from(0, textType(flags = flagCapCharacters or flagCapWords or flagCapSentences)).mode,
        )
        assertTrue(CapsTraits.from(0, textType()).activeAt(""))
        assertTrue(CapsTraits.from(0, textType()).activeAt("hola. "))
        assertFalse(CapsTraits.from(0, textType()).activeAt("hola"))
        assertTrue(CapsTraits.from(0, textType(flags = flagCapWords)).activeAt("hola "))
        assertFalse(CapsTraits.from(0, textType(flags = flagCapWords)).activeAt("hola"))
        assertTrue(CapsTraits.from(0, textType(flags = flagCapCharacters)).activeAt("hola"))
        assertFalse(CapsTraits.from(0, textType(flags = flagCapCharacters)).activeAt(null))
    }

    @Test
    fun sensitiveInputTypesDisableAutomaticCapitalization() {
        assertEquals(CapsMode.NONE, CapsTraits.from(0, textType(variation = variationPassword)).mode)
        assertEquals(CapsMode.NONE, CapsTraits.from(0, textType(variation = variationVisiblePassword)).mode)
        assertEquals(CapsMode.NONE, CapsTraits.from(0, textType(variation = variationWebPassword)).mode)
        assertEquals(CapsMode.NONE, CapsTraits.from(0, textType(variation = variationEmail)).mode)
        assertEquals(CapsMode.NONE, CapsTraits.from(0, textType(variation = variationEmailSubject)).mode)
        assertEquals(CapsMode.NONE, CapsTraits.from(0, textType(variation = variationWebEmail)).mode)
        assertEquals(CapsMode.NONE, CapsTraits.from(0, textType(variation = variationUri)).mode)
        assertEquals(CapsMode.NONE, CapsTraits.from(0, 0x00000002).mode)
        assertEquals(CapsMode.NONE, CapsTraits.from(0, 0x00000003).mode)
        assertEquals(CapsMode.NONE, CapsTraits.from(0, 0x00000004).mode)
        assertEquals(CapsMode.NONE, CapsTraits.from(0, 0).mode)
    }

    @Test
    fun noSuggestionsDisablesAutomaticCapitalization() {
        assertEquals(CapsMode.NONE, CapsTraits.from(flagNoSuggestions, textType()).mode)
        assertEquals(CapsMode.NONE, CapsTraits.from(0, textType(flags = flagNoSuggestions)).mode)
        assertEquals(
            CapsMode.NONE,
            CapsTraits.from(flagNoSuggestions, textType(flags = flagCapSentences)).mode,
        )
        assertFalse(CapsTraits.from(flagNoSuggestions, textType()).activeAt(""))
        assertFalse(CapsTraits.from(0, textType(flags = flagNoSuggestions)).activeAt(""))
    }
}
