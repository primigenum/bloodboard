package primigenum.blood.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PersonalizationSyncTest {

    private class FakeEngine(override var ready: Boolean = true) : PersonalizationSync.Engine {
        val replayCalls = mutableListOf<Pair<List<String>, List<LearningEntry>>>()
        val addedWords = mutableListOf<String>()
        val learnedRows = mutableListOf<String>()
        var replayResult = true
        var userAddResult = true
        var learnResult = true
        var deferReplay = false
        private var pendingReplay: ((Boolean) -> Unit)? = null

        override fun replayPersonal(
            words: List<String>,
            entries: List<LearningEntry>,
            onDone: (Boolean) -> Unit,
        ) {
            replayCalls.add(words to entries)
            if (deferReplay) {
                pendingReplay = onDone
            } else {
                onDone(replayResult)
            }
        }

        override fun userAdd(word: String, onDone: (Boolean) -> Unit) {
            addedWords.add(word)
            onDone(userAddResult)
        }

        override fun learn(
            prev2: String,
            prev1: String,
            next: String,
            delta: Int,
            onDone: (Boolean) -> Unit,
        ) {
            learnedRows.add("$prev2|$prev1|$next|$delta")
            onDone(learnResult)
        }

        fun complete(ok: Boolean) {
            val callback = pendingReplay
            pendingReplay = null
            callback?.invoke(ok)
        }
    }

    private class Harness {
        var day = 100L
        val sync = PersonalizationSync(nowEpochDay = { day })
        val engine = FakeEngine()
        var entries = listOf(LearningEntry("", "hola", "mundo", 250, day))
        var learnedCount = entries.size
        var words = listOf("hola")
        var loadWordsCalls = 0
        var reloadCalls = 0
        var cacheInvalidations = 0
        var doneCalls = 0
        var current = true

        init {
            sync.bind(engine)
        }

        fun apply(): Boolean = sync.apply(
            packId = "es",
            loadWords = {
                loadWordsCalls++
                words
            },
            reloadLearning = { _, onLoaded ->
                reloadCalls++
                onLoaded()
            },
            replayEntries = { entries },
            learnedCount = { learnedCount },
            isCurrent = { current },
            onCacheInvalidated = { cacheInvalidations++ },
            onDone = { doneCalls++ },
        )
    }

    @Test
    fun repeatedFieldApplyReplaysOnceAndSkipsUnchangedFields() {
        val h = Harness()
        assertTrue(h.apply())
        assertEquals(1, h.engine.replayCalls.size)
        assertEquals(listOf("hola"), h.engine.replayCalls[0].first)
        assertEquals(h.entries, h.engine.replayCalls[0].second)
        assertEquals(1, h.loadWordsCalls)
        assertEquals(1, h.reloadCalls)
        assertEquals(1, h.cacheInvalidations)
        assertEquals(1, h.doneCalls)
        assertEquals(1, h.sync.fullReplays)
        assertEquals(1, h.sync.appliedReplays)

        assertFalse(h.apply())
        assertEquals(1, h.engine.replayCalls.size)
        assertEquals(1, h.loadWordsCalls)
        assertEquals(1, h.reloadCalls)
        assertEquals(1, h.cacheInvalidations)
        assertEquals(1, h.doneCalls)
        assertEquals(1, h.sync.fullReplays)
        assertEquals(1, h.sync.appliedReplays)
        assertEquals(1, h.sync.skippedReplays)
    }

    @Test
    fun promotionAddsWordWithoutFullReplay() {
        val h = Harness()
        assertTrue(h.apply())
        h.sync.addWord("es", "nueva")
        assertEquals(listOf("nueva"), h.engine.addedWords)
        assertEquals(1, h.engine.replayCalls.size)
        assertEquals(1, h.sync.incrementalWords)

        assertFalse(h.apply())
        assertEquals(1, h.engine.replayCalls.size)
        assertEquals(1, h.loadWordsCalls)
        assertEquals(1, h.reloadCalls)
        assertEquals(1, h.sync.fullReplays)
    }

    @Test
    fun rejectedIncrementalAddForcesNextFieldReplay() {
        val h = Harness()
        assertTrue(h.apply())
        h.engine.userAddResult = false
        h.sync.addWord("es", "nueva")
        assertEquals(0, h.sync.incrementalWords)
        assertTrue(h.apply())
        assertEquals(2, h.engine.replayCalls.size)
        assertEquals(2, h.loadWordsCalls)
        assertEquals(2, h.sync.fullReplays)
    }

    @Test
    fun externalLexiconChangeForcesFullReplay() {
        val h = Harness()
        assertTrue(h.apply())
        h.words = listOf("hola", "importada")
        h.entries = listOf(
            LearningEntry("", "hola", "mundo", 250, h.day),
            LearningEntry("", "hola", "casa", 4, h.day),
        )
        h.learnedCount = h.entries.size
        h.sync.invalidateExternal()
        assertTrue(h.apply())
        assertEquals(2, h.engine.replayCalls.size)
        assertEquals(listOf("hola", "importada"), h.engine.replayCalls[1].first)
        assertEquals(h.entries, h.engine.replayCalls[1].second)
        assertEquals(2, h.sync.appliedReplays)
        assertFalse(h.apply())
    }

    @Test
    fun incrementalLearningTracksCountWithoutReplay() {
        val h = Harness()
        assertTrue(h.apply())
        h.entries = h.entries + LearningEntry("hola", "mundo", "casa", 7, h.day)
        h.learnedCount = h.entries.size
        h.sync.learn("hola", "mundo", "casa", 1) { h.learnedCount }
        assertEquals(listOf("hola|mundo|casa|1"), h.engine.learnedRows)
        assertEquals(1, h.sync.incrementalLearns)
        assertEquals(1, h.engine.replayCalls.size)

        assertFalse(h.apply())
        assertEquals(1, h.engine.replayCalls.size)
        assertEquals(1, h.sync.fullReplays)

        // A rejected engine increment (or an undo penalty) marks the state stale.
        h.engine.learnResult = false
        h.sync.learn("hola", "mundo", "casa", 4) { h.learnedCount }
        assertTrue(h.apply())
        assertEquals(2, h.engine.replayCalls.size)
        assertEquals(2, h.sync.fullReplays)
        assertFalse(h.apply())
    }

    @Test
    fun learnedCountChangeWithoutSyncForcesReplay() {
        val h = Harness()
        assertTrue(h.apply())
        h.learnedCount = 3
        assertTrue(h.apply())
        assertEquals(2, h.engine.replayCalls.size)
        assertEquals(2, h.sync.appliedReplays)
    }

    @Test
    fun failedReplayKeepsStateAndRetriesNextField() {
        val h = Harness()
        h.engine.replayResult = false
        assertTrue(h.apply())
        assertEquals(1, h.sync.fullReplays)
        assertEquals(0, h.sync.appliedReplays)
        assertEquals(1, h.sync.failedReplays)
        assertEquals(1, h.doneCalls)

        h.engine.replayResult = true
        assertTrue(h.apply())
        assertEquals(2, h.engine.replayCalls.size)
        assertEquals(2, h.sync.fullReplays)
        assertEquals(1, h.sync.appliedReplays)
        assertEquals(1, h.sync.failedReplays)

        assertFalse(h.apply())
        assertEquals(2, h.engine.replayCalls.size)
    }

    @Test
    fun engineRebindForcesFullReplay() {
        val h = Harness()
        assertTrue(h.apply())
        val second = FakeEngine()
        h.sync.bind(second)
        assertTrue(h.apply())
        assertEquals(1, h.engine.replayCalls.size)
        assertEquals(1, second.replayCalls.size)
        assertEquals(2, h.sync.appliedReplays)
        assertFalse(h.apply())
        assertEquals(1, second.replayCalls.size)
    }

    @Test
    fun pendingReplayIsNotDuplicated() {
        val h = Harness()
        h.engine.deferReplay = true
        assertTrue(h.apply())
        assertEquals(1, h.engine.replayCalls.size)
        assertEquals(0, h.sync.appliedReplays)

        assertFalse(h.apply())
        assertEquals(1, h.engine.replayCalls.size)
        assertEquals(1, h.sync.skippedReplays)

        h.engine.complete(true)
        assertEquals(1, h.sync.appliedReplays)
        assertEquals(0, h.sync.failedReplays)
        assertFalse(h.apply())
        assertEquals(1, h.engine.replayCalls.size)
    }

    @Test
    fun staleCompletionAfterInvalidationIsNotApplied() {
        val h = Harness()
        h.engine.deferReplay = true
        assertTrue(h.apply())
        h.sync.invalidateExternal()
        h.engine.complete(true)
        assertEquals(0, h.sync.appliedReplays)

        h.engine.deferReplay = false
        assertTrue(h.apply())
        assertEquals(2, h.engine.replayCalls.size)
        assertEquals(1, h.sync.appliedReplays)
        assertFalse(h.apply())
    }

    @Test
    fun abortedReplayRetriesNextField() {
        val h = Harness()
        h.current = false
        assertTrue(h.apply())
        assertEquals(0, h.engine.replayCalls.size)
        assertEquals(0, h.sync.appliedReplays)

        h.current = true
        assertTrue(h.apply())
        assertEquals(1, h.engine.replayCalls.size)
        assertEquals(1, h.sync.appliedReplays)
        assertFalse(h.apply())
    }

    @Test
    fun learningInvalidationForcesReplay() {
        val h = Harness()
        assertTrue(h.apply())
        h.sync.invalidateLearning()
        assertTrue(h.apply())
        assertEquals(2, h.engine.replayCalls.size)
        assertEquals(2, h.sync.appliedReplays)
        assertFalse(h.apply())
    }

    @Test
    fun dayChangeReplaysDecayedRows() {
        val h = Harness()
        assertTrue(h.apply())
        h.day = 100 + LearningStore.HALF_LIFE_DAYS
        h.entries = listOf(LearningEntry("", "hola", "mundo", 125, h.day))
        h.learnedCount = h.entries.size
        assertTrue(h.apply())
        assertEquals(2, h.engine.replayCalls.size)
        assertEquals(h.entries, h.engine.replayCalls[1].second)
        assertFalse(h.apply())
    }
}
