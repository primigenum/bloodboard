package primigenum.blood.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LearningPromotionStoreTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val today = 20_000L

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

    private fun entry(
        word: String,
        count: Int,
        lastSeen: Long = today,
        state: PromotionState = PromotionState.CANDIDATE,
    ) = PromotionEntry(word, count, lastSeen, state)

    private fun rows(root: File, day: Long = today): List<PromotionEntry> =
        LearningPromotionStore.load(root, "es", day)

    private fun confirm(
        root: File,
        word: String,
        day: Long = today,
        known: Boolean = false,
        packId: String = "es",
        onDiag: (DiagEvent, Int, Int) -> Unit = { _, _, _ -> },
        rules: PackRules? = null,
    ): PromotionConfirmResult =
        LearningPromotionStore.confirm(root, packId, word, day, known, onDiag, rules)

    private fun blockingTemp(filesDir: File, packId: String, fileName: String) {
        val tmp = File(File(File(File(filesDir, PackStore.ROOT_DIR), "user"), packId), "$fileName.tmp")
        assertTrue(tmp.mkdirs())
        val child = File(tmp, "child")
        child.writeText("x")
        assertTrue(child.isFile)
    }

    private fun promotionFile(root: File, packId: String = "es"): File =
        LearningPromotionStore.fileFor(root, packId)!!

    @Test
    fun confirmCountsCandidatesAndPromotesOnThirdConfirmation() {
        val root = temp.newFolder("confirm")
        val first = confirm(root, "Nueva")
        assertEquals(PromotionConfirmResult(false, null, PromotionStatus.TRACKED, false), first)
        assertTrue(UserLexiconStore.load(root, "es").isEmpty())
        assertEquals(listOf(entry("Nueva", 1, today)), rows(root))

        val second = confirm(root, "nueva", day = today + 1)
        assertEquals(PromotionConfirmResult(false, null, PromotionStatus.TRACKED, false), second)
        assertTrue(UserLexiconStore.load(root, "es").isEmpty())
        assertEquals(listOf(entry("Nueva", 2, today + 1)), rows(root))

        val third = confirm(root, "NUEVA", day = today + 2)
        assertEquals(
            PromotionConfirmResult(true, null, PromotionStatus.PROMOTED, true, "Nueva"),
            third,
        )
        assertEquals(listOf("Nueva"), UserLexiconStore.load(root, "es"))
        assertEquals(
            listOf(entry("Nueva", 3, today + 2, PromotionState.AUTO)),
            rows(root, today + 2),
        )

        val fourth = confirm(root, "nueva", day = today + 3)
        assertEquals(PromotionConfirmResult(false, null, PromotionStatus.TRACKED, false), fourth)
        assertEquals(listOf("Nueva"), UserLexiconStore.load(root, "es"))
        assertEquals(
            listOf(entry("Nueva", 4, today + 3, PromotionState.AUTO)),
            rows(root, today + 3),
        )
    }

    @Test
    fun autoRowCountIsCappedAtMaxCount() {
        val root = temp.newFolder("cap")
        assertTrue(UserLexiconStore.save(root, "es", listOf("Nueva")))
        assertTrue(
            LearningPromotionStore.save(
                root,
                "es",
                listOf(entry("Nueva", LearningPromotionStore.MAX_COUNT, today - 5, PromotionState.AUTO)),
                today,
            ),
        )
        val result = confirm(root, "nueva", day = today)
        assertEquals(PromotionConfirmResult(false, null, PromotionStatus.TRACKED, false), result)
        assertEquals(
            listOf(entry("Nueva", LearningPromotionStore.MAX_COUNT, today, PromotionState.AUTO)),
            rows(root),
        )
    }

    @Test
    fun manualBlockedRejectedKnownAndInvalidAreNoOps() {
        val root = temp.newFolder("noops")
        assertTrue(UserLexiconStore.save(root, "es", listOf("Manual")))
        val manual = confirm(root, "manual")
        assertEquals(PromotionConfirmResult(false, null, PromotionStatus.NOOP, false), manual)
        assertFalse(promotionFile(root).exists())
        assertEquals(listOf("Manual"), UserLexiconStore.load(root, "es"))

        assertTrue(LearningBlocklistStore.save(root, "es", listOf("bloqueada")))
        for (attempt in 0 until 3) {
            assertEquals(
                PromotionConfirmResult(false, null, PromotionStatus.NOOP, false),
                confirm(root, "Bloqueada", day = today + attempt),
            )
        }
        assertFalse(promotionFile(root).exists())
        assertEquals(listOf("Manual"), UserLexiconStore.load(root, "es"))

        val knownRoot = temp.newFolder("known")
        assertEquals(
            PromotionConfirmResult(false, null, PromotionStatus.NOOP, false),
            confirm(knownRoot, "conocida", known = true),
        )
        assertFalse(promotionFile(knownRoot).exists())
        assertTrue(UserLexiconStore.load(knownRoot, "es").isEmpty())

        val rejectedRoot = temp.newFolder("rejected")
        assertTrue(
            LearningPromotionStore.save(
                rejectedRoot,
                "es",
                listOf(entry("Rechazada", 0, today - 3, PromotionState.REJECTED)),
                today,
            ),
        )
        for (attempt in 0 until 3) {
            assertEquals(
                PromotionConfirmResult(false, null, PromotionStatus.NOOP, false),
                confirm(rejectedRoot, "rechazada", day = today + attempt),
            )
        }
        assertEquals(
            listOf(entry("Rechazada", 0, today - 3, PromotionState.REJECTED)),
            rows(rejectedRoot),
        )
        assertTrue(UserLexiconStore.load(rejectedRoot, "es").isEmpty())
    }

    @Test
    fun invalidWordsAndPackIdsAreNoOps() {
        val root = temp.newFolder("invalid")
        val invalidWords = listOf(
            "",
            "a",
            "A",
            "dos palabras",
            "abc1",
            "\uD83D\uDE00",
            "a".repeat(33),
        )
        for (word in invalidWords) {
            assertEquals(
                PromotionConfirmResult(false, null, PromotionStatus.NOOP, false),
                confirm(root, word),
            )
        }
        assertFalse(promotionFile(root).exists())
        assertTrue(UserLexiconStore.load(root, "es").isEmpty())

        // Two-scalar letters are the minimum promotable word.
        assertEquals(
            PromotionConfirmResult(false, null, PromotionStatus.TRACKED, false),
            confirm(root, "ad"),
        )
        assertEquals(listOf(entry("ad", 1)), rows(root))

        for (packId in listOf("", "ES", "../es", "e", "abcdefghi")) {
            assertEquals(
                PromotionConfirmResult(false, null, PromotionStatus.NOOP, false),
                confirm(root, "nueva", packId = packId),
            )
        }
        assertNull(LearningPromotionStore.fileFor(root, "../es"))
        assertFalse(
            File(File(File(root, PackStore.ROOT_DIR), "user"), "../es").exists(),
        )
    }

    @Test
    fun fullLexiconWithoutAutoRowsKeepsCandidateAtLimit() {
        val root = temp.newFolder("limit")
        val manual = (0 until UserLexiconStore.MAX_WORDS).map { "m" + suffix(it) }
        assertTrue(UserLexiconStore.save(root, "es", manual))
        val lexiconBytes = UserLexiconStore.fileFor(root, "es")!!.readBytes()

        assertEquals(
            PromotionConfirmResult(false, null, PromotionStatus.TRACKED, false),
            confirm(root, "nueva", day = today),
        )
        assertEquals(
            PromotionConfirmResult(false, null, PromotionStatus.TRACKED, false),
            confirm(root, "nueva", day = today + 1),
        )
        assertEquals(
            PromotionConfirmResult(false, null, PromotionStatus.LIMIT, false),
            confirm(root, "nueva", day = today + 2),
        )
        assertEquals(
            listOf(entry("nueva", 3, today + 2)),
            rows(root, today + 2),
        )
        assertEquals(UserLexiconStore.MAX_WORDS, UserLexiconStore.load(root, "es").size)
        assertTrue(lexiconBytes.contentEquals(UserLexiconStore.fileFor(root, "es")!!.readBytes()))

        // Further confirmations stay at 3 and keep the candidate pinned.
        assertEquals(
            PromotionConfirmResult(false, null, PromotionStatus.LIMIT, false),
            confirm(root, "nueva", day = today + 3),
        )
        assertEquals(
            listOf(entry("nueva", 3, today + 3)),
            rows(root, today + 3),
        )
    }

    private fun fullLexiconWithAutos(
        root: File,
        autos: List<PromotionEntry>,
        day: Long = today,
    ): List<String> {
        val manual = (0 until UserLexiconStore.MAX_WORDS - autos.size).map { "m" + suffix(it) }
        val lexicon = manual + autos.map { it.word }
        assertTrue(UserLexiconStore.save(root, "es", lexicon))
        assertTrue(LearningPromotionStore.save(root, "es", autos, day))
        return lexicon
    }

    @Test
    fun fullLexiconEvictsOnlyAutoRowWithLowestCountThenOldestLastSeen() {
        val root = temp.newFolder("evict")
        val autos = listOf(
            entry("zautoaa", 6, today - 1, PromotionState.AUTO),
            entry("zautoab", 4, today, PromotionState.AUTO),
            entry("zautoac", 4, today - 50, PromotionState.AUTO),
        )
        val original = fullLexiconWithAutos(root, autos)

        assertEquals(
            PromotionConfirmResult(false, null, PromotionStatus.TRACKED, false),
            confirm(root, "nueva", day = today),
        )
        assertEquals(
            PromotionConfirmResult(false, null, PromotionStatus.TRACKED, false),
            confirm(root, "nueva", day = today),
        )
        val promoted = confirm(root, "nueva", day = today)
        assertEquals(
            PromotionConfirmResult(true, "zautoac", PromotionStatus.PROMOTED, true, "nueva"),
            promoted,
        )

        val lexicon = UserLexiconStore.load(root, "es")
        assertEquals(UserLexiconStore.MAX_WORDS, lexicon.size)
        assertEquals("nueva", lexicon.last())
        assertFalse(lexicon.contains("zautoac"))
        assertTrue(lexicon.containsAll(original.filter { it != "zautoac" }))
        assertTrue(lexicon.containsAll(listOf("zautoaa", "zautoab")))
        assertEquals(
            listOf(
                entry("nueva", 3, today, PromotionState.AUTO),
                entry("zautoaa", 6, today - 1, PromotionState.AUTO),
                entry("zautoab", 4, today, PromotionState.AUTO),
            ),
            rows(root),
        )
    }

    @Test
    fun evictionTieBreaksByFoldedWordAndNeverPicksManual() {
        val root = temp.newFolder("tie")
        val autos = listOf(
            entry("Zautoac", 4, today - 5, PromotionState.AUTO),
            entry("zautoaa", 4, today - 5, PromotionState.AUTO),
            entry("zautoab", 9, today, PromotionState.AUTO),
        )
        val original = fullLexiconWithAutos(root, autos)
        confirm(root, "nueva", day = today)
        confirm(root, "nueva", day = today)
        val promoted = confirm(root, "nueva", day = today)
        assertEquals(
            PromotionConfirmResult(true, "zautoaa", PromotionStatus.PROMOTED, true, "nueva"),
            promoted,
        )

        val lexicon = UserLexiconStore.load(root, "es")
        assertFalse(lexicon.contains("zautoaa"))
        assertTrue(lexicon.contains("Zautoac"))
        assertTrue(lexicon.contains("zautoab"))
        assertTrue(lexicon.containsAll(original.filter { it != "zautoaa" }))
        assertEquals(
            listOf(
                entry("nueva", 3, today, PromotionState.AUTO),
                entry("zautoab", 9, today, PromotionState.AUTO),
                entry("Zautoac", 4, today - 5, PromotionState.AUTO),
            ),
            rows(root),
        )
    }

    @Test
    fun lexiconWordCandidateOrRejectedRowIsReconciledToManual() {
        val root = temp.newFolder("reconcile-confirm")
        assertTrue(UserLexiconStore.save(root, "es", listOf("Casa", "Hola")))
        assertTrue(
            LearningPromotionStore.save(
                root,
                "es",
                listOf(
                    entry("Casa", 2, today - 1, PromotionState.CANDIDATE),
                    entry("Hola", 0, today - 1, PromotionState.REJECTED),
                    entry("Otra", 1, today - 1, PromotionState.CANDIDATE),
                ),
                today,
            ),
        )
        assertEquals(
            PromotionConfirmResult(false, null, PromotionStatus.RECONCILED, false),
            confirm(root, "casa"),
        )
        assertEquals(
            listOf(
                entry("Hola", 0, today - 1, PromotionState.REJECTED),
                entry("Otra", 1, today - 1, PromotionState.CANDIDATE),
            ),
            rows(root),
        )
        assertEquals(
            PromotionConfirmResult(false, null, PromotionStatus.RECONCILED, false),
            confirm(root, "HOLA"),
        )
        assertEquals(listOf(entry("Otra", 1, today - 1, PromotionState.CANDIDATE)), rows(root))
        assertEquals(listOf("Casa", "Hola"), UserLexiconStore.load(root, "es"))
    }

    @Test
    fun formatParseRoundTripOrdersByFoldedWordAndIgnoresInvalidRows() {
        val entries = listOf(
            entry("Mundo", 3, 500, PromotionState.AUTO),
            entry("hola", 1, 400, PromotionState.CANDIDATE),
            entry("Hola", 2, 450, PromotionState.CANDIDATE),
            entry("Casa", 0, 300, PromotionState.REJECTED),
            entry("mal0", 0, 100, PromotionState.CANDIDATE),
            entry("mal1", 4, 100, PromotionState.CANDIDATE),
            entry("mal2", 2, 100, PromotionState.AUTO),
            entry("mal3", 3, 100, PromotionState.REJECTED),
            entry("mal4", 1, -1, PromotionState.CANDIDATE),
            entry("a", 1, 100, PromotionState.CANDIDATE),
            entry("dos palabras", 1, 100, PromotionState.CANDIDATE),
        )
        val text = LearningPromotionStore.format(entries)
        assertEquals(
            "blood-promotion-v1\n" +
                "Casa\t0\t300\tr\n" +
                "hola\t1\t400\tc\n" +
                "Mundo\t3\t500\ta\n",
            text,
        )
        assertEquals(
            listOf(
                entry("Casa", 0, 300, PromotionState.REJECTED),
                entry("hola", 1, 400, PromotionState.CANDIDATE),
                entry("Mundo", 3, 500, PromotionState.AUTO),
            ),
            LearningPromotionStore.parse(text),
        )
        assertEquals(
            LearningPromotionStore.parse(text),
            LearningPromotionStore.parse(text.replace("\n", "\r\n")),
        )

        val corrupt = "blood-promotion-v1\n" +
            "basura\n" +
            "Mundo\t3\n" +
            "Mundo\tx\t1\ta\n" +
            "Mundo\t3\ty\ta\n" +
            "Mundo\t3\t1\tz\n" +
            "Hola\t1\t2\tc\n" +
            "hola\t2\t3\ta\n"
        assertEquals(listOf(entry("Hola", 1, 2)), LearningPromotionStore.parse(corrupt))

        assertEquals(emptyList<PromotionEntry>(), LearningPromotionStore.parse(""))
        assertEquals(emptyList<PromotionEntry>(), LearningPromotionStore.parse("otra-cosa\nHola\t1\t2\tc\n"))
        assertEquals(
            "${LearningPromotionStore.HEADER}\n",
            LearningPromotionStore.format(emptyList()),
        )
        assertEquals(
            LearningPromotionStore.MAX_FILE_BYTES,
            19 + LearningPromotionStore.MAX_ROWS * 159,
        )
        assertEquals(636_019, LearningPromotionStore.MAX_FILE_BYTES)
    }

    @Test
    fun saveSkipsRewriteWhenBytesAreIdenticalAndLeavesNoTempFile() {
        val root = temp.newFolder("save")
        val entries = listOf(entry("Hola", 1, today), entry("Mundo", 3, today, PromotionState.AUTO))
        assertTrue(LearningPromotionStore.save(root, "es", entries, today))
        val file = promotionFile(root)
        assertTrue(file.isFile)
        assertFalse(File(file.parentFile, "${file.name}.tmp").exists())
        assertEquals(
            "blood-promotion-v1\nHola\t1\t$today\tc\nMundo\t3\t$today\ta\n",
            file.readText(),
        )

        assertTrue(file.setLastModified(1_000L))
        assertTrue(LearningPromotionStore.save(root, "es", entries.reversed(), today))
        assertEquals(1_000L, file.lastModified())

        assertTrue(
            LearningPromotionStore.save(
                root,
                "es",
                listOf(entry("Hola", 2, today)),
                today,
            ),
        )
        assertTrue(file.lastModified() != 1_000L)
        assertEquals(listOf(entry("Hola", 2, today)), rows(root))
    }

    @Test
    fun saveFailureKeepsPreviousFileAndReportsFalse() {
        val root = temp.newFolder("save-fail")
        val original = listOf(entry("Hola", 1, today))
        assertTrue(LearningPromotionStore.save(root, "es", original, today))
        val file = promotionFile(root)
        val before = file.readBytes()
        blockingTemp(root, "es", LearningPromotionStore.FILE_NAME)
        assertFalse(LearningPromotionStore.save(root, "es", listOf(entry("Otra", 1, today)), today))
        assertTrue(before.contentEquals(file.readBytes()))
        assertEquals("${LearningPromotionStore.HEADER}\nHola\t1\t$today\tc\n", file.readText())
    }

    @Test
    fun candidateExpirationDropsOnlyStaleCandidates() {
        val root = temp.newFolder("expire")
        val entries = listOf(
            entry("vieja", 2, today - 91, PromotionState.CANDIDATE),
            entry("limite", 2, today - 90, PromotionState.CANDIDATE),
            entry("auto", 3, today - 500, PromotionState.AUTO),
            entry("rechazada", 0, today - 500, PromotionState.REJECTED),
        )
        assertEquals(
            listOf(
                entry("auto", 3, today - 500, PromotionState.AUTO),
                entry("limite", 2, today - 90, PromotionState.CANDIDATE),
                entry("rechazada", 0, today - 500, PromotionState.REJECTED),
            ),
            LearningPromotionStore.canonical(entries, today),
        )
        assertTrue(LearningPromotionStore.save(root, "es", entries, today))
        assertEquals(
            listOf(
                entry("auto", 3, today - 500, PromotionState.AUTO),
                entry("limite", 2, today - 90, PromotionState.CANDIDATE),
                entry("rechazada", 0, today - 500, PromotionState.REJECTED),
            ),
            rows(root),
        )
        // Without a reference day nothing expires (export/roundtrip path).
        assertEquals(4, LearningPromotionStore.parse(LearningPromotionStore.format(entries)).size)
        // Persisting with a later day drops the candidate stored at the boundary.
        assertTrue(LearningPromotionStore.save(root, "es", rows(root), today + 1))
        assertEquals(
            listOf(
                entry("auto", 3, today - 500, PromotionState.AUTO),
                entry("rechazada", 0, today - 500, PromotionState.REJECTED),
            ),
            rows(root, today + 1),
        )
    }

    @Test
    fun pruningOverMaxRowsIsDeterministicAndProtectsLexiconAutoRows() {
        val candidates = (0 until 4_090).map { index ->
            entry(word(index), 3, 1_000L + index, PromotionState.CANDIDATE)
        }
        val protectedWords = (4_090 until 4_100).map { word(it) }
        val protectedAutos = protectedWords.map { key ->
            entry(key, 3, 1L, PromotionState.AUTO)
        }
        val orphanAuto = entry("huerfana", 3, 0L, PromotionState.AUTO)
        val input = candidates + protectedAutos + orphanAuto
        val lexicon = protectedWords.toSet()

        val pruned = LearningPromotionStore.canonical(input, lexiconWords = lexicon)
        assertEquals(LearningPromotionStore.MAX_ROWS, pruned.size)
        val keys = pruned.mapTo(HashSet()) { LearningPromotionStore.fold(it.word) }
        assertTrue(keys.containsAll(protectedWords))
        assertFalse(keys.contains("huerfana"))
        // Excess is 101 rows: the orphan auto (count 3, lastSeen 0) plus the 100
        // candidates with the oldest lastSeen; lexicon-backed autos stay even though
        // their (count 3, lastSeen 1) would sort before every candidate.
        assertEquals(4_090 - 100, pruned.count { it.state == PromotionState.CANDIDATE })
        for (index in 0 until 4_090) {
            val key = word(index)
            if (index < 100) {
                assertFalse("$key should be pruned", key in keys)
            } else {
                assertTrue("$key should stay", key in keys)
            }
        }
        val sorted = pruned.map { LearningPromotionStore.fold(it.word) }
        assertEquals(sorted.sorted(), sorted)
        assertEquals(
            pruned,
            LearningPromotionStore.canonical(input.reversed(), lexiconWords = lexicon),
        )
    }

    @Test
    fun worstCaseFileSizeMatchesMaxFileBytes() {
        fun deseret(index: Int): String = String(Character.toChars(0x10400 + index))
        val fixed = deseret(0).repeat(28)
        val entries = ArrayList<PromotionEntry>(LearningPromotionStore.MAX_ROWS)
        for (index in 0 until LearningPromotionStore.MAX_ROWS) {
            val a = deseret(index % 32)
            val b = deseret((index / 32) % 32)
            val c = deseret((index / (32 * 32)) % 32)
            val d = deseret((index / (32 * 32 * 32)) % 32)
            val word = fixed + a + b + c + d
            assertEquals(32, word.codePointCount(0, word.length))
            assertEquals(128, word.toByteArray(Charsets.UTF_8).size)
            assertTrue(LearningPromotionStore.isValidWord(word))
            entries.add(
                PromotionEntry(
                    word,
                    1_000_000,
                    Long.MAX_VALUE,
                    PromotionState.AUTO,
                ),
            )
        }
        val text = LearningPromotionStore.format(entries)
        val bytes = text.toByteArray(Charsets.UTF_8).size
        assertEquals(LearningPromotionStore.MAX_FILE_BYTES, bytes)
        assertEquals(636_019, bytes)
        assertEquals(4_001, text.count { it == '\n' })
        assertEquals(LearningPromotionStore.MAX_ROWS, LearningPromotionStore.parse(text).size)
    }

    @Test
    fun promotionSaveFailureRestoresLexicon() {
        val root = temp.newFolder("rollback")
        assertTrue(UserLexiconStore.save(root, "es", listOf("Casa")))
        confirm(root, "nueva", day = today)
        confirm(root, "nueva", day = today)
        blockingTemp(root, "es", LearningPromotionStore.FILE_NAME)
        val events = ArrayList<Triple<DiagEvent, Int, Int>>()
        val sink: (DiagEvent, Int, Int) -> Unit = { event, value, detail ->
            events.add(Triple(event, value, detail))
        }

        val result = confirm(root, "nueva", day = today, onDiag = sink)
        assertEquals(PromotionConfirmResult(false, null, PromotionStatus.FAILED, false), result)
        assertEquals(listOf("Casa"), UserLexiconStore.load(root, "es"))
        assertEquals(listOf(entry("nueva", 2, today)), rows(root))
        assertEquals(
            listOf(Triple(DiagEvent.USER_DATA_SAVE_FAILED, 1, 2)),
            events,
        )
    }

    @Test
    fun lexiconSaveFailureDoesNotPromoteOrTouchPromotions() {
        val root = temp.newFolder("lexicon-fail")
        assertTrue(UserLexiconStore.save(root, "es", listOf("Casa")))
        confirm(root, "nueva", day = today)
        confirm(root, "nueva", day = today)
        blockingTemp(root, "es", UserLexiconStore.FILE_NAME)
        val events = ArrayList<Triple<DiagEvent, Int, Int>>()
        val sink: (DiagEvent, Int, Int) -> Unit = { event, value, detail ->
            events.add(Triple(event, value, detail))
        }

        val result = confirm(root, "nueva", day = today, onDiag = sink)
        assertEquals(PromotionConfirmResult(false, null, PromotionStatus.FAILED, false), result)
        assertEquals(listOf("Casa"), UserLexiconStore.load(root, "es"))
        assertEquals(listOf(entry("nueva", 2, today)), rows(root))
        assertEquals(listOf(Triple(DiagEvent.USER_DATA_SAVE_FAILED, 1, 1)), events)
    }

    @Test
    fun reconcileDropsManualWordsAndOrphanAutoRows() {
        val entries = listOf(
            entry("Hola", 2, today, PromotionState.CANDIDATE),
            entry("Casa", 0, today, PromotionState.REJECTED),
            entry("Mundo", 3, today, PromotionState.AUTO),
            entry("Huerfana", 4, today, PromotionState.AUTO),
            entry("Pendiente", 1, today, PromotionState.CANDIDATE),
        )
        assertEquals(
            listOf(
                entry("Mundo", 3, today, PromotionState.AUTO),
                entry("Pendiente", 1, today, PromotionState.CANDIDATE),
            ),
            LearningPromotionStore.reconcile(entries, listOf("HOLA", "casa", "Mundo")),
        )
    }

    @Test
    fun reconcileWithLexiconSkipsMissingFileAndRewritesExistingRows() {
        val root = temp.newFolder("reconcile-disk")
        val emptyLexicon = listOf("Lista")
        assertTrue(
            LearningPromotionStore.reconcileWithLexicon(root, "es", emptyLexicon, today),
        )
        assertFalse(promotionFile(root).exists())

        assertTrue(
            LearningPromotionStore.save(
                root,
                "es",
                listOf(
                    entry("lista", 2, today, PromotionState.CANDIDATE),
                    entry("nueva", 1, today, PromotionState.CANDIDATE),
                    entry("vieja", 4, today, PromotionState.AUTO),
                    entry("rechazada", 0, today, PromotionState.REJECTED),
                ),
                today,
            ),
        )
        assertTrue(
            LearningPromotionStore.reconcileWithLexicon(root, "es", emptyLexicon, today),
        )
        assertEquals(
            listOf(
                entry("nueva", 1, today, PromotionState.CANDIDATE),
                entry("rechazada", 0, today, PromotionState.REJECTED),
            ),
            rows(root),
        )
        // Second pass is byte-identical and reports success.
        val before = promotionFile(root).readBytes()
        assertTrue(
            LearningPromotionStore.reconcileWithLexicon(root, "es", emptyLexicon, today),
        )
        assertTrue(before.contentEquals(promotionFile(root).readBytes()))
        assertFalse(LearningPromotionStore.reconcileWithLexicon(root, "../es", emptyLexicon, today))
    }

    @Test
    fun removeWordDropsEveryStateAndNeverCreatesMissingFile() {
        val root = temp.newFolder("remove-word")
        assertTrue(LearningPromotionStore.removeWord(root, "es", "Hola", today))
        assertFalse(promotionFile(root).exists())

        assertTrue(
            LearningPromotionStore.save(
                root,
                "es",
                listOf(
                    entry("Hola", 3, today, PromotionState.AUTO),
                    entry("Otra", 1, today, PromotionState.CANDIDATE),
                ),
                today,
            ),
        )
        assertTrue(LearningPromotionStore.removeWord(root, "es", "hola", today))
        assertEquals(listOf(entry("Otra", 1, today)), rows(root))
        assertTrue(LearningPromotionStore.removeWord(root, "es", "ausente", today))
        assertEquals(listOf(entry("Otra", 1, today)), rows(root))

        assertTrue(
            LearningPromotionStore.save(
                root,
                "es",
                listOf(entry("Casa", 0, today, PromotionState.REJECTED)),
                today,
            ),
        )
        assertTrue(LearningPromotionStore.removeWord(root, "es", "casa", today))
        assertTrue(rows(root).isEmpty())
        assertFalse(LearningPromotionStore.removeWord(root, "../es", "casa", today))
    }

    @Test
    fun isValidWordBoundariesAndFolding() {
        assertFalse(LearningPromotionStore.isValidWord(""))
        assertFalse(LearningPromotionStore.isValidWord("a"))
        assertTrue(LearningPromotionStore.isValidWord("ad"))
        assertTrue(LearningPromotionStore.isValidWord("a".repeat(32)))
        assertFalse(LearningPromotionStore.isValidWord("a".repeat(33)))
        assertFalse(LearningPromotionStore.isValidWord("abc1"))
        assertFalse(LearningPromotionStore.isValidWord("dos palabras"))
        assertFalse(LearningPromotionStore.isValidWord("\uD83D\uDE00"))
        assertTrue(LearningPromotionStore.isValidWord("Ñandú"))
        assertEquals("ñandú", LearningPromotionStore.fold("Ñandú"))
    }

    @Test
    fun throwingDiagnosticsNeverChangeConfirmResults() {
        val root = temp.newFolder("diag")
        assertTrue(UserLexiconStore.save(root, "es", listOf("Casa")))
        confirm(root, "nueva")
        confirm(root, "nueva")
        blockingTemp(root, "es", LearningPromotionStore.FILE_NAME)
        val throwing: (DiagEvent, Int, Int) -> Unit = { _, _, _ ->
            throw IllegalStateException("diag boom")
        }
        assertEquals(
            PromotionConfirmResult(false, null, PromotionStatus.FAILED, false),
            confirm(root, "nueva", onDiag = throwing),
        )
        assertEquals(listOf("Casa"), UserLexiconStore.load(root, "es"))
    }

    @Test
    fun confirmPromotesCompoundsAndAppliesPackApostropheRules() {
        val es = PackRules.load(repoFile("teclado_blood_core/packs/es/rules.json"))!!
        val en = PackRules.load(repoFile("teclado_blood_core/packs/en/rules.json"))!!
        val compoundRoot = temp.newFolder("compound")
        assertEquals(
            PromotionStatus.TRACKED,
            confirm(compoundRoot, "deep-research", day = today, rules = es).status,
        )
        assertEquals(
            PromotionStatus.TRACKED,
            confirm(compoundRoot, "deep-research", day = today + 1, rules = es).status,
        )
        val promoted = confirm(compoundRoot, "DEEP-RESEARCH", day = today + 2, rules = es)
        assertTrue(promoted.promoted)
        assertEquals(PromotionStatus.PROMOTED, promoted.status)
        assertEquals(listOf("deep-research"), UserLexiconStore.load(compoundRoot, "es"))
        assertEquals(
            listOf(entry("deep-research", 3, today + 2, PromotionState.AUTO)),
            rows(compoundRoot, today + 2),
        )

        val invalidRoot = temp.newFolder("invalid")
        for (word in listOf("deep-", "-deep", "deep--research", "2024-2025")) {
            assertEquals(word, PromotionStatus.NOOP, confirm(invalidRoot, word, rules = es).status)
        }
        assertTrue(rows(invalidRoot).isEmpty())

        val esApostrophe = temp.newFolder("apostrophe-es")
        assertEquals(PromotionStatus.NOOP, confirm(esApostrophe, "O'Connor", rules = es).status)
        assertTrue(rows(esApostrophe).isEmpty())

        val fallbackApostrophe = temp.newFolder("apostrophe-fallback")
        assertEquals(PromotionStatus.NOOP, confirm(fallbackApostrophe, "O'Connor").status)
        assertTrue(rows(fallbackApostrophe).isEmpty())

        val enApostrophe = temp.newFolder("apostrophe-en")
        for (day in 0..2) {
            confirm(enApostrophe, "O'Connor", day = today + day, packId = "en", rules = en)
        }
        assertEquals(listOf("O'Connor"), UserLexiconStore.load(enApostrophe, "en"))
        assertEquals(
            listOf(entry("O'Connor", 3, today + 2, PromotionState.AUTO)),
            LearningPromotionStore.load(enApostrophe, "en", today + 2),
        )
    }

    @Test
    fun isValidWordCountsScalarsForSupplementaryLetters() {
        val deseret = "\uD801\uDC00"
        assertFalse(LearningPromotionStore.isValidWord(deseret))
        assertTrue(LearningPromotionStore.isValidWord(deseret.repeat(2)))
        assertTrue(LearningPromotionStore.isValidWord(deseret.repeat(32)))
        assertFalse(LearningPromotionStore.isValidWord(deseret.repeat(33)))
        assertTrue(LearningPromotionStore.isValidWord("a".repeat(32)))
        assertFalse(LearningPromotionStore.isValidWord("a".repeat(33)))
    }
}
