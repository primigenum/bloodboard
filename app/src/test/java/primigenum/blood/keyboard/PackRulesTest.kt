package primigenum.blood.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PackRulesTest {

    private fun realRules(id: String): PackRules {
        val rules = PackRules.load(repoFile("teclado_blood_core/packs/$id/rules.json"))
        assertNotNull("faltan reglas de $id", rules)
        return rules!!
    }

    @Test
    fun spanishRulesAcceptLettersAndAccentsButNotApostrophes() {
        val rules = realRules("es")
        for (c in listOf('a', 'z', 'ñ', 'á', 'é', 'í', 'ó', 'ú', 'ü', 'A', 'Ñ', 'Ü')) {
            assertTrue("esperado word char $c", rules.isWordChar(c))
        }
        for (c in listOf('\'', '’', '-', '1', ' ', '.', 'ё')) {
            assertFalse("no esperado word char $c", rules.isWordChar(c))
        }
    }

    @Test
    fun englishRulesTokenizeStraightAndCurlyApostrophes() {
        val rules = realRules("en")
        for (c in listOf('a', 'm', 'z', 'A', 'M', 'Z', '\'', '’')) {
            assertTrue("esperado word char $c", rules.isWordChar(c))
        }
        for (c in listOf('ñ', 'é', 'á', '1', '-', '_', 'ё', 'а')) {
            assertFalse("no esperado word char $c", rules.isWordChar(c))
        }
    }

    @Test
    fun russianRulesKeepYoAndRejectLatinAndApostrophes() {
        val rules = realRules("ru")
        for (c in "абвгдеёжзийклмнопрстуфхцчшщъыьэюя") {
            assertTrue("minuscula $c", rules.isWordChar(c))
            assertTrue("mayuscula ${c.uppercaseChar()}", rules.isWordChar(c.uppercaseChar()))
        }
        for (c in listOf('a', 'Z', '\'', '’', '1', ' ', '-')) {
            assertFalse("no esperado word char $c", rules.isWordChar(c))
        }
    }

    @Test
    fun parserRejectsMalformedAndEmptyWordChars() {
        assertNull(PackRules.parse(""))
        assertNull(PackRules.parse("not json"))
        assertNull(PackRules.parse("[]"))
        assertNull(PackRules.parse("{}"))
        assertNull(PackRules.parse("""{"word_chars":""}"""))
        assertNull(PackRules.parse("""{"word_chars":123}"""))
        assertNull(PackRules.load(File(repoRoot(), "no-existe/rules.json")))
        val rules = PackRules.parse("""{"word_chars":"ab'"}""")
        assertNotNull(rules)
        assertTrue(rules!!.isWordChar('A'))
        assertTrue(rules.isWordChar('’'))
        assertFalse(rules.isWordChar('c'))
    }

    @Test
    fun contextParserUsesPackWordCharsForApostrophes() {
        val es = realRules("es")
        val en = realRules("en")

        assertEquals("don’t", TextContextParser.parse("don’t", en).currentWord)
        assertEquals("I'm", TextContextParser.parse("I'm", en).currentWord)
        assertEquals(
            TextContext(currentWord = "", prevWord = "I'm", lastWord = "don't"),
            TextContextParser.parse("I'm don't ", en),
        )
        // The same trailing apostrophe closes the word under ES rules.
        val esAfterApostrophe = TextContextParser.parse("hola'", es)
        assertEquals(TextContext(currentWord = "", prevWord = "", lastWord = "hola"), esAfterApostrophe)
        assertEquals("hola'", TextContextParser.parse("hola'", en).currentWord)
        // Hyphens remain separators even with apostrophe-aware rules.
        assertEquals(listOf("dos", "uno"), TextContextParser.extractLastWords("uno-dos ", 2, en))
    }

    @Test
    fun contextParserUsesCyrillicRulesAndKeepsDefaultLetterFallback() {
        val ru = realRules("ru")
        assertEquals("привет", TextContextParser.parse("привет", ru).currentWord)
        assertEquals("всё", TextContextParser.parse("всё", ru).currentWord)
        assertEquals("Ёж", TextContextParser.parse("Ёж", ru).currentWord)
        assertEquals(
            TextContext(currentWord = "мир", prevWord = "", lastWord = "привет"),
            TextContextParser.parse("привет, мир", ru),
        )
        // Without a pack the fallback accepts any Unicode letter, including Cyrillic.
        assertTrue(TextContextParser.isWordChar('ё', null))
        assertFalse(TextContextParser.isWordChar('1', null))
        assertTrue(TextContextParser.isWordChar('ё', ru))
        assertFalse(TextContextParser.isWordChar('a', ru))

        // Without pack rules the parser keeps the letter-based fallback.
        assertFalse(TextContextParser.isWordChar('\'', null))
        assertFalse(TextContextParser.isWordChar('’', null))
        assertTrue(TextContextParser.isWordChar('ñ', null))
        val fallback = TextContextParser.parse("don't", null)
        assertEquals("t", fallback.currentWord)
        assertEquals("don", fallback.lastWord)
    }
}
