package primigenum.blood.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream

class UserDataTransferTest {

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

    private fun word(index: Int): String {
        var value = index
        val chars = CharArray(4)
        for (position in 3 downTo 0) {
            chars[position] = 'a' + (value % 26)
            value /= 26
        }
        return "w" + String(chars)
    }

    @Test
    fun constantsAndExportUseExactHeadersAndColumns() {
        assertEquals(4 * 1024 * 1024, UserDataTransfer.MAX_IMPORT_BYTES)
        assertEquals(20_000, UserDataTransfer.MAX_IMPORT_LINES)

        val words = listOf("Hola", "GitHub")
        assertEquals("${UserLexiconStore.HEADER}\nHola\nGitHub\n", UserDataTransfer.exportLexicon(words))
        assertEquals(UserLexiconStore.format(words), UserDataTransfer.exportLexicon(words))

        val entries = listOf(
            entry("", "hola", "mundo", 2),
            entry("que", "ha", "funcionado", 5),
        )
        val expected = "${LearningStore.HEADER}\n" +
            "\thola\tmundo\t2\t$now\n" +
            "que\tha\tfuncionado\t5\t$now\n"
        assertEquals(expected, UserDataTransfer.exportLearning(entries))
        assertEquals(LearningStore.format(entries), UserDataTransfer.exportLearning(entries))
    }

    @Test
    fun importedLexiconWordsBecomeManualAndExportOmitsPromotions() {
        val filesDir = temp.newFolder("import-reconcile")
        val existing = listOf("Mundo", "Manual")
        assertTrue(UserLexiconStore.save(filesDir, "es", existing))
        assertTrue(
            LearningPromotionStore.save(
                filesDir,
                "es",
                listOf(
                    PromotionEntry("Hola", 1, now, PromotionState.CANDIDATE),
                    PromotionEntry("Mundo", 5, now, PromotionState.AUTO),
                    PromotionEntry("Vieja", 4, now, PromotionState.AUTO),
                    PromotionEntry("Rechazada", 0, now, PromotionState.REJECTED),
                    PromotionEntry("Pendiente", 2, now, PromotionState.CANDIDATE),
                ),
                now,
            ),
        )
        val text = "${UserLexiconStore.HEADER}\nHola\nLista\nHOLA\nnueva frase\n"
        val result = UserDataTransfer.importLexicon(existing, text)
        assertNull(result.error)
        assertEquals(listOf("Mundo", "Manual", "Hola", "Lista"), result.words)
        assertEquals(2, result.added)
        assertEquals(1, result.existing)
        assertEquals(1, result.invalid)
        assertEquals(4, result.resultWords)

        assertTrue(UserLexiconStore.save(filesDir, "es", result.words))
        assertTrue(
            LearningPromotionStore.reconcileWithLexicon(
                filesDir,
                "es",
                result.words,
                now,
            ),
        )
        assertEquals(
            listOf(
                PromotionEntry("Mundo", 5, now, PromotionState.AUTO),
                PromotionEntry("Pendiente", 2, now, PromotionState.CANDIDATE),
                PromotionEntry("Rechazada", 0, now, PromotionState.REJECTED),
            ),
            LearningPromotionStore.load(filesDir, "es", now),
        )

        val exported = UserDataTransfer.exportLexicon(result.words)
        assertEquals("${UserLexiconStore.HEADER}\nMundo\nManual\nHola\nLista\n", exported)
        assertEquals(UserLexiconStore.format(result.words), exported)
        assertFalse(exported.contains(LearningPromotionStore.HEADER))
        assertFalse(exported.contains("\t"))
        assertEquals(exported, UserLexiconStore.fileFor(filesDir, "es")!!.readText())
    }

    @Test
    fun lexiconExportImportRoundTrip() {
        val words = listOf("Hola", "GitHub", "canción", "niña")
        val result = UserDataTransfer.importLexicon(emptyList(), UserDataTransfer.exportLexicon(words))
        assertNull(result.error)
        assertEquals(words, result.words)
        assertEquals(4, result.added)
        assertEquals(0, result.existing)
        assertEquals(4, result.resultWords)
        assertEquals(0, result.invalid)
    }

    @Test
    fun lexiconImportHandlesCrlfEmptyInvalidAndDuplicates() {
        val text = "${UserLexiconStore.HEADER}\r\n" +
            "Hola\r\n" +
            "\r\n" +
            "hola\r\n" +
            "dos palabras\r\n" +
            "a\tb\r\n" +
            "${"a".repeat(33)}\r\n" +
            "Mundo\r\n"
        val result = UserDataTransfer.importLexicon(emptyList(), text)
        assertNull(result.error)
        assertEquals(listOf("Hola", "Mundo"), result.words)
        assertEquals(2, result.added)
        assertEquals(1, result.existing)
        assertEquals(3, result.invalid)
        assertEquals(2, result.resultWords)
    }

    @Test
    fun lexiconImportMergesWithExistingKeepingExistingSurfaceAndCounts() {
        val current = mutableListOf("GitHub", "Hola")
        val text = "${UserLexiconStore.HEADER}\nhola\nNueva\nGITHUB\nnueva\n"
        val result = UserDataTransfer.importLexicon(current, text)
        assertNull(result.error)
        assertEquals(listOf("GitHub", "Hola", "Nueva"), result.words)
        assertEquals(1, result.added)
        assertEquals(3, result.existing)
        assertEquals(3, result.resultWords)
        assertEquals(listOf("GitHub", "Hola"), current)
    }

    @Test
    fun lexiconImportDeduplicatesFoldedAccentsKeepingN() {
        val text = "${UserLexiconStore.HEADER}\n" +
            "cafe\ncafé\nCafé\nCasa\ncasa\nnandu\nñandú\n"
        val result = UserDataTransfer.importLexicon(emptyList(), text)
        assertNull(result.error)
        assertEquals(listOf("cafe", "Casa", "nandu", "ñandú"), result.words)
        assertEquals(4, result.added)
        assertEquals(3, result.existing)
        assertEquals(0, result.invalid)
        assertEquals(7, result.totalRead)
        assertEquals(4, result.resultWords)

        val existing = UserDataTransfer.importLexicon(listOf("cafe"), "${UserLexiconStore.HEADER}\ncafé\n")
        assertNull(existing.error)
        assertEquals(listOf("cafe"), existing.words)
        assertEquals(0, existing.added)
        assertEquals(1, existing.existing)
        assertEquals(1, existing.totalRead)
    }

    @Test
    fun lexiconImportRejectsBadHeaderAndNormalizesCurrentOnHeaderOnly() {
        for (text in listOf("", "otra\nHola\n", "${UserLexiconStore.HEADER} \nHola\n", " Hola\n")) {
            val result = UserDataTransfer.importLexicon(listOf("Hola"), text)
            assertEquals("text=$text", 0, result.resultWords)
            assertTrue("text=$text", result.words.isEmpty())
            assertEquals("text=$text", 0, result.added)
            assertEquals("text=$text", 0, result.existing)
            assertTrue("text=$text", result.error != null && result.error.contains("Cabecera"))
        }
        val normalized = UserDataTransfer.importLexicon(
            listOf("Hola", "hola", "dos palabras"),
            "${UserLexiconStore.HEADER}\n",
        )
        assertNull(normalized.error)
        assertEquals(listOf("Hola"), normalized.words)
        assertEquals(0, normalized.added)
        assertEquals(0, normalized.existing)
        assertEquals(0, normalized.invalid)
        assertEquals(1, normalized.resultWords)
    }

    @Test
    fun lexiconImportOverMaxWordsReturnsErrorWithoutPartialWords() {
        val current = (0 until UserLexiconStore.MAX_WORDS - 1).map { word(it) }
        val acceptedText = "${UserLexiconStore.HEADER}\n${word(UserLexiconStore.MAX_WORDS - 1)}\n"
        val accepted = UserDataTransfer.importLexicon(current, acceptedText)
        assertNull(accepted.error)
        assertEquals(UserLexiconStore.MAX_WORDS, accepted.words.size)
        assertEquals(1, accepted.added)
        assertEquals(UserLexiconStore.MAX_WORDS, accepted.resultWords)

        val overflowText = "${UserLexiconStore.HEADER}\n" +
            "${word(UserLexiconStore.MAX_WORDS - 1)}\n" +
            "${word(UserLexiconStore.MAX_WORDS)}\n"
        val overflow = UserDataTransfer.importLexicon(current, overflowText)
        assertTrue(overflow.words.isEmpty())
        assertEquals(0, overflow.added)
        assertEquals(0, overflow.existing)
        assertEquals(0, overflow.resultWords)
        assertTrue(overflow.error != null && overflow.error.contains(UserLexiconStore.MAX_WORDS.toString()))
        assertEquals(UserLexiconStore.MAX_WORDS - 1, current.size)
    }

    @Test
    fun learningExportImportRoundTripV2() {
        val entries = listOf(
            entry("", "hola", "mundo", 3),
            entry("que", "ha", "funcionado", 5),
        )
        val exported = UserDataTransfer.exportLearning(entries)
        val result = UserDataTransfer.importLearning(emptyList(), exported, now)
        assertNull(result.error)
        assertEquals(entries, result.rows)
        assertEquals(2, result.added)
        assertEquals(0, result.updated)
        assertEquals(2, result.resultRows)
        assertEquals(exported, UserDataTransfer.exportLearning(result.rows))
    }

    @Test
    fun learningImportV1AssignsNowEpochDayAndMigratesToV2OnExport() {
        val text = "${LearningStore.LEGACY_HEADER_V1}\n" +
            "\thola\tmundo\t2\n" +
            "que\tha\tfuncionado\t5\n"
        val result = UserDataTransfer.importLearning(emptyList(), text, now)
        assertNull(result.error)
        assertEquals(
            listOf(
                entry("", "hola", "mundo", 2),
                entry("que", "ha", "funcionado", 5),
            ),
            result.rows,
        )
        assertEquals(2, result.added)
        assertEquals(0, result.updated)
        assertEquals(2, result.resultRows)
        assertEquals(
            "${LearningStore.HEADER}\n" +
                "\thola\tmundo\t2\t$now\n" +
                "que\tha\tfuncionado\t5\t$now\n",
            UserDataTransfer.exportLearning(result.rows),
        )
    }

    @Test
    fun learningImportV2MergesSumsCapAndTakesMaxLastSeen() {
        val current = mutableListOf(
            entry("", "hola", "mundo", 2, now - 10),
            entry("", "que", "tal", 1, now),
        )
        val text = "${LearningStore.HEADER}\n" +
            "\tHola\tMundo\t600000\t${now - 5}\n" +
            "\tque\ttal\t${LearningStore.MAX_COUNT}\t${now - 20}\n" +
            "\tuna\tcasa\t3\t$now\n"
        val result = UserDataTransfer.importLearning(current, text, now)
        assertNull(result.error)
        assertEquals(
            listOf(
                entry("", "hola", "mundo", 600_002, now - 5),
                entry("", "que", "tal", LearningStore.MAX_COUNT, now),
                entry("", "una", "casa", 3, now),
            ),
            result.rows,
        )
        assertEquals(1, result.added)
        assertEquals(2, result.updated)
        assertEquals(3, result.resultRows)
        assertEquals(
            listOf(
                entry("", "hola", "mundo", 2, now - 10),
                entry("", "que", "tal", 1, now),
            ),
            current,
        )
    }

    @Test
    fun learningImportFiltersBlockedExpiredInvalidAndNormalizesCurrent() {
        val current = listOf(
            entry("", "hola", "mundo", 1, now),
            entry("", "vieja", "fila", 2, now - 91),
            entry("", "una", "bloqueada", 3, now),
        )
        val text = "${LearningStore.HEADER}\n" +
            "\tque\tcasa\t2\t$now\n" +
            "\tbloqueada\ttal\t3\t$now\n" +
            "\totra\tmuy\t4\t${now - 91}\n" +
            "\tdos palabras\ttal\t5\t$now\n" +
            "\thola1\ttal\t6\t$now\n"
        val result = UserDataTransfer.importLearning(current, text, now, blockedWords = setOf("BLOQUEADA"))
        assertNull(result.error)
        assertEquals(
            listOf(
                entry("", "hola", "mundo", 1, now),
                entry("", "que", "casa", 2, now),
            ),
            result.rows,
        )
        assertEquals(1, result.added)
        assertEquals(0, result.updated)
        assertEquals(2, result.resultRows)
    }

    @Test
    fun learningImportV1IsFilteredByBlockedWords() {
        val text = "${LearningStore.LEGACY_HEADER_V1}\n" +
            "\thola\tmundo\t1\n" +
            "\tque\tcasa\t2\n"
        val result = UserDataTransfer.importLearning(
            emptyList(),
            text,
            now,
            blockedWords = setOf("mundo"),
        )
        assertNull(result.error)
        assertEquals(listOf(entry("", "que", "casa", 2, now)), result.rows)
        assertEquals(1, result.added)
        assertEquals(0, result.updated)
        assertEquals(1, result.resultRows)
    }

    @Test
    fun learningImportRejectsBadHeaderWithoutChanges() {
        val current = listOf(entry("", "hola", "mundo", 1, now))
        for (text in listOf(
            "",
            "otra\n\thola\tmundo\t1\t$now\n",
            "${LearningStore.HEADER} \n\thola\tmundo\t1\t$now\n",
            "\n${LearningStore.HEADER}\n\thola\tmundo\t1\t$now\n",
        )) {
            val result = UserDataTransfer.importLearning(current, text, now)
            assertEquals("text=$text", 0, result.resultRows)
            assertTrue("text=$text", result.rows.isEmpty())
            assertEquals("text=$text", 0, result.added)
            assertEquals("text=$text", 0, result.updated)
            assertTrue("text=$text", result.error != null && result.error.contains("Cabecera"))
            assertEquals(listOf(entry("", "hola", "mundo", 1, now)), current)
        }
    }

    @Test
    fun learningImportAcceptsCrlfForV1AndV2() {
        val v2 = "${LearningStore.HEADER}\r\n\thola\tmundo\t2\t$now\r\n"
        val v2Result = UserDataTransfer.importLearning(emptyList(), v2, now)
        assertNull(v2Result.error)
        assertEquals(listOf(entry("", "hola", "mundo", 2, now)), v2Result.rows)
        assertEquals(1, v2Result.added)

        val v1 = "${LearningStore.LEGACY_HEADER_V1}\r\n\thola\tmundo\t2\r\n"
        val v1Result = UserDataTransfer.importLearning(emptyList(), v1, now)
        assertNull(v1Result.error)
        assertEquals(listOf(entry("", "hola", "mundo", 2, now)), v1Result.rows)
        assertEquals(1, v1Result.added)
    }

    @Test
    fun learningImportHeaderOnlyNormalizesCurrent() {
        val current = listOf(
            entry("", "hola", "mundo", 1, now),
            entry("", "vieja", "fila", 2, now - 91),
        )
        val result = UserDataTransfer.importLearning(current, "${LearningStore.HEADER}\n", now)
        assertNull(result.error)
        assertEquals(listOf(entry("", "hola", "mundo", 1, now)), result.rows)
        assertEquals(0, result.added)
        assertEquals(0, result.updated)
        assertEquals(1, result.resultRows)
    }

    @Test
    fun learningImportDecaysOlderCurrentRowsToNewerDayBeforeSumming() {
        val current = listOf(entry("", "hola", "mundo", 8, now - 30))
        val text = "${LearningStore.HEADER}\n\thola\tmundo\t2\t$now\n"
        val result = UserDataTransfer.importLearning(current, text, now)
        assertNull(result.error)
        assertEquals(listOf(entry("", "hola", "mundo", 6, now)), result.rows)
        assertEquals(0, result.added)
        assertEquals(1, result.updated)
        assertEquals(1, result.resultRows)
    }

    @Test
    fun learningImportCountsAgainstEffectiveCurrent() {
        val current = listOf(
            entry("", "hola", "mundo", 1, now - 91),
            entry("", "que", "tal", 1, now),
        )
        val text = "${LearningStore.HEADER}\n" +
            "\thola\tmundo\t2\t$now\n" +
            "\tque\ttal\t2\t$now\n"
        val result = UserDataTransfer.importLearning(current, text, now)
        assertNull(result.error)
        assertEquals(
            listOf(
                entry("", "hola", "mundo", 2, now),
                entry("", "que", "tal", 3, now),
            ),
            result.rows,
        )
        assertEquals(1, result.added)
        assertEquals(1, result.updated)
        assertEquals(2, result.resultRows)
    }

    @Test
    fun learningImportPrunesResultToMaxRowsAndCountsExact() {
        val current = (0 until 3000).map { index ->
            entry("", "p", word(index), 5, now)
        }
        val importedEntries = (3000 until 5000).map { index ->
            entry("", "p", word(index), 6, now)
        }
        val result = UserDataTransfer.importLearning(
            current,
            UserDataTransfer.exportLearning(importedEntries),
            now,
        )
        assertNull(result.error)
        assertEquals(2000, result.added)
        assertEquals(0, result.updated)
        assertEquals(LearningStore.MAX_ROWS, result.resultRows)
        assertEquals(LearningStore.MAX_ROWS, result.rows.size)
        assertEquals(2000, result.rows.count { it.count == 6 })
        assertEquals(2000, result.rows.count { it.count == 5 })
        assertTrue(result.rows.any { it.next == word(1999) })
        assertFalse(result.rows.any { it.next == word(2000) })
        assertTrue(result.rows.any { it.next == word(3000) })
        assertEquals(3000, current.size)
    }

    @Test
    fun readBoundedUtf8DecodesValidUtf8AndEnforcesByteLimit() {
        val text = "canción привет ñ\n"
        val bytes = text.toByteArray(Charsets.UTF_8)
        assertEquals(
            text,
            UserDataTransfer.readBoundedUtf8(
                ByteArrayInputStream(bytes),
                maxBytes = bytes.size,
                maxLines = 10,
            ),
        )
        assertEquals(
            "",
            UserDataTransfer.readBoundedUtf8(
                ByteArrayInputStream(ByteArray(0)),
                maxBytes = 0,
                maxLines = 0,
            ),
        )
        try {
            UserDataTransfer.readBoundedUtf8(
                ByteArrayInputStream(bytes),
                maxBytes = bytes.size - 1,
                maxLines = 10,
            )
            fail("expected byte limit failure")
        } catch (e: UserDataImportException) {
            assertTrue(e.message!!.contains("bytes"))
        }
    }

    @Test
    fun readBoundedUtf8EnforcesLineLimit() {
        assertEquals(
            "a\nb\nc\n",
            UserDataTransfer.readBoundedUtf8(
                ByteArrayInputStream("a\nb\nc\n".toByteArray(Charsets.UTF_8)),
                maxLines = 3,
            ),
        )
        assertEquals(
            "a\nb\nc",
            UserDataTransfer.readBoundedUtf8(
                ByteArrayInputStream("a\nb\nc".toByteArray(Charsets.UTF_8)),
                maxLines = 3,
            ),
        )
        assertEquals(
            "a\r\nb\r\nc\r\n",
            UserDataTransfer.readBoundedUtf8(
                ByteArrayInputStream("a\r\nb\r\nc\r\n".toByteArray(Charsets.UTF_8)),
                maxLines = 3,
            ),
        )
        try {
            UserDataTransfer.readBoundedUtf8(
                ByteArrayInputStream("a\nb\nc\nd\n".toByteArray(Charsets.UTF_8)),
                maxLines = 3,
            )
            fail("expected line limit failure")
        } catch (e: UserDataImportException) {
            assertTrue(e.message!!.contains("líneas"))
        }

        val exactDefault = "a\n".repeat(UserDataTransfer.MAX_IMPORT_LINES)
        assertEquals(
            exactDefault,
            UserDataTransfer.readBoundedUtf8(ByteArrayInputStream(exactDefault.toByteArray(Charsets.UTF_8))),
        )
        try {
            val tooMany = "a\n".repeat(UserDataTransfer.MAX_IMPORT_LINES + 1)
            UserDataTransfer.readBoundedUtf8(ByteArrayInputStream(tooMany.toByteArray(Charsets.UTF_8)))
            fail("expected default line limit failure")
        } catch (e: UserDataImportException) {
            assertTrue(e.message!!.contains("líneas"))
        }
    }

    @Test
    fun readBoundedUtf8RejectsInvalidUtf8() {
        for (bad in listOf(
            byteArrayOf(0xC3.toByte(), 0x28),
            byteArrayOf(0xFF.toByte()),
            byteArrayOf(0x80.toByte()),
        )) {
            try {
                UserDataTransfer.readBoundedUtf8(ByteArrayInputStream(bad))
                fail("expected UTF-8 failure for ${bad.toList()}")
            } catch (e: UserDataImportException) {
                assertTrue(e.message!!.contains("UTF-8"))
            }
        }
    }
}
