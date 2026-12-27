package primigenum.blood.keyboard

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class UserDataManagerTest {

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
    fun loadEmptyNullAndInvalidPackIds() {
        val root = temp.root
        assertEquals(
            UserDataSnapshot(null, emptyList(), emptyList(), 0),
            UserDataManager.load(root, null),
        )
        val missing = UserDataManager.load(root, "es")
        assertEquals("es", missing.packId)
        assertTrue(missing.lexicon.isEmpty())
        assertTrue(missing.learningWords.isEmpty())
        assertEquals(0, missing.learningRows)
        for (invalid in listOf("", "ES", "e1", "../es", "es/../en", "a".repeat(9))) {
            val snapshot = UserDataManager.load(root, invalid)
            assertEquals(null, snapshot.packId)
            assertTrue(snapshot.lexicon.isEmpty())
            assertTrue(snapshot.learningWords.isEmpty())
            assertEquals(0, snapshot.learningRows)
        }
        assertFalse(File(root, PackStore.ROOT_DIR).exists())
    }

    @Test
    fun loadReturnsLexiconAndLearningWordsWithUniqueWordsAndRowCount() {
        val root = temp.root
        assertTrue(UserLexiconStore.save(root, "es", listOf("Xkopr", "GitHub")))
        val rows = listOf(
            entry("", "hola", "mundo", 3),
            entry("que", "ha", "funcionado", 1),
            entry("hola", "mundo", "otra", 2),
        )
        assertTrue(LearningStore.save(root, "es", rows))
        val snapshot = UserDataManager.load(root, "es", nowEpochDay = now)
        assertEquals("es", snapshot.packId)
        assertEquals(listOf("Xkopr", "GitHub"), snapshot.lexicon)
        assertEquals(
            listOf("funcionado", "ha", "hola", "mundo", "otra", "que"),
            snapshot.learningWords,
        )
        assertEquals(3, snapshot.learningRows)
    }

    @Test
    fun lexiconOperationsOnlyTouchLexiconFile() {
        val root = temp.root
        UserLexiconStore.save(root, "es", listOf("Xkopr", "GitHub", "Casa"))
        LearningStore.save(
            root,
            "es",
            listOf(
                entry("", "hola", "mundo", 2),
                entry("que", "ha", "funcionado", 1),
            ),
        )
        LearningBlocklistStore.save(root, "es", listOf("bloqueada"))
        val learningFile = LearningStore.fileFor(root, "es")!!
        val learningBytes = learningFile.readBytes()
        val blocklistFile = LearningBlocklistStore.fileFor(root, "es")!!
        val blocklistBytes = blocklistFile.readBytes()
        val before = UserDataManager.load(root, "es", nowEpochDay = now)

        val afterDelete = UserDataManager.deleteLexiconWord(root, "es", "xkopr", nowEpochDay = now)
        assertEquals(listOf("GitHub", "Casa"), afterDelete.lexicon)
        assertEquals(before.learningWords, afterDelete.learningWords)
        assertEquals(before.learningRows, afterDelete.learningRows)
        assertArrayEquals(learningBytes, learningFile.readBytes())
        assertArrayEquals(blocklistBytes, blocklistFile.readBytes())

        val afterClear = UserDataManager.clearLexicon(root, "es", nowEpochDay = now)
        assertTrue(afterClear.lexicon.isEmpty())
        assertEquals(before.learningWords, afterClear.learningWords)
        assertEquals(before.learningRows, afterClear.learningRows)
        assertArrayEquals(learningBytes, learningFile.readBytes())
        assertArrayEquals(blocklistBytes, blocklistFile.readBytes())
        assertEquals("${UserLexiconStore.HEADER}\n", UserLexiconStore.fileFor(root, "es")!!.readText())
    }

    @Test
    fun learningOperationsOnlyTouchLearningFiles() {
        val root = temp.root
        UserLexiconStore.save(root, "es", listOf("Xkopr", "GitHub"))
        LearningStore.save(root, "es", listOf(entry("", "hola", "mundo", 2)))
        val lexiconFile = UserLexiconStore.fileFor(root, "es")!!
        val lexiconBytes = lexiconFile.readBytes()

        val afterDelete = UserDataManager.deleteLearningWord(root, "es", "hola", nowEpochDay = now)
        assertTrue(afterDelete.learningWords.isEmpty())
        assertEquals(0, afterDelete.learningRows)
        assertEquals(listOf("Xkopr", "GitHub"), afterDelete.lexicon)
        assertArrayEquals(lexiconBytes, lexiconFile.readBytes())
        assertEquals(listOf("hola"), LearningBlocklistStore.load(root, "es"))
        assertEquals("${LearningStore.HEADER}\n", LearningStore.fileFor(root, "es")!!.readText())

        LearningStore.save(root, "es", listOf(entry("", "hola", "mundo", 2)))
        val afterClear = UserDataManager.clearLearning(root, "es", nowEpochDay = now)
        assertTrue(afterClear.learningWords.isEmpty())
        assertEquals(0, afterClear.learningRows)
        assertEquals(listOf("Xkopr", "GitHub"), afterClear.lexicon)
        assertArrayEquals(lexiconBytes, lexiconFile.readBytes())
        assertEquals("${LearningStore.HEADER}\n", LearningStore.fileFor(root, "es")!!.readText())
        assertEquals("${LearningBlocklistStore.HEADER}\n", LearningBlocklistStore.fileFor(root, "es")!!.readText())
        assertTrue(LearningBlocklistStore.load(root, "es").isEmpty())
    }

    @Test
    fun deleteLearningWordRemovesRowsWhereWordAppearsInAnyPositionAndBlocksIt() {
        val root = temp.root
        UserLexiconStore.save(root, "es", listOf("Casa"))
        val rows = listOf(
            entry("", "Hola", "mundo", 1),
            entry("hola", "que", "tal", 1),
            entry("", "que", "HOLA", 1),
            entry("", "que", "ha", 2),
            entry("que", "ha", "funcionado", 3),
        )
        LearningStore.save(root, "es", rows)
        LearningBlocklistStore.save(root, "es", listOf("previa"))
        val lexiconFile = UserLexiconStore.fileFor(root, "es")!!
        val lexiconBytes = lexiconFile.readBytes()

        val snapshot = UserDataManager.deleteLearningWord(root, "es", "HoLa", nowEpochDay = now)

        assertEquals(2, snapshot.learningRows)
        assertEquals(listOf("funcionado", "ha", "que"), snapshot.learningWords)
        assertEquals(
            listOf(
                entry("", "que", "ha", 2),
                entry("que", "ha", "funcionado", 3),
            ),
            LearningStore.load(root, "es", nowEpochDay = now),
        )
        assertEquals(listOf("previa", "hola"), LearningBlocklistStore.load(root, "es"))
        assertEquals(listOf("Casa"), snapshot.lexicon)
        assertArrayEquals(lexiconBytes, lexiconFile.readBytes())
    }

    @Test
    fun deleteLexiconWordIsCaseInsensitiveAndNoOpsForAbsentOrInvalidWords() {
        val root = temp.root
        UserLexiconStore.save(root, "es", listOf("Xkopr", "GitHub"))
        val lexiconFile = UserLexiconStore.fileFor(root, "es")!!
        val canonicalBytes = lexiconFile.readBytes()

        val absent = UserDataManager.deleteLexiconWord(root, "es", "Ausente")
        assertEquals(listOf("Xkopr", "GitHub"), absent.lexicon)
        assertArrayEquals(canonicalBytes, lexiconFile.readBytes())

        val empty = UserDataManager.deleteLexiconWord(root, "es", "")
        assertEquals(listOf("Xkopr", "GitHub"), empty.lexicon)
        assertArrayEquals(canonicalBytes, lexiconFile.readBytes())

        val invalid = UserDataManager.deleteLexiconWord(root, "es", "dos palabras")
        assertEquals(listOf("Xkopr", "GitHub"), invalid.lexicon)
        assertArrayEquals(canonicalBytes, lexiconFile.readBytes())

        val after = UserDataManager.deleteLexiconWord(root, "es", "GITHUB")
        assertEquals(listOf("Xkopr"), after.lexicon)

        val cleared = UserDataManager.clearLexicon(root, "es")
        assertTrue(cleared.lexicon.isEmpty())
        assertEquals("${UserLexiconStore.HEADER}\n", lexiconFile.readText())
        val again = UserDataManager.clearLexicon(root, "es")
        assertTrue(again.lexicon.isEmpty())
        assertEquals("${UserLexiconStore.HEADER}\n", lexiconFile.readText())
    }

    @Test
    fun deleteLearningWordNoOpsForInvalidWordsAndBlocksAbsentValidWord() {
        val root = temp.root
        LearningStore.save(root, "es", listOf(entry("", "hola", "mundo", 2)))
        val learningFile = LearningStore.fileFor(root, "es")!!
        val blocklistFile = LearningBlocklistStore.fileFor(root, "es")!!
        val bytes = learningFile.readBytes()
        for (word in listOf("", "dos palabras", "abc1", "😀")) {
            val snapshot = UserDataManager.deleteLearningWord(root, "es", word, nowEpochDay = now)
            assertEquals(listOf("hola", "mundo"), snapshot.learningWords)
            assertEquals(1, snapshot.learningRows)
            assertFalse(blocklistFile.exists())
            assertArrayEquals(bytes, learningFile.readBytes())
        }
        val absent = UserDataManager.deleteLearningWord(root, "es", "ausente", nowEpochDay = now)
        assertEquals(listOf("hola", "mundo"), absent.learningWords)
        assertEquals(1, absent.learningRows)
        assertEquals(listOf("ausente"), LearningBlocklistStore.load(root, "es"))
        assertArrayEquals(bytes, learningFile.readBytes())
    }

    @Test
    fun snapshotHidesExpiredAndBlockedRows() {
        val root = temp.root
        assertTrue(
            LearningStore.save(
                root,
                "es",
                listOf(
                    entry("", "hola", "mundo", 1, now - 91),
                    entry("", "que", "casa", 2, now - 90),
                    entry("", "una", "bloqueada", 3, now),
                    entry("", "otra", "cosa", 4, now),
                ),
            ),
        )
        assertTrue(LearningBlocklistStore.save(root, "es", listOf("bloqueada")))

        val snapshot = UserDataManager.load(root, "es", nowEpochDay = now)
        assertEquals(2, snapshot.learningRows)
        assertEquals(listOf("casa", "cosa", "otra", "que"), snapshot.learningWords)
        assertTrue(snapshot.lexicon.isEmpty())

        val deleted = UserDataManager.deleteLearningWord(root, "es", "BLOQUEADA", nowEpochDay = now)
        assertEquals(listOf("bloqueada"), LearningBlocklistStore.load(root, "es"))
        assertEquals(2, deleted.learningRows)
        assertEquals(listOf("casa", "cosa", "otra", "que"), deleted.learningWords)
        assertEquals(
            listOf(
                entry("", "otra", "cosa", 4, now),
                entry("", "que", "casa", 2, now - 90),
            ),
            LearningStore.load(root, "es", nowEpochDay = now),
        )
    }

    @Test
    fun operationsAreScopedToPackAndNeverTouchOtherPack() {
        val root = temp.root
        UserLexiconStore.save(root, "es", listOf("Xkopr"))
        LearningStore.save(root, "es", listOf(entry("", "hola", "mundo", 1)))
        LearningBlocklistStore.save(root, "es", listOf("previa"))
        UserLexiconStore.save(root, "en", listOf("GitHub"))
        LearningStore.save(root, "en", listOf(entry("", "hello", "world", 2)))
        LearningBlocklistStore.save(root, "en", listOf("blocked"))
        val enLexicon = UserLexiconStore.fileFor(root, "en")!!.readBytes()
        val enLearning = LearningStore.fileFor(root, "en")!!.readBytes()
        val enBlocklist = LearningBlocklistStore.fileFor(root, "en")!!.readBytes()

        UserDataManager.deleteLexiconWord(root, "es", "Xkopr", nowEpochDay = now)
        UserDataManager.deleteLearningWord(root, "es", "hola", nowEpochDay = now)
        UserDataManager.clearLexicon(root, "es", nowEpochDay = now)
        UserDataManager.clearLearning(root, "es", nowEpochDay = now)

        assertArrayEquals(enLexicon, UserLexiconStore.fileFor(root, "en")!!.readBytes())
        assertArrayEquals(enLearning, LearningStore.fileFor(root, "en")!!.readBytes())
        assertArrayEquals(enBlocklist, LearningBlocklistStore.fileFor(root, "en")!!.readBytes())
        val en = UserDataManager.load(root, "en", nowEpochDay = now)
        assertEquals(listOf("GitHub"), en.lexicon)
        assertEquals(listOf("hello", "world"), en.learningWords)
        assertEquals(1, en.learningRows)
        val es = UserDataManager.load(root, "es", nowEpochDay = now)
        assertTrue(es.lexicon.isEmpty())
        assertTrue(es.learningWords.isEmpty())
        assertEquals(0, es.learningRows)
        assertTrue(LearningBlocklistStore.load(root, "es").isEmpty())
    }

    @Test
    fun corruptAndMissingFilesAreTolerated() {
        val root = temp.root
        val lexiconFile = UserLexiconStore.fileFor(root, "es")!!
        val learningFile = LearningStore.fileFor(root, "es")!!
        lexiconFile.parentFile!!.mkdirs()
        lexiconFile.writeText("basura\nXkopr\n")
        learningFile.writeText("${LearningStore.HEADER}\n\thola\tmundo\tzz\nbasura\n")

        val snapshot = UserDataManager.load(root, "es")
        assertEquals("es", snapshot.packId)
        assertTrue(snapshot.lexicon.isEmpty())
        assertTrue(snapshot.learningWords.isEmpty())
        assertEquals(0, snapshot.learningRows)

        val afterDelete = UserDataManager.deleteLexiconWord(root, "es", "Xkopr")
        assertTrue(afterDelete.lexicon.isEmpty())
        assertEquals("basura\nXkopr\n", lexiconFile.readText())
        val afterClear = UserDataManager.clearLexicon(root, "es")
        assertTrue(afterClear.lexicon.isEmpty())
        assertEquals("${UserLexiconStore.HEADER}\n", lexiconFile.readText())
        val afterClearLearning = UserDataManager.clearLearning(root, "es")
        assertTrue(afterClearLearning.learningWords.isEmpty())
        assertEquals("${LearningStore.HEADER}\n", learningFile.readText())
        assertEquals(
            "${LearningBlocklistStore.HEADER}\n",
            LearningBlocklistStore.fileFor(root, "es")!!.readText(),
        )

        val missing = UserDataManager.deleteLearningWord(root, "en", "hola", nowEpochDay = now)
        assertTrue(missing.learningWords.isEmpty())
        assertEquals(0, missing.learningRows)
        assertTrue(LearningStore.load(root, "en", nowEpochDay = now).isEmpty())
        assertEquals("${LearningStore.HEADER}\n", LearningStore.fileFor(root, "en")!!.readText())
        assertEquals(listOf("hola"), LearningBlocklistStore.load(root, "en"))
    }

    @Test
    fun invalidPackIdsNeverTouchDisk() {
        val root = temp.root
        UserLexiconStore.save(root, "es", listOf("Xkopr"))
        LearningStore.save(root, "es", listOf(entry("", "hola", "mundo", 1)))
        LearningBlocklistStore.save(root, "es", listOf("bloqueada"))
        val lexiconFile = UserLexiconStore.fileFor(root, "es")!!
        val learningFile = LearningStore.fileFor(root, "es")!!
        val blocklistFile = LearningBlocklistStore.fileFor(root, "es")!!
        val lexiconBytes = lexiconFile.readBytes()
        val learningBytes = learningFile.readBytes()
        val blocklistBytes = blocklistFile.readBytes()
        val traversal = File(File(root, PackStore.ROOT_DIR), "es")

        for (invalid in listOf(null, "", "ES", "../es", "es/../en", "e", "9x", "abcdefghi")) {
            assertEquals(
                UserDataSnapshot(null, emptyList(), emptyList(), 0),
                UserDataManager.load(root, invalid),
            )
            UserDataManager.deleteLexiconWord(root, invalid, "Xkopr")
            UserDataManager.clearLexicon(root, invalid)
            UserDataManager.deleteLearningWord(root, invalid, "hola")
            UserDataManager.clearLearning(root, invalid)
        }

        assertArrayEquals(lexiconBytes, lexiconFile.readBytes())
        assertArrayEquals(learningBytes, learningFile.readBytes())
        assertArrayEquals(blocklistBytes, blocklistFile.readBytes())
        assertFalse(traversal.exists())
    }

    @Test
    fun writeFailureReturnsEmptySnapshotWithoutThrowing() {
        val notADirectory = temp.newFile("files")
        assertEquals(
            UserDataSnapshot(null, emptyList(), emptyList(), 0),
            UserDataManager.clearLexicon(notADirectory, "es"),
        )
        assertEquals(
            UserDataSnapshot(null, emptyList(), emptyList(), 0),
            UserDataManager.clearLearning(notADirectory, "es"),
        )
        val loaded = UserDataManager.load(notADirectory, "es")
        assertEquals("es", loaded.packId)
        assertTrue(loaded.lexicon.isEmpty())
        assertEquals(
            UserDataSnapshot("es", emptyList(), emptyList(), 0),
            UserDataManager.deleteLexiconWord(notADirectory, "es", "Xkopr"),
        )
        assertEquals(
            UserDataSnapshot(null, emptyList(), emptyList(), 0),
            UserDataManager.deleteLearningWord(notADirectory, "es", "hola"),
        )
    }

    private fun blockingTemp(filesDir: File, packId: String, fileName: String) {
        val tmp = File(File(File(File(filesDir, PackStore.ROOT_DIR), "user"), packId), "$fileName.tmp")
        assertTrue(tmp.mkdirs())
        val child = File(tmp, "child")
        child.writeText("x")
        assertTrue(child.isFile)
    }

    @Test
    fun diagnosticsStaySilentOnSuccessfulOperations() {
        val root = temp.root
        assertTrue(UserLexiconStore.save(root, "es", listOf("Xkopr")))
        assertTrue(LearningStore.save(root, "es", listOf(entry("", "hola", "mundo", 2))))
        val events = ArrayList<Triple<DiagEvent, Int, Int>>()
        val sink: (DiagEvent, Int, Int) -> Unit = { event, value, detail ->
            events.add(Triple(event, value, detail))
        }

        assertEquals("es", UserDataManager.load(root, "es", nowEpochDay = now, onDiag = sink).packId)
        UserDataManager.deleteLexiconWord(root, "es", "Xkopr", nowEpochDay = now, onDiag = sink)
        UserDataManager.clearLexicon(root, "es", nowEpochDay = now, onDiag = sink)
        assertTrue(LearningStore.save(root, "es", listOf(entry("", "hola", "mundo", 2))))
        UserDataManager.deleteLearningWord(root, "es", "hola", nowEpochDay = now, onDiag = sink)
        UserDataManager.clearLearning(root, "es", nowEpochDay = now, onDiag = sink)
        assertEquals(emptyList<Triple<DiagEvent, Int, Int>>(), events)
    }

    @Test
    fun clearSaveFailuresEmitUserDataSaveFailedWithClearOpIds() {
        val notADirectory = temp.newFile("files")
        val events = ArrayList<Triple<DiagEvent, Int, Int>>()
        val sink: (DiagEvent, Int, Int) -> Unit = { event, value, detail ->
            events.add(Triple(event, value, detail))
        }

        assertEquals(
            UserDataSnapshot(null, emptyList(), emptyList(), 0),
            UserDataManager.clearLexicon(notADirectory, "es", onDiag = sink),
        )
        assertEquals(
            UserDataSnapshot(null, emptyList(), emptyList(), 0),
            UserDataManager.clearLearning(notADirectory, "es", onDiag = sink),
        )
        assertEquals(
            listOf(
                Triple(DiagEvent.USER_DATA_SAVE_FAILED, UserDataManager.DIAG_VALUE_LEXICON_CLEAR, 1),
                Triple(DiagEvent.USER_DATA_SAVE_FAILED, UserDataManager.DIAG_VALUE_LEARNING_CLEAR, 1),
            ),
            events,
        )
    }

    @Test
    fun clearLearningSecondSaveFailureReportsStepTwo() {
        val root = temp.newFolder("clear-step2")
        blockingTemp(root, "es", LearningBlocklistStore.FILE_NAME)
        val events = ArrayList<Triple<DiagEvent, Int, Int>>()
        val sink: (DiagEvent, Int, Int) -> Unit = { event, value, detail ->
            events.add(Triple(event, value, detail))
        }

        assertEquals(
            UserDataSnapshot(null, emptyList(), emptyList(), 0),
            UserDataManager.clearLearning(root, "es", nowEpochDay = now, onDiag = sink),
        )
        assertEquals(
            listOf(Triple(DiagEvent.USER_DATA_SAVE_FAILED, UserDataManager.DIAG_VALUE_LEARNING_CLEAR, 2)),
            events,
        )
    }

    @Test
    fun deleteSaveFailuresEmitUserDataDeleteFailedWithDeleteOpIds() {
        val lexiconRoot = temp.newFolder("lexicon-delete")
        assertTrue(UserLexiconStore.save(lexiconRoot, "es", listOf("Xkopr")))
        blockingTemp(lexiconRoot, "es", UserLexiconStore.FILE_NAME)
        val lexiconEvents = ArrayList<Triple<DiagEvent, Int, Int>>()
        val lexiconSink: (DiagEvent, Int, Int) -> Unit = { event, value, detail ->
            lexiconEvents.add(Triple(event, value, detail))
        }
        assertEquals(
            UserDataSnapshot(null, emptyList(), emptyList(), 0),
            UserDataManager.deleteLexiconWord(lexiconRoot, "es", "Xkopr", nowEpochDay = now, onDiag = lexiconSink),
        )
        assertEquals(
            listOf(Triple(DiagEvent.USER_DATA_DELETE_FAILED, UserDataManager.DIAG_VALUE_LEXICON_DELETE, 1)),
            lexiconEvents,
        )

        val blocklistRoot = temp.newFolder("blocklist-delete")
        assertTrue(LearningStore.save(blocklistRoot, "es", listOf(entry("", "hola", "mundo", 2))))
        blockingTemp(blocklistRoot, "es", LearningBlocklistStore.FILE_NAME)
        val blocklistEvents = ArrayList<Triple<DiagEvent, Int, Int>>()
        val blocklistSink: (DiagEvent, Int, Int) -> Unit = { event, value, detail ->
            blocklistEvents.add(Triple(event, value, detail))
        }
        assertEquals(
            UserDataSnapshot(null, emptyList(), emptyList(), 0),
            UserDataManager.deleteLearningWord(blocklistRoot, "es", "hola", nowEpochDay = now, onDiag = blocklistSink),
        )
        assertEquals(
            listOf(Triple(DiagEvent.USER_DATA_DELETE_FAILED, UserDataManager.DIAG_VALUE_LEARNING_DELETE, 1)),
            blocklistEvents,
        )

        val learningRoot = temp.newFolder("learning-delete")
        assertTrue(LearningStore.save(learningRoot, "es", listOf(entry("", "hola", "mundo", 2))))
        blockingTemp(learningRoot, "es", LearningStore.FILE_NAME)
        val learningEvents = ArrayList<Triple<DiagEvent, Int, Int>>()
        val learningSink: (DiagEvent, Int, Int) -> Unit = { event, value, detail ->
            learningEvents.add(Triple(event, value, detail))
        }
        assertEquals(
            UserDataSnapshot(null, emptyList(), emptyList(), 0),
            UserDataManager.deleteLearningWord(learningRoot, "es", "hola", nowEpochDay = now, onDiag = learningSink),
        )
        assertEquals(
            listOf(Triple(DiagEvent.USER_DATA_DELETE_FAILED, UserDataManager.DIAG_VALUE_LEARNING_DELETE, 2)),
            learningEvents,
        )
    }

    @Test
    fun throwingDiagnosticCallbackNeverChangesReturnValues() {
        val notADirectory = temp.newFile("files-diag")
        val throwing: (DiagEvent, Int, Int) -> Unit = { _, _, _ ->
            throw IllegalStateException("diag boom")
        }
        assertEquals(
            UserDataSnapshot(null, emptyList(), emptyList(), 0),
            UserDataManager.clearLexicon(notADirectory, "es", onDiag = throwing),
        )
        assertEquals("es", UserDataManager.load(temp.root, "es", onDiag = throwing).packId)
    }
}
