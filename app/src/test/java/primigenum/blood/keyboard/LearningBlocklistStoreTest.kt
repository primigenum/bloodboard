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

class LearningBlocklistStoreTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun suffix(index: Int): String {
        var value = index
        val chars = CharArray(3)
        for (position in 2 downTo 0) {
            chars[position] = 'a' + (value % 26)
            value /= 26
        }
        return String(chars)
    }

    private fun word(index: Int): String = "w" + suffix(index)

    @Test
    fun formatAndParseRoundTripLowercasesValidatesAndDedupes() {
        val formatted = LearningBlocklistStore.format(
            listOf("HOLA", "mundo", "hola", "dos palabras", "abc1", "😀", " ", "a".repeat(33)),
        )
        assertEquals("${LearningBlocklistStore.HEADER}\nhola\nmundo\n", formatted)
        assertEquals(listOf("hola", "mundo"), LearningBlocklistStore.parse(formatted))
        assertEquals("${LearningBlocklistStore.HEADER}\n", LearningBlocklistStore.format(emptyList()))
        assertEquals(
            emptyList<String>(),
            LearningBlocklistStore.parse(LearningBlocklistStore.format(emptyList())),
        )
        assertEquals(emptyList<String>(), LearningBlocklistStore.parse(""))
        assertEquals(emptyList<String>(), LearningBlocklistStore.parse("otra\nhola\n"))
        assertEquals(emptyList<String>(), LearningBlocklistStore.parse("${LearningBlocklistStore.HEADER} \nhola\n"))
    }

    @Test
    fun parseSkipsInvalidLinesAndCapsAtMaxWords() {
        val text = buildString {
            append(LearningBlocklistStore.HEADER).append('\n')
            append("hola\n")
            append("hola1\n")
            append("dos palabras\n")
            append("-ab\n")
            append("a--b\n")
            append("😀\n")
            append("\n")
            append("a".repeat(33)).append('\n')
            append("mundo\n")
            append("deep-research\n")
        }
        // Stored rows tolerate internal hyphens, so deep-research survives.
        assertEquals(
            listOf("hola", "mundo", "deep-research"),
            LearningBlocklistStore.parse(text),
        )

        val oversized = buildString {
            append(LearningBlocklistStore.HEADER).append('\n')
            for (index in 0 until LearningBlocklistStore.MAX_WORDS + 5) {
                append(word(index)).append('\n')
            }
        }
        val parsed = LearningBlocklistStore.parse(oversized)
        assertEquals(LearningBlocklistStore.MAX_WORDS, parsed.size)
        assertEquals((0 until LearningBlocklistStore.MAX_WORDS).map { word(it) }, parsed)
    }

    @Test
    fun addLowercasesValidatesDedupesAndIgnoresInvalidOrExisting() {
        assertEquals(listOf("hola"), LearningBlocklistStore.add(emptyList(), "HOLA"))
        assertEquals(listOf("hola"), LearningBlocklistStore.add(listOf("hola"), "HOLA"))
        assertEquals(listOf("hola"), LearningBlocklistStore.add(listOf("hola"), "dos palabras"))
        assertEquals(listOf("hola"), LearningBlocklistStore.add(listOf("hola"), ""))
        assertEquals(listOf("hola"), LearningBlocklistStore.add(listOf("hola"), "hola1"))
        assertEquals(listOf("hola"), LearningBlocklistStore.add(listOf("hola"), "😀"))
        assertEquals(listOf("hola", "mundo"), LearningBlocklistStore.add(listOf("HOLA"), "Mundo"))
        assertEquals(
            listOf("hola", "mundo"),
            LearningBlocklistStore.add(listOf("hola", "mundo", "hola"), "mundo"),
        )
    }

    @Test
    fun addEvictsOldestEntryAtMaxWordsFifo() {
        val full = (0 until LearningBlocklistStore.MAX_WORDS).map { word(it) }
        val normalized = LearningBlocklistStore.normalize(full)
        assertEquals(LearningBlocklistStore.MAX_WORDS, normalized.size)

        val added = LearningBlocklistStore.add(full, "zzzz")
        assertEquals(LearningBlocklistStore.MAX_WORDS, added.size)
        assertEquals(word(1), added.first())
        assertEquals("zzzz", added.last())
        assertFalse(added.contains(word(0)))
        assertEquals(
            LearningBlocklistStore.MAX_WORDS,
            LearningBlocklistStore.parse(LearningBlocklistStore.format(added)).size,
        )

        assertEquals(normalized, LearningBlocklistStore.add(full, word(10)))
        assertEquals(normalized, LearningBlocklistStore.add(full, "bad1"))
    }

    @Test
    fun addFollowsPackRulesForCompoundsAndApostrophes() {
        val es = PackRules.load(repoFile("teclado_blood_core/packs/es/rules.json"))!!
        val en = PackRules.load(repoFile("teclado_blood_core/packs/en/rules.json"))!!
        assertEquals(
            listOf("deep-research"),
            LearningBlocklistStore.add(emptyList(), "Deep-Research", es),
        )
        assertEquals(
            listOf("hola"),
            LearningBlocklistStore.add(listOf("hola"), "-ab", es),
        )
        assertEquals(
            listOf("hola"),
            LearningBlocklistStore.add(listOf("hola"), "a--b", es),
        )
        assertEquals(
            listOf("hola"),
            LearningBlocklistStore.add(listOf("hola"), "O'Connor", es),
        )
        assertEquals(
            listOf("o'connor"),
            LearningBlocklistStore.add(emptyList(), "O'Connor", en),
        )
        assertEquals(
            listOf("hola"),
            LearningBlocklistStore.add(listOf("hola"), "O'Connor"),
        )
        assertEquals(
            listOf("hola", "deep-research"),
            LearningBlocklistStore.add(listOf("hola"), "deep-research"),
        )
        // Stored rows survive normalize even if the current pack would reject them.
        assertEquals(
            listOf("hola", "o'connor", "deep-research"),
            LearningBlocklistStore.normalize(listOf("HOLA", "O'Connor", "deep-research")),
        )
    }

    @Test
    fun saveLoadRoundTripIsAtomicAndIndependentFromLearning() {
        val learningRows = listOf(LearningEntry("", "hola", "mundo", 1, 20_000L))
        assertTrue(LearningStore.save(temp.root, "es", learningRows))
        assertTrue(
            LearningBlocklistStore.save(
                temp.root,
                "es",
                listOf("Hola", "mundo", "HOLA", "abc1"),
            ),
        )

        val file = LearningBlocklistStore.fileFor(temp.root, "es")
        assertNotNull(file)
        assertEquals(
            File(File(File(temp.root, "teclado_blood"), "user"), "es").resolve("learning_blocklist.txt"),
            file,
        )
        assertEquals("${LearningBlocklistStore.HEADER}\nhola\nmundo\n", file!!.readText())
        assertEquals(listOf("hola", "mundo"), LearningBlocklistStore.load(temp.root, "es"))
        assertFalse(File(file.parentFile, "learning_blocklist.txt.tmp").exists())

        // Clearing the blocklist keeps only its header and leaves learning untouched.
        assertTrue(LearningBlocklistStore.save(temp.root, "es", emptyList()))
        assertEquals("${LearningBlocklistStore.HEADER}\n", file.readText())
        assertEquals(emptyList<String>(), LearningBlocklistStore.load(temp.root, "es"))
        assertEquals(learningRows, LearningStore.load(temp.root, "es", nowEpochDay = 20_000L))
    }

    @Test
    fun loadToleratesMissingOrCorruptFileAndSaveRecovers() {
        val file = LearningBlocklistStore.fileFor(temp.root, "es")!!
        assertEquals(emptyList<String>(), LearningBlocklistStore.load(temp.root, "es"))
        assertTrue(file.parentFile!!.mkdirs())
        file.writeText("corrupto sin cabecera\nhola\n")
        assertEquals(emptyList<String>(), LearningBlocklistStore.load(temp.root, "es"))
        file.writeText("${LearningBlocklistStore.HEADER}\nhola\nhola\nHOLA\n")
        assertEquals(listOf("hola"), LearningBlocklistStore.load(temp.root, "es"))
        file.writeText("basura\n")
        assertTrue(LearningBlocklistStore.save(temp.root, "es", listOf("mundo")))
        assertEquals(listOf("mundo"), LearningBlocklistStore.load(temp.root, "es"))
    }

    @Test
    fun operationsAreScopedToPack() {
        assertTrue(LearningBlocklistStore.save(temp.root, "es", listOf("hola")))
        assertTrue(LearningBlocklistStore.save(temp.root, "en", listOf("hello", "world")))
        val enFile = LearningBlocklistStore.fileFor(temp.root, "en")!!
        val enBytes = enFile.readBytes()

        assertEquals(listOf("hola"), LearningBlocklistStore.load(temp.root, "es"))
        assertTrue(LearningBlocklistStore.save(temp.root, "es", emptyList()))
        assertEquals(emptyList<String>(), LearningBlocklistStore.load(temp.root, "es"))
        assertEquals(listOf("hello", "world"), LearningBlocklistStore.load(temp.root, "en"))
        assertTrue(enBytes.contentEquals(enFile.readBytes()))
    }

    @Test
    fun invalidPackIdsAreRejectedWithoutTouchingDisk() {
        for (packId in listOf("../es", "ES", "", "es/x", "e", "es2", "es-ES")) {
            assertNull("packId=$packId", LearningBlocklistStore.fileFor(temp.root, packId))
            assertEquals("packId=$packId", emptyList<String>(), LearningBlocklistStore.load(temp.root, packId))
            assertFalse("packId=$packId", LearningBlocklistStore.save(temp.root, packId, listOf("hola")))
        }
        assertFalse(File(temp.root, "teclado_blood").exists())
    }
}
