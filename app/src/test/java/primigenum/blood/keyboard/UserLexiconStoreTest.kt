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

class UserLexiconStoreTest {

    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun formatAndParseRoundTripPreservesFirstSurfaceAndOrder() {
        val words = listOf("Xkopr", "GitHub", "canción", "ñandú", "café")
        val formatted = UserLexiconStore.format(words)
        assertTrue(formatted.startsWith("${UserLexiconStore.HEADER}\n"))
        assertTrue(formatted.endsWith("\n"))
        assertEquals(
            "${UserLexiconStore.HEADER}\nXkopr\nGitHub\ncanción\nñandú\ncafé\n",
            formatted,
        )
        assertEquals(words, UserLexiconStore.parse(formatted))
    }

    @Test
    fun emptyFormatIsHeaderOnlyAndParsesEmpty() {
        assertEquals("${UserLexiconStore.HEADER}\n", UserLexiconStore.format(emptyList()))
        assertEquals(emptyList<String>(), UserLexiconStore.parse(UserLexiconStore.format(emptyList())))
        assertEquals(emptyList<String>(), UserLexiconStore.parse(""))
    }

    @Test
    fun missingOrWrongHeaderReturnsEmpty() {
        assertEquals(emptyList<String>(), UserLexiconStore.parse("hola\nmundo\n"))
        assertEquals(emptyList<String>(), UserLexiconStore.parse("otro\nhola\n"))
        assertEquals(emptyList<String>(), UserLexiconStore.parse("${UserLexiconStore.HEADER} \nhola\n"))
        assertEquals(emptyList<String>(), UserLexiconStore.parse("${UserLexiconStore.HEADER}x\nhola\n"))
    }

    @Test
    fun parseIgnoresLinesWithWhitespaceControlsOrTabs() {
        val text = buildString {
            append(UserLexiconStore.HEADER).append('\n')
            append("hola\n")
            append("dos palabras\n")
            append("con\ttab\n")
            append("control\u0001char\n")
            append("con\rcr\n")
            append("  inicio\n")
            append("\n")
            append("mundo\n")
        }
        assertEquals(listOf("hola", "mundo"), UserLexiconStore.parse(text))
    }

    @Test
    fun isValidWordRejectsEmptyWhitespaceAndControls() {
        for (invalid in listOf(
            "",
            " ",
            "a b",
            "a\tb",
            "a\nb",
            "a\rb",
            "a\u0000b",
            "a\u007fb",
            "a\u00a0b",
        )) {
            assertFalse("expected invalid: $invalid", UserLexiconStore.isValidWord(invalid))
        }
        for (valid in listOf("hola", "O'Connor", "Jean-Luc", "canción", "ñandú", "привет", "Xkopr")) {
            assertTrue("expected valid: $valid", UserLexiconStore.isValidWord(valid))
        }
    }

    @Test
    fun scalarAndByteLimitsCountCodePointsAndUtf8Bytes() {
        assertTrue(UserLexiconStore.isValidWord("a".repeat(UserLexiconStore.MAX_WORD_SCALARS)))
        assertFalse(UserLexiconStore.isValidWord("a".repeat(UserLexiconStore.MAX_WORD_SCALARS + 1)))

        val emoji = "\uD83D\uDE00"
        val thirtyTwoEmoji = emoji.repeat(UserLexiconStore.MAX_WORD_SCALARS)
        assertEquals(UserLexiconStore.MAX_WORD_BYTES, thirtyTwoEmoji.toByteArray(Charsets.UTF_8).size)
        assertTrue(UserLexiconStore.isValidWord(thirtyTwoEmoji))
        assertFalse(UserLexiconStore.isValidWord(thirtyTwoEmoji + emoji))
        assertFalse(UserLexiconStore.isValidWord("a".repeat(UserLexiconStore.MAX_WORD_BYTES + 1)))
    }

    @Test
    fun normalizeDeduplicatesCaseInsensitivelyKeepingFirstSurface() {
        val normalized = UserLexiconStore.normalize(
            listOf("Hola", "hola", "HOLA", "  ", "Mundo", "dos palabras", "mundo"),
        )
        assertEquals(listOf("Hola", "Mundo"), normalized)
    }

    @Test
    fun withWordAddsValidUniqueWordAndSkipsInvalidDuplicateOrFullList() {
        assertEquals(listOf("Hola", "mundo"), UserLexiconStore.withWord(listOf("Hola"), "mundo"))
        assertEquals(listOf("Hola"), UserLexiconStore.withWord(listOf("Hola"), "hola"))
        assertEquals(listOf("Hola"), UserLexiconStore.withWord(listOf("Hola"), "dos palabras"))
        assertEquals(listOf("Hola"), UserLexiconStore.withWord(listOf("Hola"), ""))

        val full = (0 until UserLexiconStore.MAX_WORDS).map { "w" + it.toString().padStart(4, '0') }
        val stillFull = UserLexiconStore.withWord(full, "extra")
        assertEquals(UserLexiconStore.MAX_WORDS, stillFull.size)
        assertFalse(stillFull.contains("extra"))
    }

    @Test
    fun withoutWordRemovesCaseInsensitivelyAndLeavesAbsentWordsAlone() {
        assertEquals(
            listOf("Mundo"),
            UserLexiconStore.withoutWord(listOf("Hola", "Mundo"), "HOLA"),
        )
        assertEquals(
            listOf("Hola", "Mundo"),
            UserLexiconStore.withoutWord(listOf("Hola", "Mundo"), "ausente"),
        )
    }

    @Test
    fun saveAndLoadRoundTripUsesUserDirectoryAndLeavesNoTemporaryFile() {
        val words = listOf("Xkopr", "GitHub", "hola")
        assertTrue(UserLexiconStore.save(temp.root, "es", words))
        val file = UserLexiconStore.fileFor(temp.root, "es")
        assertNotNull(file)
        assertEquals(
            File(File(File(temp.root, "teclado_blood"), "user"), "es").resolve("lexicon.txt"),
            file,
        )
        assertEquals(words, UserLexiconStore.load(temp.root, "es"))
        assertFalse(File(file!!.parentFile, "lexicon.txt.tmp").exists())

        assertTrue(UserLexiconStore.save(temp.root, "es", listOf("nuevo")))
        assertEquals(listOf("nuevo"), UserLexiconStore.load(temp.root, "es"))
        assertFalse(File(file.parentFile, "lexicon.txt.tmp").exists())
    }

    @Test
    fun loadToleratesMissingOrCorruptFile() {
        assertEquals(emptyList<String>(), UserLexiconStore.load(temp.root, "es"))
        val file = UserLexiconStore.fileFor(temp.root, "es")!!
        assertTrue(file.parentFile!!.mkdirs())
        file.writeText("basura sin cabecera\nhola\n")
        assertEquals(emptyList<String>(), UserLexiconStore.load(temp.root, "es"))
        assertTrue(UserLexiconStore.save(temp.root, "es", listOf("hola")))
        assertEquals(listOf("hola"), UserLexiconStore.load(temp.root, "es"))
        assertFalse(File(file.parentFile, "lexicon.txt.tmp").exists())
    }

    @Test
    fun savingEmptyListClearsLexiconButKeepsFileParsable() {
        assertTrue(UserLexiconStore.save(temp.root, "es", listOf("Xkopr")))
        assertTrue(UserLexiconStore.save(temp.root, "es", emptyList()))
        val file = UserLexiconStore.fileFor(temp.root, "es")!!
        assertEquals("${UserLexiconStore.HEADER}\n", file.readText(Charsets.UTF_8))
        assertEquals(emptyList<String>(), UserLexiconStore.load(temp.root, "es"))
    }

    @Test
    fun invalidPackIdsAreRejectedWithoutTouchingDisk() {
        for (packId in listOf("../es", "ES", "", "es/x", "e", "es2", "es-ES")) {
            assertNull("packId=$packId", UserLexiconStore.fileFor(temp.root, packId))
            assertEquals("packId=$packId", emptyList<String>(), UserLexiconStore.load(temp.root, packId))
            assertFalse("packId=$packId", UserLexiconStore.save(temp.root, packId, listOf("hola")))
        }
        assertFalse(File(temp.root, "teclado_blood").exists())
        for (packId in listOf("es", "en", "ru", "de")) {
            assertNotNull(UserLexiconStore.fileFor(temp.root, packId))
        }
    }
}
