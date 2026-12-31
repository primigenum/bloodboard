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
        for (valid in listOf("hola", "Jean-Luc", "canción", "ñandú", "привет", "Xkopr")) {
            assertTrue("expected valid: $valid", UserLexiconStore.isValidWord(valid))
        }
        // Without pack rules there is no apostrophe support, so apostrophes stay out.
        assertFalse(UserLexiconStore.isValidWord("O'Connor"))
        assertFalse(UserLexiconStore.isValidWord("don't"))
    }

    @Test
    fun isValidWordFollowsPackRulesForHyphensAndApostrophes() {
        val es = PackRules.load(repoFile("teclado_blood_core/packs/es/rules.json"))!!
        val en = PackRules.load(repoFile("teclado_blood_core/packs/en/rules.json"))!!
        for (word in listOf("deep-research", "Jean-Luc", "a-b-c")) {
            assertTrue("es valido: $word", UserLexiconStore.isValidWord(word, es))
            assertTrue("en valido: $word", UserLexiconStore.isValidWord(word, en))
        }
        assertTrue("es valido: canción", UserLexiconStore.isValidWord("canción", es))
        assertFalse("en sin tildes: canción", UserLexiconStore.isValidWord("canción", en))
        assertTrue(UserLexiconStore.isValidWord("O'Connor", en))
        assertTrue(UserLexiconStore.isValidWord("don't", en))
        assertTrue(UserLexiconStore.isValidWord("don\u2019t", en))
        assertFalse(UserLexiconStore.isValidWord("O'Connor", es))
        assertFalse(UserLexiconStore.isValidWord("don't", es))
        for (word in listOf("-ab", "ab-", "a--b", "2024-2025", "a_b", "a1", "casa!")) {
            assertFalse("es invalido: $word", UserLexiconStore.isValidWord(word, es))
            assertFalse("en invalido: $word", UserLexiconStore.isValidWord(word, en))
        }
    }

    @Test
    fun scalarAndByteLimitsCountCodePointsAndUtf8Bytes() {
        assertTrue(UserLexiconStore.isValidWord("a".repeat(UserLexiconStore.MAX_WORD_SCALARS)))
        assertFalse(UserLexiconStore.isValidWord("a".repeat(UserLexiconStore.MAX_WORD_SCALARS + 1)))

        val emoji = "\uD83D\uDE00"
        val thirtyTwoEmoji = emoji.repeat(UserLexiconStore.MAX_WORD_SCALARS)
        assertEquals(UserLexiconStore.MAX_WORD_BYTES, thirtyTwoEmoji.toByteArray(Charsets.UTF_8).size)
        // Emoji rows stay storable, but they are not valid new tokens.
        assertTrue(UserLexiconStore.isStorableWord(thirtyTwoEmoji))
        assertFalse(UserLexiconStore.isValidWord(thirtyTwoEmoji))
        assertFalse(UserLexiconStore.isStorableWord(thirtyTwoEmoji + emoji))
        assertFalse(UserLexiconStore.isStorableWord("a".repeat(UserLexiconStore.MAX_WORD_BYTES + 1)))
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
    fun foldKeyLowercasesStripsEsVowelAccentsAndKeepsN() {
        assertEquals("cafe", UserLexiconStore.foldKey("café"))
        assertEquals("cafe", UserLexiconStore.foldKey("Café"))
        assertEquals("casa", UserLexiconStore.foldKey("CASA"))
        assertEquals("pinguino", UserLexiconStore.foldKey("pingüino"))
        assertEquals("ñandu", UserLexiconStore.foldKey("ñandú"))
        assertEquals("ñandu", UserLexiconStore.foldKey("ÑANDÚ"))
        assertTrue(UserLexiconStore.foldKey("nandu") != UserLexiconStore.foldKey("ñandú"))
        assertTrue(UserLexiconStore.containsWord(listOf("cafe"), "café"))
        assertTrue(UserLexiconStore.containsWord(listOf("Café"), "cafe"))
        assertFalse(UserLexiconStore.containsWord(listOf("nandu"), "ñandú"))
    }

    @Test
    fun normalizeWithWordAndWithoutWordDeduplicateFoldedKeysKeepingFirstSurface() {
        val normalized = UserLexiconStore.normalize(
            listOf("cafe", "café", "Café", "Casa", "casa", "nandu", "ñandú"),
        )
        assertEquals(listOf("cafe", "Casa", "nandu", "ñandú"), normalized)
        assertEquals(listOf("cafe"), UserLexiconStore.withWord(listOf("cafe"), "café"))
        assertEquals(listOf("Café"), UserLexiconStore.withWord(listOf("Café"), "cafe"))
        assertEquals(emptyList<String>(), UserLexiconStore.withoutWord(listOf("cafe"), "café"))
        assertEquals(
            listOf("Casa"),
            UserLexiconStore.withoutWord(listOf("cafe", "Casa"), "Café"),
        )
    }

    @Test
    fun normalizeKeepsStoredLegacyTokensAndCompounds() {
        val normalized = UserLexiconStore.normalize(
            listOf("O'Connor", "nueva frase", "deep-research", "a--b", "emoji", "\uD83D\uDE00", "Jean-Luc"),
        )
        // Stored rows are only structurally valid: legacy apostrophes, emoji and
        // even non-token shapes survive a reload; whitespace never does.
        assertEquals(
            listOf("O'Connor", "deep-research", "a--b", "emoji", "\uD83D\uDE00", "Jean-Luc"),
            normalized,
        )
        assertEquals(
            emptyList<String>(),
            UserLexiconStore.normalize(listOf("  ", "dos palabras", "a\tb", "")),
        )
    }

    @Test
    fun withWordAppliesPackRulesWhenProvided() {
        val es = PackRules.load(repoFile("teclado_blood_core/packs/es/rules.json"))!!
        val en = PackRules.load(repoFile("teclado_blood_core/packs/en/rules.json"))!!
        assertEquals(
            listOf("hola", "deep-research"),
            UserLexiconStore.withWord(listOf("hola"), "deep-research", es),
        )
        assertEquals(
            listOf("hola", "O'Connor"),
            UserLexiconStore.withWord(listOf("hola"), "O'Connor", en),
        )
        assertEquals(
            listOf("hola"),
            UserLexiconStore.withWord(listOf("hola"), "O'Connor", es),
        )
        assertEquals(
            listOf("hola"),
            UserLexiconStore.withWord(listOf("hola"), "-ab", es),
        )
        assertEquals(
            listOf("hola", "O'Connor", "deep-research"),
            UserLexiconStore.withWord(listOf("hola", "O'Connor"), "deep-research", es),
        )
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
    fun snapshotAndRestoreKeepExactBytesAndAbsence() {
        val file = UserLexiconStore.fileFor(temp.root, "es")!!
        assertTrue(file.parentFile!!.mkdirs())
        // Raw bytes that save() would normalize (extra blank line, CRLF), so a
        // rewrite-based restore would not be byte-identical.
        val raw = "${UserLexiconStore.HEADER}\r\nhola\r\n\r\n".toByteArray(Charsets.UTF_8)
        file.writeBytes(raw)

        val snapshot = UserLexiconStore.snapshotFile(temp.root, "es")
        assertNotNull(snapshot)
        assertTrue(snapshot!!.existed)
        assertTrue(raw.contentEquals(snapshot.bytes))

        // Tentative add on top, then restore: the file matches the raw bytes again.
        assertTrue(UserLexiconStore.save(temp.root, "es", listOf("hola", "procesador")))
        assertFalse(raw.contentEquals(file.readBytes()))
        assertTrue(UserLexiconStore.restoreFile(temp.root, "es", snapshot))
        assertTrue(raw.contentEquals(file.readBytes()))
        assertFalse(File(file.parentFile, "lexicon.txt.tmp").exists())

        // Absent file: snapshot records absence and restore removes the tentative file.
        val missing = UserLexiconStore.snapshotFile(temp.root, "en")
        assertNotNull(missing)
        assertFalse(missing!!.existed)
        assertTrue(UserLexiconStore.save(temp.root, "en", listOf("palabra")))
        val enFile = UserLexiconStore.fileFor(temp.root, "en")!!
        assertTrue(enFile.isFile)
        assertTrue(UserLexiconStore.restoreFile(temp.root, "en", missing))
        assertFalse(enFile.exists())

        assertNull(UserLexiconStore.snapshotFile(temp.root, "../es"))
        assertFalse(UserLexiconStore.restoreFile(temp.root, "../es", snapshot))
        assertFalse(UserLexiconStore.restoreFile(temp.root, "es", null))
    }

    @Test
    fun countWordsBucketsCodePointLengthsAndSumsToTotal() {
        val emoji = "\uD83D\uDE00"
        val words = listOf(
            "a", // 1 -> len1to4
            "abcd", // 4 -> len1to4
            "abcde", // 5 -> len5to6
            "abcdef", // 6 -> len5to6
            "abcdefg", // 7 -> len7to8
            "abcdefgh", // 8 -> len7to8
            "abcdefghi", // 9 -> len9plus
            "a".repeat(UserLexiconStore.MAX_WORD_SCALARS), // 32 -> len9plus
            emoji, // 1 code point (2 UTF-16 chars) -> len1to4
            emoji.repeat(5), // 5 code points -> len5to6
        )
        val counts = UserLexiconStore.countWords(words)
        assertEquals(UserLexiconCounts(10, 3, 3, 2, 2), counts)
        assertEquals(
            counts.total,
            counts.len1to4 + counts.len5to6 + counts.len7to8 + counts.len9plus,
        )
    }

    @Test
    fun countWordsEmptyInputIsAllZeroAndBucketsSum() {
        assertEquals(UserLexiconCounts(0, 0, 0, 0, 0), UserLexiconStore.countWords(emptyList()))
        assertEquals(UserLexiconCounts.EMPTY, UserLexiconStore.countWords(emptyList()))
        assertEquals(UserLexiconCounts(0, 0, 0, 0, 0), UserLexiconStore.countWords(listOf("", "")))
    }

    @Test
    fun countsForReadsActivePackLexiconAndReturnsZerosOtherwise() {
        val words = listOf("a", "abcde", "abcdefg", "abcdefghi")
        assertTrue(UserLexiconStore.save(temp.root, "es", words))
        val counts = UserLexiconStore.countsFor(temp.root, "es")
        assertEquals(UserLexiconCounts(4, 1, 1, 1, 1), counts)
        assertEquals(UserLexiconStore.countWords(UserLexiconStore.load(temp.root, "es")), counts)
        assertEquals(UserLexiconCounts.EMPTY, UserLexiconStore.countsFor(temp.root, "en"))
        assertEquals(UserLexiconCounts.EMPTY, UserLexiconStore.countsFor(temp.root, null))
        assertEquals(UserLexiconCounts.EMPTY, UserLexiconStore.countsFor(temp.root, "../es"))
        assertEquals(UserLexiconCounts.EMPTY, UserLexiconStore.countsFor(temp.newFolder("no-lexicon"), "es"))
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
