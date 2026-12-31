package primigenum.blood.keyboard

// Pure-JVM gate and incremental applier for engine personalization. A full replay
// (clear both personal layers and reload the user lexicon plus learning rows) is
// expensive and runs only when the applied snapshot changes: engine instance, active
// pack, day (weights decay), lexicon/learning generation (external edits) or learned
// row count. Promotions, manual adds and per-key learning are forwarded incrementally
// so typing never rebuilds the layers; rejected incremental calls and failed replays
// leave the snapshot stale so the next field retries with a full replay.
class PersonalizationSync(
    private val nowEpochDay: () -> Long = { LearningStore.currentEpochDay() },
) {
    interface Engine {
        val ready: Boolean

        fun replayPersonal(
            words: List<String>,
            entries: List<LearningEntry>,
            onDone: (Boolean) -> Unit = {},
        )

        fun userAdd(word: String, onDone: (AddWordResult) -> Unit = {})

        fun learn(
            prev2: String,
            prev1: String,
            next: String,
            delta: Int = 1,
            onDone: (Boolean) -> Unit = {},
        )
    }

    private data class Snapshot(
        val engine: Engine,
        val packId: String,
        val day: Long,
        val lexiconVersion: Long,
        val learningVersion: Long,
        val learnedCount: Int,
    )

    private class Pending(val token: Long, val snapshot: Snapshot)

    private var bound: Engine? = null
    private var lexiconVersion = 0L
    private var learningVersion = 0L
    private var applied: Snapshot? = null
    private var pending: Pending? = null
    private var nextToken = 0L

    // Counters for callers/tests: full replays started/applied/failed, skipped field
    // applies and incremental engine updates applied without a replay.
    var fullReplays = 0
        private set
    var appliedReplays = 0
        private set
    var failedReplays = 0
        private set
    var skippedReplays = 0
        private set
    var incrementalWords = 0
        private set
    var incrementalNoops = 0
        private set
    var incrementalRejected = 0
        private set
    var incrementalLearns = 0
        private set

    // A new engine instance (pack change or restart) cannot reuse the previous layer
    // state, so binding invalidates everything and the next apply replays.
    fun bind(engine: Engine?) {
        if (bound === engine) return
        bound = engine
        applied = null
        pending = null
        lexiconVersion++
        learningVersion++
    }

    // External edits (settings import/delete/clear/blocklist) rewrote the user files.
    fun invalidateExternal() {
        lexiconVersion++
        learningVersion++
    }

    fun invalidateLexicon() {
        lexiconVersion++
    }

    fun invalidateLearning() {
        learningVersion++
    }

    // Starts a full replay only when the current snapshot differs from the last
    // applied one. Loading words/learning happens inside so an unchanged field costs
    // no file read or engine work; onDone always runs after a current replay finishes.
    fun apply(
        packId: String,
        loadWords: (String) -> List<String>,
        reloadLearning: (String, () -> Unit) -> Unit,
        replayEntries: () -> List<LearningEntry>,
        learnedCount: () -> Int,
        isCurrent: () -> Boolean,
        onCacheInvalidated: () -> Unit = {},
        onDone: () -> Unit = {},
    ): Boolean {
        val engine = bound ?: return false
        if (!engine.ready) return false
        val snapshot = snapshot(engine, packId, learnedCount())
        if (pending?.let { sameKey(it.snapshot, snapshot) } == true || applied == snapshot) {
            skippedReplays++
            return false
        }
        val token = ++nextToken
        pending = Pending(token, snapshot)
        fullReplays++
        val words = loadWords(packId)
        reloadLearning(packId) {
            if (engine !== bound || !isCurrent()) {
                abort(token)
                return@reloadLearning
            }
            onCacheInvalidated()
            engine.replayPersonal(words, replayEntries()) { ok ->
                if (engine !== bound || !isCurrent()) {
                    abort(token)
                    return@replayPersonal
                }
                if (pending?.token == token) pending = null
                if (!ok) {
                    failedReplays++
                    onDone()
                    return@replayPersonal
                }
                val finished = snapshot(engine, packId, learnedCount())
                // Only mark applied when the replayed state is still current; a change
                // during the async replay leaves the snapshot stale for the next field.
                if (sameKey(snapshot, finished)) {
                    applied = finished
                    appliedReplays++
                }
                onDone()
            }
        }
        return true
    }

    // Applies one new lexicon word (manual add or promotion without eviction) without
    // rebuilding the personal layers; BloodEngine.userAdd clears the engine cache.
    // A no-op means the engine already knows the word, so the lexicon snapshot stays
    // current; a rejection marks it stale so the next field retries with a full replay.
    fun addWord(packId: String, word: String, onDone: (AddWordResult) -> Unit = {}) {
        val engine = bound
        if (engine == null) {
            onDone(AddWordResult.REJECTED)
            return
        }
        if (!engine.ready) {
            invalidateLexicon()
            onDone(AddWordResult.REJECTED)
            return
        }
        engine.userAdd(word) { result ->
            if (engine !== bound) {
                onDone(result)
                return@userAdd
            }
            val last = applied
            val wasCurrent = last != null && last.engine === engine &&
                last.packId == packId && last.lexiconVersion == lexiconVersion
            when (result) {
                AddWordResult.ADDED -> {
                    lexiconVersion++
                    incrementalWords++
                    if (wasCurrent) {
                        applied = last.copy(lexiconVersion = lexiconVersion)
                    }
                }
                AddWordResult.NOOP -> {
                    incrementalNoops++
                }
                AddWordResult.REJECTED -> {
                    incrementalRejected++
                    invalidateLexicon()
                }
            }
            onDone(result)
        }
    }

    // Forwards one learning increment to the engine and keeps the applied row count in
    // step so the next field does not replay; a rejected increment marks it stale.
    fun learn(prev2: String, prev1: String, next: String, delta: Int, learnedCount: () -> Int) {
        val engine = bound ?: return
        if (!engine.ready) {
            invalidateLearning()
            return
        }
        engine.learn(prev2, prev1, next, delta) { ok ->
            if (engine !== bound) return@learn
            if (!ok) {
                invalidateLearning()
                return@learn
            }
            incrementalLearns++
            val last = applied
            if (last != null && last.engine === engine &&
                last.learningVersion == learningVersion &&
                last.lexiconVersion == lexiconVersion
            ) {
                applied = last.copy(learnedCount = learnedCount())
            }
        }
    }

    private fun snapshot(engine: Engine, packId: String, learnedCount: Int): Snapshot =
        Snapshot(engine, packId, nowEpochDay(), lexiconVersion, learningVersion, learnedCount)

    private fun sameKey(a: Snapshot, b: Snapshot): Boolean =
        a.engine === b.engine && a.packId == b.packId && a.day == b.day &&
            a.lexiconVersion == b.lexiconVersion && a.learningVersion == b.learningVersion

    private fun abort(token: Long) {
        if (pending?.token == token) pending = null
    }
}
