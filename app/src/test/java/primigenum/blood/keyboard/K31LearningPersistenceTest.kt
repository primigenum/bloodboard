package primigenum.blood.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit

private class LearningManualExecutor : Executor {
    private val tasks = ArrayDeque<Runnable>()
    var rejected = false
        private set
    val pending: Int
        get() = tasks.size

    override fun execute(command: Runnable) {
        if (rejected) throw RejectedExecutionException("shutdown")
        tasks.addLast(command)
    }

    fun shutdown() {
        rejected = true
    }

    fun drain() {
        while (tasks.isNotEmpty()) tasks.removeFirst().run()
    }
}

private class MainQueue {
    private val tasks = ArrayDeque<Runnable>()
    val pending: Int
        get() = tasks.size

    fun enqueue(runnable: Runnable) {
        tasks.addLast(runnable)
    }

    fun drain() {
        while (tasks.isNotEmpty()) tasks.removeFirst().run()
    }
}

private class BlockingMainQueue {
    private val tasks = LinkedBlockingQueue<Runnable>()
    val pending: Int
        get() = tasks.size

    fun enqueue(runnable: Runnable) {
        tasks.add(runnable)
    }

    fun drain() {
        while (true) {
            val task = tasks.poll() ?: break
            task.run()
        }
    }

    fun drainUntil(timeoutMs: Long = 5_000, condition: () -> Boolean) {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000L
        while (!condition()) {
            val remaining = deadline - System.nanoTime()
            if (remaining <= 0) break
            val task = tasks.poll(remaining, TimeUnit.NANOSECONDS) ?: break
            task.run()
        }
    }
}

private class SwitchableExecutor(private val manual: Executor) : Executor {
    @Volatile private var delegate: Executor? = null

    fun use(executor: Executor?) {
        delegate = executor
    }

    override fun execute(command: Runnable) {
        (delegate ?: manual).execute(command)
    }
}

class K31LearningPersistenceTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val today = 20_000L

    private fun entry(
        next: String,
        count: Int = 1,
        prev1: String = "hola",
        lastSeen: Long = today,
    ) = LearningEntry("", prev1, next, count, lastSeen)

    private fun learningFile(root: File, pack: String): File =
        LearningStore.fileFor(root, pack)!!

    private fun newPersistence(
        root: File = temp.root,
        executor: LearningManualExecutor,
        mainQueue: MainQueue,
        onDiag: (DiagEvent, Int, Int) -> Unit = { _, _, _ -> },
        saveStore: (File, String, List<LearningEntry>, Long) -> Boolean = { dir, pack, entries, day ->
            LearningStore.save(dir, pack, entries, day)
        },
    ) = LearningPersistence(
        filesDir = root,
        executor = executor,
        postToMain = { mainQueue.enqueue(it) },
        nowEpochDay = { today },
        onDiag = onDiag,
        saveStore = saveStore,
    )

    private fun pump(executor: LearningManualExecutor, mainQueue: MainQueue) {
        var guard = 0
        while ((executor.pending > 0 || mainQueue.pending > 0) && guard++ < 20) {
            if (executor.pending > 0) executor.drain()
            if (mainQueue.pending > 0) mainQueue.drain()
        }
        assertTrue("pending work did not settle", executor.pending == 0 && mainQueue.pending == 0)
    }

    private fun loadPack(
        helper: LearningPersistence,
        executor: LearningManualExecutor,
        mainQueue: MainQueue,
        pack: String,
    ) {
        helper.reload(pack)
        pump(executor, mainQueue)
    }

    @Test
    fun flushDoesNotTouchDiskUntilExecutorDrains() {
        val executor = LearningManualExecutor()
        val mainQueue = MainQueue()
        val helper = newPersistence(executor = executor, mainQueue = mainQueue)
        loadPack(helper, executor, mainQueue, "es")

        val rows = listOf(entry("mundo", count = 2))
        helper.replaceEntries(rows)
        helper.markDirty()
        helper.flush("es")

        val file = learningFile(temp.root, "es")
        assertFalse(file.exists())
        assertEquals(1, executor.pending)
        assertEquals(0, mainQueue.pending)
        assertTrue(helper.dirty)

        executor.drain()
        assertTrue(file.isFile)
        assertEquals("blood-learning-v2\n\thola\tmundo\t2\t$today\n", file.readText())
        assertTrue(helper.dirty)

        mainQueue.drain()
        assertFalse(helper.dirty)
    }

    @Test
    fun successiveFlushesKeepLastSnapshotInOrder() {
        val executor = LearningManualExecutor()
        val mainQueue = MainQueue()
        val helper = newPersistence(executor = executor, mainQueue = mainQueue)
        loadPack(helper, executor, mainQueue, "es")

        helper.replaceEntries(listOf(entry("uno")))
        helper.markDirty()
        helper.flush("es")
        helper.replaceEntries(listOf(entry("dos")))
        helper.markDirty()
        helper.flush("es")
        assertEquals(2, executor.pending)

        executor.drain()
        val text = learningFile(temp.root, "es").readText()
        assertEquals("blood-learning-v2\n\thola\tdos\t1\t$today\n", text)
        assertFalse(text.contains("\tuno\t"))
        mainQueue.drain()
        assertFalse(helper.dirty)
    }

    @Test
    fun reloadWaitsForPendingSaveOfSamePackOnOrderedExecutor() {
        val executor = LearningManualExecutor()
        val mainQueue = MainQueue()
        val helper = newPersistence(executor = executor, mainQueue = mainQueue)
        loadPack(helper, executor, mainQueue, "es")

        val rows = listOf(entry("mundo", count = 3))
        helper.replaceEntries(rows)
        helper.markDirty()
        helper.flush("es")
        var reloaded = false
        helper.reload("es") { reloaded = true }
        assertEquals(2, executor.pending)

        executor.drain()
        assertFalse(reloaded)
        assertEquals(rows, LearningStore.load(temp.root, "es", today))

        mainQueue.drain()
        assertTrue(reloaded)
        assertEquals(rows, helper.entries)
        assertTrue(helper.dirty)
        assertEquals(1, executor.pending)
        pump(executor, mainQueue)
        assertFalse(helper.dirty)
        assertEquals("blood-learning-v2\n\thola\tmundo\t3\t$today\n", learningFile(temp.root, "es").readText())
    }

    @Test
    fun externalClearInvalidatesQueuedSaveAndDoesNotResurrectRows() {
        val root = temp.newFolder("external-clear")
        assertTrue(LearningStore.save(root, "es", listOf(entry("viejo", count = 2)), today))
        val executor = LearningManualExecutor()
        val mainQueue = MainQueue()
        val helper = newPersistence(root = root, executor = executor, mainQueue = mainQueue)
        loadPack(helper, executor, mainQueue, "es")
        assertEquals(listOf(entry("viejo", count = 2)), helper.entries)

        helper.replaceEntries(listOf(entry("nuevo", count = 4)))
        helper.markDirty()
        helper.flush("es")
        assertEquals(1, executor.pending)
        assertTrue(LearningStore.save(root, "es", emptyList(), today))
        assertEquals("blood-learning-v2\n", learningFile(root, "es").readText())

        helper.invalidateForExternalChange()
        helper.reload("es")
        assertEquals(2, executor.pending)
        pump(executor, mainQueue)

        assertTrue(helper.entries.isEmpty())
        val text = learningFile(root, "es").readText()
        assertEquals("blood-learning-v2\n", text)
        assertFalse(text.contains("viejo"))
        assertFalse(text.contains("nuevo"))
    }

    @Test
    fun packChangeCompletesPendingSaveForOldPackAndDoesNotWriteItIntoNewPack() {
        val root = temp.newFolder("pack-change")
        val executor = LearningManualExecutor()
        val mainQueue = MainQueue()
        val helper = newPersistence(root = root, executor = executor, mainQueue = mainQueue)
        loadPack(helper, executor, mainQueue, "es")

        val rowsA = listOf(entry("mundo", count = 2))
        helper.replaceEntries(rowsA)
        helper.markDirty()
        helper.flush("es")
        helper.resetForPackChange()
        assertTrue(helper.entries.isEmpty())
        assertNull(helper.activePackId)
        helper.reload("en")
        pump(executor, mainQueue)

        assertEquals("blood-learning-v2\n\thola\tmundo\t2\t$today\n", learningFile(root, "es").readText())
        assertFalse(learningFile(root, "en").exists())

        helper.reload("es")
        pump(executor, mainQueue)
        assertEquals(rowsA, helper.entries)
    }

    @Test
    fun saveFailureKeepsDirtyPostsDiagOnMainAndAllowsRetry() {
        val root = temp.newFolder("save-failure")
        val diags = ArrayList<DiagEvent>()
        var fail = true
        val executor = LearningManualExecutor()
        val mainQueue = MainQueue()
        val helper = newPersistence(
            root = root,
            executor = executor,
            mainQueue = mainQueue,
            onDiag = { event, _, _ -> diags.add(event) },
            saveStore = { dir, pack, entries, day ->
                if (fail) false else LearningStore.save(dir, pack, entries, day)
            },
        )
        loadPack(helper, executor, mainQueue, "es")

        helper.replaceEntries(listOf(entry("mundo")))
        helper.markDirty()
        helper.flush("es")
        executor.drain()
        assertTrue(diags.isEmpty())
        assertTrue(helper.dirty)
        assertFalse(learningFile(root, "es").exists())

        mainQueue.drain()
        assertEquals(listOf(DiagEvent.LEARNING_FLUSH_FAILED), diags)
        assertTrue(helper.dirty)

        fail = false
        helper.flush("es")
        pump(executor, mainQueue)
        assertFalse(helper.dirty)
        assertEquals("blood-learning-v2\n\thola\tmundo\t1\t$today\n", learningFile(root, "es").readText())
    }

    @Test
    fun flushOnShutdownExecutorDoesNotCrashOrLoseDirty() {
        val root = temp.newFolder("shutdown")
        val executor = LearningManualExecutor()
        val mainQueue = MainQueue()
        val helper = newPersistence(root = root, executor = executor, mainQueue = mainQueue)
        loadPack(helper, executor, mainQueue, "es")

        helper.replaceEntries(listOf(entry("mundo")))
        helper.markDirty()
        executor.shutdown()
        helper.flush("es")
        assertTrue(helper.dirty)
        assertEquals(0, executor.pending)
        assertFalse(learningFile(root, "es").exists())
    }

    @Test
    fun closeLetsQueuedSaveFinishAfterExecutorShutdown() {
        val root = temp.newFolder("close")
        val executor = LearningManualExecutor()
        val mainQueue = MainQueue()
        val helper = newPersistence(root = root, executor = executor, mainQueue = mainQueue)
        loadPack(helper, executor, mainQueue, "es")

        helper.replaceEntries(listOf(entry("final", count = 2)))
        helper.markDirty()
        helper.flush("es")
        helper.close()
        executor.shutdown()
        executor.drain()
        assertEquals("blood-learning-v2\n\thola\tfinal\t2\t$today\n", learningFile(root, "es").readText())
        assertEquals(0, mainQueue.pending)

        helper.flush("es")
        helper.reload("es")
        assertEquals(0, executor.pending)
    }

    @Test
    fun staleReloadForOldPackIsDiscardedAfterPackSwitch() {
        val root = temp.newFolder("stale-reload")
        val esRows = listOf(entry("viejo", count = 2))
        val enRows = listOf(entry("old", count = 5, prev1 = "the"))
        assertTrue(LearningStore.save(root, "es", esRows, today))
        assertTrue(LearningStore.save(root, "en", enRows, today))
        val executor = LearningManualExecutor()
        val mainQueue = MainQueue()
        val helper = newPersistence(root = root, executor = executor, mainQueue = mainQueue)

        helper.reload("es")
        helper.resetForPackChange()
        helper.reload("en")
        assertEquals(2, executor.pending)
        pump(executor, mainQueue)

        assertEquals(enRows, helper.entries)
        assertEquals("en", helper.activePackId)
        assertFalse(helper.entries.any { it.next == "viejo" })
    }

    @Test
    fun editsMadeWhileReloadLoadsAreNotOverwritten() {
        val root = temp.newFolder("edit-race")
        assertTrue(LearningStore.save(root, "es", listOf(entry("viejo", count = 2)), today))
        val executor = LearningManualExecutor()
        val mainQueue = MainQueue()
        val helper = newPersistence(root = root, executor = executor, mainQueue = mainQueue)
        loadPack(helper, executor, mainQueue, "es")

        var reloaded = false
        helper.reload("es") { reloaded = true }
        val edited = listOf(entry("nuevo", count = 3))
        helper.replaceEntries(edited)
        helper.markDirty()
        executor.drain()
        mainQueue.drain()

        assertTrue(reloaded)
        assertTrue(helper.dirty)
        assertEquals(edited, helper.entries)
    }

    @Test
    fun externalClearViaUserDataManagerWinsOverInflightSave() {
        val root = temp.newFolder("inflight-userdata-clear")
        val old = entry("viejo", count = 2)
        val nuevo = entry("nuevo", count = 4)
        assertTrue(LearningStore.save(root, "es", listOf(old), today))

        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val manual = LearningManualExecutor()
        val switchable = SwitchableExecutor(manual)
        val mainQueue = BlockingMainQueue()
        val helper = LearningPersistence(
            filesDir = root,
            executor = switchable,
            postToMain = { mainQueue.enqueue(it) },
            nowEpochDay = { today },
            saveStore = { dir, pack, entries, day ->
                if (entries.any { it.next == "nuevo" }) {
                    entered.countDown()
                    release.await(10, TimeUnit.SECONDS)
                }
                LearningStore.save(dir, pack, entries, day)
            },
        )
        fun pumpManual() {
            var guard = 0
            while ((manual.pending > 0 || mainQueue.pending > 0) && guard++ < 20) {
                if (manual.pending > 0) manual.drain()
                mainQueue.drain()
            }
            assertEquals(0, manual.pending)
            assertEquals(0, mainQueue.pending)
        }
        helper.reload("es")
        pumpManual()
        assertEquals(listOf(old), helper.entries)
        assertFalse(helper.dirty)

        val worker = Executors.newSingleThreadExecutor { r ->
            Thread(r, "test-learning-inflight").also { it.isDaemon = true }
        }
        try {
            switchable.use(worker)
            helper.replaceEntries(listOf(nuevo))
            helper.markDirty()
            helper.flush("es")
            assertTrue("save task never started", entered.await(5, TimeUnit.SECONDS))

            val clearDone = CountDownLatch(1)
            val clearThread = Thread {
                UserDataManager.clearLearning(root, "es", nowEpochDay = today)
                clearDone.countDown()
            }
            clearThread.start()
            release.countDown()
            assertTrue("external clear did not finish", clearDone.await(5, TimeUnit.SECONDS))
            clearThread.join(5_000)
            worker.submit {}.get(5, TimeUnit.SECONDS)
        } finally {
            release.countDown()
            worker.shutdownNow()
        }
        assertEquals("blood-learning-v2\n", learningFile(root, "es").readText())
    }

    @Test
    fun flushOfStateLoadedBeforeExternalClearDoesNotWriteStaleRows() {
        val root = temp.newFolder("stale-flush-clear")
        val old = entry("viejo", count = 2)
        assertTrue(LearningStore.save(root, "es", listOf(old), today))
        val executor = LearningManualExecutor()
        val mainQueue = MainQueue()
        val helper = newPersistence(root = root, executor = executor, mainQueue = mainQueue)
        loadPack(helper, executor, mainQueue, "es")
        assertEquals(listOf(old), helper.entries)
        assertFalse(helper.dirty)

        val epochBefore = LearningFileGate.currentEpoch()
        UserDataManager.clearLearning(root, "es", nowEpochDay = today)
        assertTrue(LearningFileGate.currentEpoch() > epochBefore)
        assertEquals("blood-learning-v2\n", learningFile(root, "es").readText())

        // Typing between the settings write and the broadcast must not resurrect rows.
        helper.replaceEntries(listOf(entry("nuevo", count = 4)))
        helper.markDirty()
        helper.flush("es")
        assertEquals(1, executor.pending)
        executor.drain()
        assertEquals("blood-learning-v2\n", learningFile(root, "es").readText())
        assertTrue(helper.dirty)
        mainQueue.drain()
        assertTrue(helper.dirty)
        assertEquals(0, executor.pending)
    }

    @Test
    fun staleFlushLoadedBeforeExternalImportDoesNotOverwriteImportedRows() {
        val root = temp.newFolder("stale-flush-import")
        val old = entry("viejo", count = 2)
        val imported = entry("importada", count = 5)
        assertTrue(LearningStore.save(root, "es", listOf(old), today))
        val executor = LearningManualExecutor()
        val mainQueue = MainQueue()
        val helper = newPersistence(root = root, executor = executor, mainQueue = mainQueue)
        loadPack(helper, executor, mainQueue, "es")

        // Simulates the settings import path: save rows under the gate and bump the epoch.
        val epochBefore = LearningFileGate.currentEpoch()
        LearningFileGate.withLock {
            assertTrue(LearningStore.save(root, "es", listOf(imported), today))
            LearningFileGate.markExternalChangeLocked()
        }
        assertTrue(LearningFileGate.currentEpoch() > epochBefore)
        val importedText = learningFile(root, "es").readText()
        assertTrue(importedText.contains("\timportada\t"))

        helper.replaceEntries(listOf(entry("nuevo", count = 3)))
        helper.markDirty()
        helper.flush("es")
        executor.drain()
        assertEquals(importedText, learningFile(root, "es").readText())
        assertTrue(helper.dirty)

        helper.invalidateForExternalChange()
        helper.reload("es")
        pump(executor, mainQueue)
        assertEquals(listOf(imported), helper.entries)
        assertEquals(importedText, learningFile(root, "es").readText())
        assertFalse(helper.dirty)
    }

    @Test
    fun staleFlushAfterExternalDeleteLearningWordDoesNotResurrectWord() {
        val root = temp.newFolder("stale-flush-delete-word")
        val old = entry("viejo", count = 2)
        val keep = entry("otra", count = 3)
        assertTrue(LearningStore.save(root, "es", listOf(old, keep), today))
        val executor = LearningManualExecutor()
        val mainQueue = MainQueue()
        val helper = newPersistence(root = root, executor = executor, mainQueue = mainQueue)
        loadPack(helper, executor, mainQueue, "es")
        assertEquals(2, helper.entries.size)

        val epochBefore = LearningFileGate.currentEpoch()
        UserDataManager.deleteLearningWord(root, "es", "viejo", nowEpochDay = today)
        assertTrue(LearningFileGate.currentEpoch() > epochBefore)
        val deletedText = learningFile(root, "es").readText()
        assertFalse(deletedText.contains("viejo"))
        assertTrue(deletedText.contains("\totra\t"))

        helper.replaceEntries(listOf(old))
        helper.markDirty()
        helper.flush("es")
        executor.drain()
        assertEquals(deletedText, learningFile(root, "es").readText())
        assertTrue(helper.dirty)

        helper.invalidateForExternalChange()
        helper.reload("es")
        pump(executor, mainQueue)
        assertEquals(listOf(keep), helper.entries)
        assertEquals(deletedText, learningFile(root, "es").readText())
        assertFalse(helper.dirty)
    }

    @Test
    fun reloadAfterInflightSaveAndExternalClearDoesNotResurrectRows() {
        val root = temp.newFolder("inflight-reload-clear")
        val old = entry("viejo", count = 2)
        val nuevo = entry("nuevo", count = 4)
        assertTrue(LearningStore.save(root, "es", listOf(old), today))
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val manual = LearningManualExecutor()
        val switchable = SwitchableExecutor(manual)
        val mainQueue = BlockingMainQueue()
        val helper = LearningPersistence(
            filesDir = root,
            executor = switchable,
            postToMain = { mainQueue.enqueue(it) },
            nowEpochDay = { today },
            saveStore = { dir, pack, entries, day ->
                if (entries.any { it.next == "nuevo" }) {
                    entered.countDown()
                    release.await(10, TimeUnit.SECONDS)
                }
                LearningStore.save(dir, pack, entries, day)
            },
        )
        fun pumpManual() {
            var guard = 0
            while ((manual.pending > 0 || mainQueue.pending > 0) && guard++ < 20) {
                if (manual.pending > 0) manual.drain()
                mainQueue.drain()
            }
            assertEquals(0, manual.pending)
            assertEquals(0, mainQueue.pending)
        }
        helper.reload("es")
        pumpManual()
        assertEquals(listOf(old), helper.entries)
        assertFalse(helper.dirty)

        val worker = Executors.newSingleThreadExecutor { r ->
            Thread(r, "test-learning-reload").also { it.isDaemon = true }
        }
        try {
            switchable.use(worker)
            helper.replaceEntries(listOf(nuevo))
            helper.markDirty()
            helper.flush("es")
            assertTrue("save task never started", entered.await(5, TimeUnit.SECONDS))

            val clearDone = CountDownLatch(1)
            val clearThread = Thread {
                UserDataManager.clearLearning(root, "es", nowEpochDay = today)
                clearDone.countDown()
            }
            clearThread.start()
            release.countDown()
            assertTrue("external clear did not finish", clearDone.await(5, TimeUnit.SECONDS))
            clearThread.join(5_000)
            worker.submit {}.get(5, TimeUnit.SECONDS)
            assertEquals("blood-learning-v2\n", learningFile(root, "es").readText())

            var reloaded = false
            helper.invalidateForExternalChange()
            helper.reload("es") { reloaded = true }
            mainQueue.drainUntil { reloaded }
            assertTrue("reload did not complete", reloaded)
            assertEquals(emptyList<LearningEntry>(), helper.entries)
            worker.submit {}.get(5, TimeUnit.SECONDS)
            mainQueue.drain()
            assertEquals(emptyList<LearningEntry>(), helper.entries)
        } finally {
            release.countDown()
            worker.shutdownNow()
        }
    }

    @Test
    fun reloadReadBeforeExternalChangeIsDiscarded() {
        val root = temp.newFolder("stale-reload-read")
        val old = entry("viejo", count = 2)
        assertTrue(LearningStore.save(root, "es", listOf(old), today))
        val executor = LearningManualExecutor()
        val mainQueue = MainQueue()
        val helper = newPersistence(root = root, executor = executor, mainQueue = mainQueue)

        var reloaded = false
        helper.reload("es") { reloaded = true }
        executor.drain()
        assertEquals(listOf(old), LearningStore.load(root, "es", today))

        UserDataManager.clearLearning(root, "es", nowEpochDay = today)
        assertEquals("blood-learning-v2\n", learningFile(root, "es").readText())
        mainQueue.drain()

        assertFalse(reloaded)
        assertTrue(helper.entries.isEmpty())
        assertEquals("blood-learning-v2\n", learningFile(root, "es").readText())
        assertEquals(0, executor.pending)
    }

    @Test
    fun gateSerializesExternalTransactionAfterHeldLockAndBumpsEpoch() {
        val root = temp.newFolder("gate-order")
        val held = CountDownLatch(1)
        val release = CountDownLatch(1)
        val writer = Thread {
            LearningFileGate.withLock {
                LearningStore.save(root, "es", listOf(entry("viejo", count = 2)), today)
                held.countDown()
                release.await(10, TimeUnit.SECONDS)
            }
        }
        writer.start()
        try {
            assertTrue(held.await(5, TimeUnit.SECONDS))
            val epochBefore = LearningFileGate.currentEpoch()
            val cleared = CountDownLatch(1)
            val clearer = Thread {
                UserDataManager.clearLearning(root, "es", nowEpochDay = today)
                cleared.countDown()
            }
            clearer.start()
            release.countDown()
            writer.join(5_000)
            assertTrue(cleared.await(5, TimeUnit.SECONDS))
            clearer.join(5_000)
            assertTrue(LearningFileGate.currentEpoch() > epochBefore)
            assertEquals("blood-learning-v2\n", learningFile(root, "es").readText())
        } finally {
            release.countDown()
            writer.join(5_000)
        }
    }

    @Test
    fun userDataLoadDoesNotBumpGateEpoch() {
        val root = temp.newFolder("gate-read")
        assertTrue(LearningStore.save(root, "es", listOf(entry("viejo")), today))
        val epochBefore = LearningFileGate.currentEpoch()
        val snapshot = UserDataManager.load(root, "es", nowEpochDay = today)
        assertEquals(1, snapshot.learningRows)
        assertEquals(epochBefore, LearningFileGate.currentEpoch())
    }
}
