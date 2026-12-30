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

class LearningStoreTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val now = 20_000L

    private fun entry(
        prev2: String,
        prev1: String,
        next: String,
        count: Int,
        lastSeen: Long = now,
    ) = LearningEntry(prev2, prev1, next, count, lastSeen)

    @Test
    fun formatAndParseRoundTripWithEmptyAndNonEmptyPrev2() {
        val entries = listOf(
            entry("", "hola", "mundo", 3),
            entry("que", "ha", "funcionado", 5),
            entry("", "ha", "funcionado", 2),
        )
        val formatted = LearningStore.format(entries)
        assertTrue(formatted.startsWith("${LearningStore.HEADER}\n"))
        assertEquals(
            "${LearningStore.HEADER}\n" +
                "\tha\tfuncionado\t2\t$now\n" +
                "\thola\tmundo\t3\t$now\n" +
                "que\tha\tfuncionado\t5\t$now\n",
            formatted,
        )
        assertEquals(
            listOf(
                entry("", "ha", "funcionado", 2),
                entry("", "hola", "mundo", 3),
                entry("que", "ha", "funcionado", 5),
            ),
            LearningStore.parse(formatted, nowEpochDay = now),
        )
    }

    @Test
    fun emptyFormatIsHeaderOnlyAndWrongHeaderReturnsEmpty() {
        assertEquals("${LearningStore.HEADER}\n", LearningStore.format(emptyList()))
        assertEquals(
            emptyList<LearningEntry>(),
            LearningStore.parse(LearningStore.format(emptyList()), nowEpochDay = now),
        )
        assertEquals(emptyList<LearningEntry>(), LearningStore.parse("", nowEpochDay = now))
        assertEquals(
            emptyList<LearningEntry>(),
            LearningStore.parse("otra\n\thola\tmundo\t1\n", nowEpochDay = now),
        )
        assertEquals(
            emptyList<LearningEntry>(),
            LearningStore.parse("${LearningStore.HEADER} \n\thola\tmundo\t1\t1\n", nowEpochDay = now),
        )
    }

    @Test
    fun parseIgnoresMalformedLinesAndInvalidCountsInLegacyV1() {
        val text = buildString {
            append(LearningStore.LEGACY_HEADER_V1).append('\n')
            append("\thola\tmundo\t2\n")
            append("\thola\tmundo\t0\n")
            append("\thola\tmundo\t-1\n")
            append("\thola\tmundo\tabc\n")
            append("\thola\tmundo\t1000001\n")
            append("\thola\tmundo\n")
            append("x\thola\tmundo\t2\t5\n")
            append(" \thola\tmundo\t2\n")
            append("\t\tmundo\t2\n")
            append("\thola\tdos palabras\t2\n")
            append("\thola\tmundo\t3\n")
        }
        assertEquals(listOf(entry("", "hola", "mundo", 5)), LearningStore.parse(text, nowEpochDay = now))
    }

    @Test
    fun parseV2IgnoresMalformedLinesAndInvalidLastSeen() {
        val text = buildString {
            append(LearningStore.HEADER).append('\n')
            append("\thola\tmundo\t2\t$now\n")
            append("\thola\tmundo\t2\n")
            append("\thola\tmundo\t2\t$now\textra\n")
            append("\thola\tmundo\t2\t-1\n")
            append("\thola\tmundo\t2\tabc\n")
            append("\thola\tmundo\t2\t2.5\n")
            append("\thola\tmundo\t0\t$now\n")
            append("\thola\tmundo\t1000001\t$now\n")
            append("\thola1\tmundo\t2\t$now\n")
            append("\thola\tmundo\t3\t$now\n")
            append(" \thola\tmundo\t2\t$now\n")
            append("\thola\tdos palabras\t2\t$now\n")
        }
        assertEquals(listOf(entry("", "hola", "mundo", 5)), LearningStore.parse(text, nowEpochDay = now))
    }

    @Test
    fun parseV1AssignsNowEpochDayToEveryRow() {
        val text = "${LearningStore.LEGACY_HEADER_V1}\n" +
            "\thola\tmundo\t2\n" +
            "que\tha\tfuncionado\t3\n"
        val day = now + 7
        assertEquals(
            listOf(
                entry("", "hola", "mundo", 2, day),
                entry("que", "ha", "funcionado", 3, day),
            ),
            LearningStore.parse(text, nowEpochDay = day),
        )
    }

    @Test
    fun parseDeduplicatesByFoldedKeySumsCountsWithCapAndKeepsFirstSurface() {
        val legacy = buildString {
            append(LearningStore.LEGACY_HEADER_V1).append('\n')
            append("\tHola\tMundo\t600000\n")
            append("\thola\tmundo\t600000\n")
        }
        assertEquals(
            listOf(entry("", "Hola", "Mundo", LearningStore.MAX_COUNT)),
            LearningStore.parse(legacy, nowEpochDay = now),
        )
    }

    @Test
    fun parseV2DeduplicatesDecayingOlderRowsToNewestDayAndTakesMaxLastSeen() {
        val text = buildString {
            append(LearningStore.HEADER).append('\n')
            append("\tHola\tMundo\t2\t1030\n")
            append("\thola\tmundo\t3\t1050\n")
            append("\tHOLA\tMUNDO\t1\t1010\n")
        }
        // 2 at 1030 and 3 at 1050 are within one half-life of 1050, so they sum to 5;
        // 1 at 1010 is 40 days older than 1050 and decays to 0 before the sum.
        assertEquals(
            listOf(entry("", "Hola", "Mundo", 5, 1050)),
            LearningStore.parse(text, nowEpochDay = 1100),
        )
    }

    @Test
    fun parseDropsExpiredRowsAtRetentionBoundary() {
        val text = buildString {
            append(LearningStore.HEADER).append('\n')
            append("\thola\tmundo\t8\t${now - 90}\n")
            append("\tque\tha\tfuncionado\t16\t${now - 91}\n")
            append("\tuna\tcasa\t3\t$now\n")
        }
        assertEquals(
            listOf(
                entry("", "hola", "mundo", 8, now - 90),
                entry("", "una", "casa", 3, now),
            ),
            LearningStore.parse(text, nowEpochDay = now),
        )
        assertEquals(90L, LearningStore.RETENTION_DAYS)
    }

    @Test
    fun parseDropsBlockedRowsCaseInsensitively() {
        val text = buildString {
            append(LearningStore.HEADER).append('\n')
            append("\tHola\tmundo\t1\t$now\n")
            append("hola\tque\ttal\t2\t$now\n")
            append("\tque\tHOLA\t3\t$now\n")
            append("\tque\tcasa\t4\t$now\n")
        }
        val expected = listOf(entry("", "que", "casa", 4))
        assertEquals(expected, LearningStore.parse(text, nowEpochDay = now, blockedWords = setOf("hola")))
        assertEquals(expected, LearningStore.parse(text, nowEpochDay = now, blockedWords = setOf("HoLa")))
        assertTrue(LearningStore.isBlocked("", "HOLA", "mundo", setOf("hola")))
        assertFalse(LearningStore.isBlocked("", "hola", "mundo", setOf("casa")))
        assertFalse(LearningStore.isBlocked("", "hola", "mundo", emptySet()))
    }

    @Test
    fun isLearnableWordAcceptsLettersAndRejectsOthers() {
        for (word in listOf(
            "hola",
            "canción",
            "niña",
            "привет",
            "я",
            "a",
            "y",
            "A",
            "Z",
            "über",
            "a-b",
            "deep-research",
            "Jean-Luc",
            "a-b-c",
            "a".repeat(32),
        )) {
            assertTrue("word=$word", LearningStore.isLearnableWord(word))
        }
        for (word in listOf(
            "",
            "hola1",
            "1",
            "-ab",
            "ab-",
            "a--b",
            "2024-2025",
            "a_b",
            "a b",
            "a.b",
            "a@b",
            "a\tb",
            "a\nb",
            "😀",
            "a😀",
            "a".repeat(33),
            "\u0000",
            "½",
            "٢",
            "a+b",
            "a#b",
            "a/b",
        )) {
            assertFalse("word=$word", LearningStore.isLearnableWord(word))
        }
    }

    @Test
    fun formatNormalizesDropsInvalidAndMergesDuplicates() {
        val entries = listOf(
            entry("", "hola", "mundo", 2),
            entry("", "HOLA", "Mundo", 3, now + 5),
            entry("", "hola", "dos palabras", 4),
            entry("", "hola1", "mundo", 5),
            entry("", "hola", "mundo", 1, -1L),
        )
        assertEquals(
            "${LearningStore.HEADER}\n\thola\tmundo\t5\t${now + 5}\n",
            LearningStore.format(entries),
        )
    }

    @Test
    fun recordSumsInsertsClampsAndIgnoresInvalidInput() {
        val first = LearningStore.record(emptyList(), "", "hola", "mundo", 1, nowEpochDay = now)
        assertEquals(listOf(entry("", "hola", "mundo", 1)), first)

        val summed = LearningStore.record(first, "", "HOLA", "Mundo", 4, nowEpochDay = now + 1)
        assertEquals(listOf(entry("", "hola", "mundo", 5, now + 1)), summed)

        val clamped = LearningStore.record(
            first,
            "",
            "hola",
            "mundo",
            LearningStore.MAX_COUNT,
            nowEpochDay = now,
        )
        assertEquals(
            listOf(entry("", "hola", "mundo", LearningStore.MAX_COUNT)),
            clamped,
        )

        val trigram = LearningStore.record(summed, "que", "hola", "mundo", 2, nowEpochDay = now + 2)
        assertEquals(
            listOf(
                entry("", "hola", "mundo", 5, now + 1),
                entry("que", "hola", "mundo", 2, now + 2),
            ),
            trigram,
        )

        for (delta in listOf(0, -1, LearningStore.MAX_COUNT + 1)) {
            assertEquals(
                summed,
                LearningStore.record(summed, "", "hola", "mundo", delta, nowEpochDay = now + 1),
            )
        }
        for ((prev2, prev1, next) in listOf(
            Triple("", "hola", "dos palabras"),
            Triple("", "", "mundo"),
            Triple("", "dos palabras", "mundo"),
            Triple("dos palabras", "hola", "mundo"),
            Triple("", "hola", " "),
            Triple("", "hola", "mundo1"),
            Triple("", "hola", "a--b"),
            Triple("", "hola", "-ab"),
            Triple("", "hola", "ab-"),
            Triple("", "hola", "😀"),
            Triple("", "a1", "mundo"),
            Triple("123", "hola", "mundo"),
        )) {
            assertEquals(
                summed,
                LearningStore.record(summed, prev2, prev1, next, 1, nowEpochDay = now + 1),
            )
        }
    }

    @Test
    fun recordDecaysExistingRowBeforeAddingAndUpdatesLastSeen() {
        val first = LearningStore.record(emptyList(), "", "hola", "mundo", 2, nowEpochDay = now)
        // One half-life later the stored 2 decays to 1 before the new 3 is added.
        val second = LearningStore.record(first, "", "hola", "mundo", 3, nowEpochDay = now + 30)
        assertEquals(listOf(entry("", "hola", "mundo", 4, now + 30)), second)
        val clamped = LearningStore.record(
            second,
            "",
            "hola",
            "mundo",
            LearningStore.MAX_COUNT,
            nowEpochDay = now + 31,
        )
        assertEquals(
            listOf(entry("", "hola", "mundo", LearningStore.MAX_COUNT, now + 31)),
            clamped,
        )
    }

    @Test
    fun recordRejectsBlockedAndUnlearnableTokensAndDropsExpiredBase() {
        val base = listOf(
            entry("", "hola", "mundo", 1, now),
            entry("", "que", "tal", 2, now),
        )
        assertEquals(
            base,
            LearningStore.record(base, "", "hola", "Casa", 4, now + 1, blockedWords = setOf("CASA")),
        )
        assertEquals(
            base,
            LearningStore.record(base, "que", "Casa", "cosa", 1, now + 1, blockedWords = setOf("casa")),
        )
        assertEquals(
            base,
            LearningStore.record(base, "CASA", "hola", "cosa", 1, now + 1, blockedWords = setOf("Casa")),
        )
        val dropped = LearningStore.record(
            listOf(entry("", "hola", "Casa", 1, now)),
            "",
            "otra",
            "cosa",
            1,
            now + 1,
            blockedWords = setOf("casa"),
        )
        assertEquals(listOf(entry("", "otra", "cosa", 1, now + 1)), dropped)
        val expired = LearningStore.record(base, "", "otra", "casa", 1, now + 91)
        assertEquals(listOf(entry("", "otra", "casa", 1, now + 91)), expired)
    }

    @Test
    fun normalizeFiltersExpiredBlockedInvalidAndMergesDuplicates() {
        val entries = listOf(
            entry("", "Hola", "Mundo", 2, now),
            entry("", "hola", "mundo", 3, now - 5),
            entry("", "vieja", "fila", 1, now - 91),
            entry("", "una", "bloqueada", 4, now),
            entry("", "hola", "mundo1", 1, now),
            entry("", "hola", "mundo", 1, -1L),
        )
        assertEquals(
            listOf(entry("", "Hola", "Mundo", 5, now)),
            LearningStore.normalize(entries, nowEpochDay = now, blockedWords = setOf("bloqueada")),
        )
    }

    @Test
    fun mergeEntriesSumsCountsCapsLastSeenAndKeepsCurrentSurface() {
        val current = listOf(
            entry("", "hola", "mundo", 2, now - 5),
            entry("", "que", "tal", LearningStore.MAX_COUNT, now),
        )
        val incoming = listOf(
            entry("", "HOLA", "Mundo", 4, now),
            entry("", "que", "tal", 1, now + 2),
            entry("", "una", "casa", 3, now),
        )
        assertEquals(
            listOf(
                entry("", "hola", "mundo", 6, now),
                entry("", "que", "tal", LearningStore.MAX_COUNT, now + 2),
                entry("", "una", "casa", 3, now),
            ),
            LearningStore.mergeEntries(current, incoming, nowEpochDay = now + 2),
        )
    }

    private fun suffix(index: Int): String {
        var value = index
        val chars = CharArray(4)
        for (position in 3 downTo 0) {
            chars[position] = 'a' + (value % 26)
            value /= 26
        }
        return String(chars)
    }

    private fun word(index: Int): String = "w" + suffix(index)

    private fun fullTable(count: Int, lastSeen: Long = now): List<LearningEntry> =
        (0 until LearningStore.MAX_ROWS).map { index ->
            entry("", "p", word(index), count, lastSeen)
        }

    @Test
    fun recordPrunesWithUnifiedPolicyKeepingSmallestKeyOnTies() {
        val full = fullTable(5)

        val lowCount = LearningStore.record(full, "", "p", "aaa", 1, nowEpochDay = now)
        assertEquals(LearningStore.MAX_ROWS, lowCount.size)
        assertFalse(lowCount.any { it.next == "aaa" })

        // Equal count with a smaller new key enters and displaces the largest key.
        val tieSmallKey = LearningStore.record(full, "", "p", "aaa", 5, nowEpochDay = now)
        assertEquals(LearningStore.MAX_ROWS, tieSmallKey.size)
        assertTrue(tieSmallKey.any { it.next == "aaa" })
        assertFalse(tieSmallKey.any { it.next == word(LearningStore.MAX_ROWS - 1) })
        assertEquals(tieSmallKey, LearningStore.parse(LearningStore.format(tieSmallKey), nowEpochDay = now))

        // Equal count with a larger new key stays out.
        val tieLargeKey = LearningStore.record(full, "", "p", "zzzz", 5, nowEpochDay = now)
        assertEquals(LearningStore.MAX_ROWS, tieLargeKey.size)
        assertFalse(tieLargeKey.any { it.next == "zzzz" })
        assertTrue(tieLargeKey.any { it.next == word(0) })
        assertTrue(tieLargeKey.any { it.next == word(LearningStore.MAX_ROWS - 1) })
        assertEquals(tieLargeKey, LearningStore.parse(LearningStore.format(tieLargeKey), nowEpochDay = now))

        // Higher count enters and displaces the largest count-5 key.
        val higherCount = LearningStore.record(full, "", "p", "aaa", 6, nowEpochDay = now)
        assertEquals(LearningStore.MAX_ROWS, higherCount.size)
        assertTrue(higherCount.any { it.next == "aaa" && it.count == 6 })
        assertTrue(higherCount.any { it.next == word(0) })
        assertFalse(higherCount.any { it.next == word(LearningStore.MAX_ROWS - 1) })
        assertEquals(higherCount, LearningStore.parse(LearningStore.format(higherCount), nowEpochDay = now))

        // record returns exactly what parse(format(record)) keeps at the 4000-row limit.
        val limitFromRecord = LearningStore.record(fullTable(1), "", "p", "zzzz", 1, nowEpochDay = now)
        assertEquals(limitFromRecord, LearningStore.parse(LearningStore.format(limitFromRecord), nowEpochDay = now))
        assertFalse(limitFromRecord.any { it.next == "zzzz" })
        val smallerFromRecord = LearningStore.record(fullTable(1), "", "p", "aaa", 1, nowEpochDay = now)
        assertEquals(smallerFromRecord, LearningStore.parse(LearningStore.format(smallerFromRecord), nowEpochDay = now))
        assertTrue(smallerFromRecord.any { it.next == "aaa" })
        assertFalse(smallerFromRecord.any { it.next == word(LearningStore.MAX_ROWS - 1) })
    }

    @Test
    fun pruneOnCountTiePrefersNewerLastSeenBeforeSmallestKey() {
        val entries = (0 until LearningStore.MAX_ROWS).map { index ->
            val lastSeen = if (index == LearningStore.MAX_ROWS - 1) now + 1 else now
            entry("", "p", word(index), 5, lastSeen)
        } + entry("", "p", "aaa", 5, now)
        val pruned = LearningStore.parse(LearningStore.format(entries), nowEpochDay = now + 1)
        assertEquals(LearningStore.MAX_ROWS, pruned.size)
        assertTrue(pruned.any { it.next == word(LearningStore.MAX_ROWS - 1) })
        assertTrue(pruned.any { it.next == "aaa" })
        assertFalse(pruned.any { it.next == word(LearningStore.MAX_ROWS - 2) })
        assertEquals(pruned, LearningStore.parse(LearningStore.format(pruned), nowEpochDay = now + 1))
    }

    @Test
    fun formatParseRoundTripAtLimitMatchesCanonicalKeepSmallestPolicy() {
        val overLimit = fullTable(5) + entry("", "p", "aaa", 5)
        val formatted = LearningStore.format(overLimit)
        val parsed = LearningStore.parse(formatted, nowEpochDay = now)
        assertEquals(LearningStore.MAX_ROWS, parsed.size)
        assertEquals(parsed, LearningStore.parse(LearningStore.format(parsed), nowEpochDay = now))
        assertEquals(formatted, LearningStore.format(parsed))
        assertTrue(parsed.any { it.next == "aaa" })
        assertFalse(parsed.any { it.next == word(LearningStore.MAX_ROWS - 1) })
        assertEquals(entry("", "p", "aaa", 5), parsed.first())
    }

    @Test
    fun parsePrunesToMaxRowsKeepingHighestCountsAndSmallestKeyOnTies() {
        val text = buildString {
            append(LearningStore.HEADER).append('\n')
            for (index in 0 until LearningStore.MAX_ROWS) {
                append("\tp\t").append(word(index)).append("\t5\t").append(now).append('\n')
            }
            append("\tp\taaa\t5\t").append(now).append('\n')
        }
        val parsed = LearningStore.parse(text, nowEpochDay = now)
        assertEquals(LearningStore.MAX_ROWS, parsed.size)
        assertTrue(parsed.any { it.next == "aaa" })
        assertFalse(parsed.any { it.next == word(LearningStore.MAX_ROWS - 1) })

        val lowerText = buildString {
            append(LearningStore.HEADER).append('\n')
            for (index in 0 until LearningStore.MAX_ROWS) {
                append("\tp\t").append(word(index)).append("\t5\t").append(now).append('\n')
            }
            append("\tp\taaa\t1\t").append(now).append('\n')
        }
        val lower = LearningStore.parse(lowerText, nowEpochDay = now)
        assertEquals(LearningStore.MAX_ROWS, lower.size)
        assertFalse(lower.any { it.next == "aaa" })
        assertTrue(lower.any { it.next == word(LearningStore.MAX_ROWS - 1) })
    }

    @Test
    fun removeWordMatchesAnyPositionCaseInsensitivelyAndKeepsOtherRows() {
        val entries = listOf(
            entry("", "hola", "mundo", 1),
            entry("hola", "que", "tal", 2),
            entry("", "que", "HOLA", 3),
            entry("", "que", "tal", 4),
            entry("", "otra", "cosa", 5),
        )
        assertEquals(
            listOf(
                entry("", "otra", "cosa", 5),
                entry("", "que", "tal", 4),
            ),
            LearningStore.removeWord(entries, "hola"),
        )
        assertEquals(
            LearningStore.format(entries),
            LearningStore.format(LearningStore.removeWord(entries, "ausente")),
        )
    }

    @Test
    fun uniqueWordsCollectsDistinctFoldedWordsInDeterministicOrder() {
        val entries = listOf(
            entry("", "Hola", "mundo", 1),
            entry("que", "ha", "Mundo", 2),
            entry("", "hola", "funcionado", 3),
        )
        assertEquals(
            listOf("funcionado", "ha", "Hola", "mundo", "que"),
            LearningStore.uniqueWords(entries),
        )
        assertEquals(emptyList<String>(), LearningStore.uniqueWords(emptyList()))
    }

    @Test
    fun currentEpochDayUsesFloorDivOverUtcDays() {
        assertEquals(0L, LearningStore.currentEpochDay(0L))
        assertEquals(0L, LearningStore.currentEpochDay(86_399_999L))
        assertEquals(1L, LearningStore.currentEpochDay(86_400_000L))
        assertEquals(-1L, LearningStore.currentEpochDay(-1L))
        assertEquals(now, LearningStore.currentEpochDay(now * 86_400_000L + 12_345L))
        val today = LearningStore.currentEpochDay()
        assertEquals(today, LearningStore.currentEpochDay(System.currentTimeMillis()))
        assertTrue(today > 0L)
    }

    @Test
    fun saveLoadRoundTripIsAtomicAndIndependentFromLexicon() {
        val lexiconWords = listOf("Xkopr", "GitHub")
        val learningRows = listOf(
            entry("", "hola", "mundo", 3),
            entry("que", "ha", "funcionado", 5),
        )
        assertTrue(UserLexiconStore.save(temp.root, "es", lexiconWords))
        assertTrue(LearningStore.save(temp.root, "es", learningRows))

        val file = LearningStore.fileFor(temp.root, "es")
        assertNotNull(file)
        assertEquals(
            File(File(File(temp.root, "teclado_blood"), "user"), "es").resolve("learning.tsv"),
            file,
        )
        assertEquals(
            "${LearningStore.HEADER}\n\thola\tmundo\t3\t$now\nque\tha\tfuncionado\t5\t$now\n",
            file!!.readText(),
        )
        assertEquals(learningRows, LearningStore.load(temp.root, "es", nowEpochDay = now))
        assertFalse(File(file.parentFile, "learning.tsv.tmp").exists())

        // Clearing learning leaves the lexicon untouched.
        assertTrue(LearningStore.save(temp.root, "es", emptyList()))
        assertEquals(emptyList<LearningEntry>(), LearningStore.load(temp.root, "es", nowEpochDay = now))
        assertEquals(lexiconWords, UserLexiconStore.load(temp.root, "es"))

        // Re-saving learning and clearing the lexicon leaves learning untouched.
        assertTrue(LearningStore.save(temp.root, "es", learningRows))
        assertEquals(listOf("Xkopr", "GitHub"), UserLexiconStore.load(temp.root, "es"))
        assertTrue(UserLexiconStore.save(temp.root, "es", emptyList()))
        assertEquals(emptyList<String>(), UserLexiconStore.load(temp.root, "es"))
        assertEquals(learningRows, LearningStore.load(temp.root, "es", nowEpochDay = now))
        assertFalse(File(file.parentFile, "learning.tsv.tmp").exists())
    }

    @Test
    fun loadMigratesLegacyV1RowsWithNowEpochDayAndDropsInvalidOnes() {
        val file = LearningStore.fileFor(temp.root, "es")!!
        assertTrue(file.parentFile!!.mkdirs())
        file.writeText(
            "${LearningStore.LEGACY_HEADER_V1}\n" +
                "\thola\tmundo\t2\n" +
                "\thola1\tmundo\t3\n",
        )
        val loaded = LearningStore.load(temp.root, "es", nowEpochDay = now)
        assertEquals(listOf(entry("", "hola", "mundo", 2, now)), loaded)
        assertTrue(LearningStore.save(temp.root, "es", loaded))
        assertEquals(
            "${LearningStore.HEADER}\n\thola\tmundo\t2\t$now\n",
            file.readText(),
        )
    }

    @Test
    fun loadDropsExpiredAndBlockedRowsAndKeepsFreshOnes() {
        val rows = listOf(
            entry("", "hola", "mundo", 8, now - 90),
            entry("", "vieja", "fila", 16, now - 91),
            entry("", "que", "casa", 3, now),
        )
        assertTrue(LearningStore.save(temp.root, "es", rows))
        assertEquals(
            listOf(
                entry("", "hola", "mundo", 8, now - 90),
                entry("", "que", "casa", 3, now),
            ),
            LearningStore.load(temp.root, "es", nowEpochDay = now),
        )
        assertEquals(
            listOf(entry("", "hola", "mundo", 8, now - 90)),
            LearningStore.load(temp.root, "es", nowEpochDay = now, blockedWords = setOf("CASA")),
        )
        // One day earlier the 91-day row sits exactly on the retention boundary.
        assertEquals(
            listOf(
                entry("", "hola", "mundo", 8, now - 90),
                entry("", "que", "casa", 3, now),
                entry("", "vieja", "fila", 16, now - 91),
            ),
            LearningStore.load(temp.root, "es", nowEpochDay = now - 1),
        )
    }

    @Test
    fun loadToleratesMissingOrCorruptFileAndSaveRecovers() {
        val file = LearningStore.fileFor(temp.root, "es")!!
        assertEquals(
            emptyList<LearningEntry>(),
            LearningStore.load(temp.root, "es", nowEpochDay = now),
        )
        assertTrue(file.parentFile!!.mkdirs())
        file.writeText("corrupto sin cabecera\n\thola\tmundo\t1\t$now\n")
        assertEquals(
            emptyList<LearningEntry>(),
            LearningStore.load(temp.root, "es", nowEpochDay = now),
        )
        assertTrue(LearningStore.save(temp.root, "es", listOf(entry("", "hola", "mundo", 2))))
        assertEquals(
            listOf(entry("", "hola", "mundo", 2)),
            LearningStore.load(temp.root, "es", nowEpochDay = now),
        )
    }

    @Test
    fun invalidPackIdsAreRejectedWithoutTouchingDisk() {
        for (packId in listOf("../es", "ES", "", "es/x", "e", "es2", "es-ES")) {
            assertNull("packId=$packId", LearningStore.fileFor(temp.root, packId))
            assertEquals(
                "packId=$packId",
                emptyList<LearningEntry>(),
                LearningStore.load(temp.root, packId, nowEpochDay = now),
            )
            assertFalse("packId=$packId", LearningStore.save(temp.root, packId, emptyList()))
        }
        assertFalse(File(temp.root, "teclado_blood").exists())
    }

    @Test
    fun effectiveCountHalvesEveryCompleteHalfLifeAndKeepsPartialOrFutureDays() {
        assertEquals(30L, LearningStore.HALF_LIFE_DAYS)
        val base = 100
        assertEquals(base, LearningStore.effectiveCount(base, now, now))
        assertEquals(base, LearningStore.effectiveCount(base, now, now + 15))
        assertEquals(50, LearningStore.effectiveCount(base, now, now + 30))
        assertEquals(25, LearningStore.effectiveCount(base, now, now + 60))
        assertEquals(12, LearningStore.effectiveCount(base, now, now + 90))
        assertEquals(12, LearningStore.effectiveCount(base, now, now + 91))
        assertEquals(6, LearningStore.effectiveCount(base, now, now + 120))
        assertEquals(base, LearningStore.effectiveCount(base, now, now - 5))
        // Small counts round down through integer shifts.
        assertEquals(0, LearningStore.effectiveCount(1, now, now + 30))
        assertEquals(1, LearningStore.effectiveCount(3, now, now + 30))
        assertEquals(1, LearningStore.effectiveCount(8, now, now + 90))
        assertEquals(1, LearningStore.effectiveCount(8, now, now + 91))
        assertEquals(0, LearningStore.effectiveCount(8, now, now + 120))
        assertEquals(0, LearningStore.effectiveCount(0, now, now + 30))
        assertEquals(0, LearningStore.effectiveCount(-5, now, now + 30))
        assertEquals(0, LearningStore.effectiveCount(LearningStore.MAX_COUNT, now, now + 700))
    }

    @Test
    fun parseDropsRowsDecayedToZeroBeforeRetention() {
        val text = buildString {
            append(LearningStore.HEADER).append('\n')
            append("\thola\tmundo\t1\t${now - 30}\n")
            append("\tque\tcasa\t2\t${now - 30}\n")
            append("\tuna\tfrase\t4\t${now - 30}\n")
        }
        assertEquals(
            listOf(
                entry("", "que", "casa", 2, now - 30),
                entry("", "una", "frase", 4, now - 30),
            ),
            LearningStore.parse(text, nowEpochDay = now),
        )
    }

    @Test
    fun entriesForReplayUsesEffectiveWeightAndDropsZeroExpiredBlocked() {
        val entries = listOf(
            entry("", "hola", "mundo", 100, now),
            entry("", "que", "casa", 8, now - 90),
            entry("", "una", "fila", 1, now - 30),
            entry("", "vieja", "fila", 100, now - 91),
            entry("", "otra", "bloqueada", 100, now),
        )
        assertEquals(
            listOf(
                entry("", "hola", "mundo", 100, now),
                entry("", "que", "casa", 1, now - 90),
            ),
            LearningStore.entriesForReplay(entries, now, setOf("BLOQUEADA")),
        )
        // Replay at day 30 halves the stored 100; the stored entries are left untouched.
        val single = listOf(entry("", "hola", "mundo", 100, now))
        assertEquals(
            listOf(entry("", "hola", "mundo", 50, now)),
            LearningStore.entriesForReplay(single, now + 30),
        )
        // Future days never increase the weight beyond the stored count.
        assertEquals(
            listOf(entry("", "hola", "mundo", 100, now)),
            LearningStore.entriesForReplay(single, now - 10),
        )
    }

    @Test
    fun doubleOpenAndSaveKeepsStoredWeightWithoutCompoundingDecay() {
        val stale = entry("", "hola", "mundo", 8, now)
        assertTrue(LearningStore.save(temp.root, "es", listOf(stale), now))
        val day30 = now + 30
        val loaded = LearningStore.load(temp.root, "es", nowEpochDay = day30)
        assertEquals(listOf(stale), loaded)
        assertEquals(4, LearningStore.entriesForReplay(loaded, day30).single().count)
        // Re-saving on day 30 keeps the count as of its lastSeen day, so day 60 decays
        // from the original pair instead of compounding from the day-30 value.
        assertTrue(LearningStore.save(temp.root, "es", loaded, day30))
        val file = LearningStore.fileFor(temp.root, "es")!!
        assertEquals("${LearningStore.HEADER}\n\thola\tmundo\t8\t$now\n", file.readText())
        val day60 = LearningStore.load(temp.root, "es", nowEpochDay = now + 60)
        assertEquals(2, LearningStore.entriesForReplay(day60, now + 60).single().count)
        // Recording on day 30 decays the stored 8 to 4 before adding the delta.
        val recorded = LearningStore.record(loaded, "", "hola", "mundo", 1, nowEpochDay = day30)
        assertEquals(listOf(entry("", "hola", "mundo", 5, day30)), recorded)
    }

    @Test
    fun penalizeSubtractsDeltaRemovesRowAtZeroAndIsDeterministic() {
        val base = listOf(
            entry("", "hola", "mundo", 6, now),
            entry("", "que", "casa", 4, now),
        )
        assertEquals(
            listOf(
                entry("", "hola", "mundo", 2, now),
                entry("", "que", "casa", 4, now),
            ),
            LearningStore.penalize(base, "", "hola", "mundo", 4, now),
        )
        // Reaching zero removes the row.
        assertEquals(
            listOf(entry("", "hola", "mundo", 6, now)),
            LearningStore.penalize(base, "", "que", "casa", 4, now),
        )
        // Missing rows and out-of-range deltas are no-ops.
        assertEquals(base, LearningStore.penalize(base, "", "ausente", "mundo", 4, now))
        assertEquals(base, LearningStore.penalize(base, "", "hola", "mundo", 0, now))
        assertEquals(base, LearningStore.penalize(base, "", "hola", "mundo", -1, now))
        assertEquals(base, LearningStore.penalize(base, "", "hola", "mundo", LearningStore.MAX_COUNT + 1, now))
        // Repeated calls are deterministic.
        assertEquals(
            LearningStore.penalize(base, "", "hola", "mundo", 4, now),
            LearningStore.penalize(base, "", "hola", "mundo", 4, now),
        )
        // Removing a row from a full table leaves it pruned and ordered.
        val full = fullTable(5)
        val pruned = LearningStore.penalize(full, "", "p", word(0), 5, now)
        assertEquals(LearningStore.MAX_ROWS - 1, pruned.size)
        assertFalse(pruned.any { it.next == word(0) })
    }

    @Test
    fun penalizeDecaysTheRowToTodayBeforeSubtracting() {
        val stored = listOf(entry("", "hola", "mundo", 8, now))
        // At day 30 the stored 8 is worth 4, so a 4 penalty removes the row.
        assertEquals(
            emptyList<LearningEntry>(),
            LearningStore.penalize(stored, "", "hola", "mundo", 4, now + 30),
        )
        // At day 30 a 24-count row is worth 12: 12 - 4 = 8 stored at today.
        val bigger = listOf(entry("", "hola", "mundo", 24, now))
        assertEquals(
            listOf(entry("", "hola", "mundo", 8, now + 30)),
            LearningStore.penalize(bigger, "", "hola", "mundo", 4, now + 30),
        )
        val blocked = listOf(
            entry("", "hola", "mundo", 8, now),
            entry("", "que", "casa", 8, now),
        )
        assertEquals(
            listOf(entry("", "hola", "mundo", 4, now)),
            LearningStore.penalize(blocked, "", "hola", "mundo", 4, now, setOf("CASA")),
        )
    }

    @Test
    fun saveWithTodayCompactsExpiredAndZeroDecayedRows() {
        val rows = listOf(
            entry("", "hola", "mundo", 8, now - 90),
            entry("", "cero", "fila", 1, now - 30),
            entry("", "vieja", "fila", 100, now - 91),
            entry("", "que", "casa", 3, now),
        )
        assertTrue(LearningStore.save(temp.root, "es", rows, now))
        assertEquals(
            "${LearningStore.HEADER}\n\thola\tmundo\t8\t${now - 90}\n\tque\tcasa\t3\t$now\n",
            LearningStore.fileFor(temp.root, "es")!!.readText(),
        )
    }

    @Test
    fun saveSkipsRewriteWhenFileContentIsAlreadyIdentical() {
        val rows = listOf(
            entry("", "hola", "mundo", 3),
            entry("que", "ha", "funcionado", 5),
        )
        assertTrue(LearningStore.save(temp.root, "es", rows, now))
        val file = LearningStore.fileFor(temp.root, "es")!!
        val expected = "${LearningStore.HEADER}\n\thola\tmundo\t3\t$now\nque\tha\tfuncionado\t5\t$now\n"
        assertEquals(expected, file.readText())
        assertTrue(file.setLastModified(1_000_000L))
        assertEquals(1_000_000L, file.lastModified())

        // Re-saving identical canonical rows (with or without nowEpochDay) succeeds
        // without producing a temp file or touching the stored file.
        assertTrue(LearningStore.save(temp.root, "es", rows, now))
        assertEquals(1_000_000L, file.lastModified())
        assertEquals(expected, file.readText())
        assertTrue(LearningStore.save(temp.root, "es", rows))
        assertEquals(1_000_000L, file.lastModified())
        assertFalse(File(file.parentFile, "learning.tsv.tmp").exists())

        // A real content change still rewrites the file.
        val changed = listOf(entry("", "hola", "mundo", 4))
        assertTrue(LearningStore.save(temp.root, "es", changed, now))
        assertEquals(
            "${LearningStore.HEADER}\n\thola\tmundo\t4\t$now\n",
            file.readText(),
        )
        assertTrue(file.lastModified() != 1_000_000L)
    }

    @Test
    fun thousandsOfInsertsStayBoundedAndExpireAfterInactivity() {
        var entries = emptyList<LearningEntry>()
        val total = LearningStore.MAX_ROWS + 500
        for (index in 0 until total) {
            entries = LearningStore.record(entries, "", "p", word(index), 1, nowEpochDay = now)
            assertTrue(entries.size <= LearningStore.MAX_ROWS)
        }
        assertEquals(LearningStore.MAX_ROWS, entries.size)
        assertTrue(entries.all { it.count in 1..LearningStore.MAX_COUNT })
        val text = LearningStore.format(entries)
        assertTrue(text.toByteArray(Charsets.UTF_8).size <= LearningStore.MAX_FILE_BYTES)
        assertTrue(LearningStore.save(temp.root, "es", entries, now))
        val file = LearningStore.fileFor(temp.root, "es")!!
        assertTrue(file.length() <= LearningStore.MAX_FILE_BYTES)

        // Degenerate worst case: 4000 rows of 32-scalar four-byte letters.
        val deseret = "\uD801\uDC00"
        val longRows = (0 until LearningStore.MAX_ROWS).map { index ->
            entry(
                deseret.repeat(32),
                deseret.repeat(28) + suffix(index),
                deseret.repeat(28) + suffix(index),
                LearningStore.MAX_COUNT,
                now,
            )
        }
        val longText = LearningStore.format(longRows)
        assertTrue(longText.toByteArray(Charsets.UTF_8).size <= LearningStore.MAX_FILE_BYTES)

        // 180 days without use: expired rows are gone from load, replay and a compacting save.
        val inactive = now + 180
        assertTrue(LearningStore.load(temp.root, "es", nowEpochDay = inactive).isEmpty())
        assertTrue(LearningStore.entriesForReplay(entries, inactive).isEmpty())
        assertTrue(LearningStore.save(temp.root, "es", entries, inactive))
        assertEquals("${LearningStore.HEADER}\n", file.readText())
    }

    @Test
    fun isStoredTokenIsTolerantAndRejectsNonTokenShapes() {
        for (word in listOf(
            "hola",
            "uno-dos",
            "deep-research",
            "O'Connor",
            "don\u2019t",
            "Jean-Luc",
            "a-b-c",
            "\uD801\uDC00",
        )) {
            assertTrue("stored valido: $word", LearningStore.isStoredToken(word))
        }
        for (word in listOf(
            "",
            "-",
            "-ab",
            "ab-",
            "a--b",
            "2024-2025",
            "hola1",
            "dos palabras",
            "a_b",
            "casa!",
            "😀",
            "a".repeat(33),
        )) {
            assertFalse("stored invalido: $word", LearningStore.isStoredToken(word))
        }
    }

    @Test
    fun learnableWordFollowsPackRulesForApostrophesWithFallbackWithoutRules() {
        val es = PackRules.load(repoFile("teclado_blood_core/packs/es/rules.json"))!!
        val en = PackRules.load(repoFile("teclado_blood_core/packs/en/rules.json"))!!
        for (word in listOf("hola", "deep-research", "Jean-Luc")) {
            assertTrue("es: $word", LearningStore.isLearnableWord(word, es))
            assertTrue("en: $word", LearningStore.isLearnableWord(word, en))
            assertTrue("fallback: $word", LearningStore.isLearnableWord(word))
        }
        assertTrue("es: canción", LearningStore.isLearnableWord("canción", es))
        assertTrue("fallback: canción", LearningStore.isLearnableWord("canción"))
        assertFalse("en sin tildes: canción", LearningStore.isLearnableWord("canción", en))
        assertTrue(LearningStore.isLearnableWord("O'Connor", en))
        assertTrue(LearningStore.isLearnableWord("don't", en))
        assertFalse(LearningStore.isLearnableWord("O'Connor", es))
        assertFalse(LearningStore.isLearnableWord("don't", es))
        assertFalse(LearningStore.isLearnableWord("O'Connor"))
        for (word in listOf("-ab", "ab-", "a--b", "mundo1", "a_b", "😀")) {
            assertFalse("es invalido: $word", LearningStore.isLearnableWord(word, es))
            assertFalse("en invalido: $word", LearningStore.isLearnableWord(word, en))
        }
    }

    @Test
    fun parseWithoutRulesKeepsStoredCompoundsButStrictRulesFilterThem() {
        val text = buildString {
            append(LearningStore.HEADER).append('\n')
            append("\tdeep\tdeep-research\t2\t").append(now).append('\n')
            append("\tO'Connor\tdos\t1\t").append(now).append('\n')
            append("\t-hola\tmundo\t1\t").append(now).append('\n')
            append("\ta--b\tmundo\t1\t").append(now).append('\n')
            append("\thola\tmundo1\t1\t").append(now).append('\n')
        }
        // Loading existing rows is tolerant: internal hyphens and stored apostrophes survive.
        assertEquals(
            listOf(
                entry("", "deep", "deep-research", 2),
                entry("", "O'Connor", "dos", 1),
            ),
            LearningStore.parse(text, nowEpochDay = now),
        )
        // With pack rules only tokens valid for that pack survive.
        val es = PackRules.load(repoFile("teclado_blood_core/packs/es/rules.json"))!!
        val en = PackRules.load(repoFile("teclado_blood_core/packs/en/rules.json"))!!
        assertEquals(
            listOf(entry("", "deep", "deep-research", 2)),
            LearningStore.parse(text, nowEpochDay = now, rules = es),
        )
        assertEquals(
            listOf(
                entry("", "deep", "deep-research", 2),
                entry("", "O'Connor", "dos", 1),
            ),
            LearningStore.parse(text, nowEpochDay = now, rules = en),
        )
    }

    @Test
    fun recordWithRulesLearnsCompoundsAndPackApostrophes() {
        val es = PackRules.load(repoFile("teclado_blood_core/packs/es/rules.json"))!!
        val en = PackRules.load(repoFile("teclado_blood_core/packs/en/rules.json"))!!
        val compound = LearningStore.record(
            emptyList(),
            "deep",
            "research",
            "deep-research",
            1,
            nowEpochDay = now,
            rules = es,
        )
        assertEquals(listOf(entry("deep", "research", "deep-research", 1)), compound)
        val apostrophe = LearningStore.record(
            emptyList(),
            "",
            "I",
            "don't",
            1,
            nowEpochDay = now,
            rules = en,
        )
        assertEquals(listOf(entry("", "I", "don't", 1)), apostrophe)
        assertEquals(
            emptyList<LearningEntry>(),
            LearningStore.record(
                emptyList(),
                "",
                "I",
                "don't",
                1,
                nowEpochDay = now,
                rules = es,
            ),
        )
        assertEquals(
            emptyList<LearningEntry>(),
            LearningStore.record(emptyList(), "", "I", "don't", 1, nowEpochDay = now),
        )
        assertEquals(
            listOf(entry("deep", "research", "deep-research", 2, now + 1)),
            LearningStore.record(
                compound,
                "deep",
                "research",
                "deep-research",
                1,
                nowEpochDay = now + 1,
                rules = es,
            ),
        )
        // Boundary hyphens are never learned even when the fallback rule applies.
        for (bad in listOf("-deep", "deep-", "deep--research")) {
            assertEquals(
                "bad=$bad",
                emptyList<LearningEntry>(),
                LearningStore.record(emptyList(), "", "the", bad, 1, nowEpochDay = now, rules = es),
            )
        }
    }
}
