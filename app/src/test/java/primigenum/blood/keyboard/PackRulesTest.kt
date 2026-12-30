package primigenum.blood.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PackRulesTest {

    @get:Rule
    val temp = TemporaryFolder()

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
        // Hyphens stay word chars only when internal, so compounds remain one token.
        assertEquals(listOf("uno-dos"), TextContextParser.extractLastWords("uno-dos ", 2, en))
        assertEquals("uno-dos", TextContextParser.parse("uno-dos", en).currentWord)
        assertEquals(listOf("deep-research"), TextContextParser.extractLastWords("deep-research ", 2, es))
        // A trailing hyphen is not internal, so it stays a separator.
        assertEquals(listOf("dos", "uno"), TextContextParser.extractLastWords("uno- dos ", 2, en))
    }

    @Test
    fun packTokenRuleAcceptsInternalHyphensAndRejectsInvalidPlacement() {
        val es = realRules("es")
        val en = realRules("en")
        for (token in listOf("hola", "canción", "ñandú", "hola-mundo", "deep-research", "Jean-Luc", "a-b-c", "uno-dos-tres")) {
            assertTrue("es valido: $token", es.isValidToken(token))
        }
        for (token in listOf("hola", "hello", "hola-mundo", "deep-research", "Jean-Luc", "a-b-c", "uno-dos-tres")) {
            // EN word chars are ASCII letters and the straight apostrophe only.
            assertTrue("en valido: $token", en.isValidToken(token))
        }
        assertFalse("en sin tildes: canción", en.isValidToken("canción"))
        assertFalse("en sin enie", en.isValidToken("ñandú"))
        for (token in listOf("don't", "don’t", "O'Connor", "I'm")) {
            assertTrue("en valido: $token", en.isValidToken(token))
            assertFalse("es invalido: $token", es.isValidToken(token))
        }
        for (token in listOf(
            "",
            "-",
            "-deep",
            "deep-",
            "deep--research",
            "-deep-",
            "a--b",
            "2024-2025",
            "a_b",
            "casa!",
            "mundo1",
            "a b",
            "a.b",
            "😀",
        )) {
            assertFalse("en invalido: $token", en.isValidToken(token))
            assertFalse("es invalido: $token", es.isValidToken(token))
        }
        val custom = PackRules.parse("""{"word_chars":"ab'"}""")!!
        assertTrue(custom.isValidToken("a-b"))
        assertTrue(custom.isValidToken("a'b"))
        assertTrue(custom.isValidToken("b-b"))
        assertFalse(custom.isValidToken("c-b"))
        assertFalse(custom.isValidToken("-a"))
    }

    @Test
    fun fallbackTokenRuleAcceptsUnicodeLettersAndInternalHyphensWithoutApostrophe() {
        for (token in listOf(
            "hola",
            "canción",
            "привет",
            "deep-research",
            "Jean-Luc",
            "a-b-c",
            "a",
            "a".repeat(32),
            "\uD801\uDC00-\uD801\uDC01",
        )) {
            assertTrue("fallback valido: $token", PackRules.isValidFallbackToken(token))
        }
        for (token in listOf(
            "",
            "-",
            "-ab",
            "ab-",
            "a--b",
            "don't",
            "O'Connor",
            "2024-2025",
            "a1",
            "a_b",
            "a b",
            "😀",
            "a😀",
            "\uD801\uDC00-",
        )) {
            assertFalse("fallback invalido: $token", PackRules.isValidFallbackToken(token))
        }
    }

    @Test
    fun forPackLoadsInstalledRulesAndRejectsInvalidIds() {
        val filesDir = temp.root
        val dir = File(PackStore.langDir(filesDir), "es")
        dir.mkdirs()
        dir.resolve(PackRules.RULES_FILE).writeText("""{"word_chars":"abc"}""", Charsets.UTF_8)
        val loaded = PackRules.forPack(filesDir, "es")
        assertNotNull(loaded)
        assertTrue(loaded!!.isValidToken("a-b"))
        assertFalse(loaded.isValidToken("d"))
        assertNull(PackRules.forPack(filesDir, "en"))
        assertNull(PackRules.forPack(filesDir, "../es"))
        assertNull(PackRules.forPack(filesDir, "es/../es"))
        assertNull(PackRules.forPack(filesDir, ""))
        assertNull(PackRules.forPack(filesDir, "ES"))
        assertNull(PackRules.forPack(filesDir, "e"))
        assertNull(PackRules.forPack(filesDir, "es1"))
        assertNull(PackRules.forPack(filesDir, "a".repeat(9)))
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
