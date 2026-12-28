package primigenum.blood.keyboard

// Pure-JVM coordinator for learning persistence (no Android imports). Main-thread
// state (entries, blocked words, active pack, dirty flag) is only mutated on the
// caller thread; flush/reload capture immutable snapshots and run file I/O on an
// ordered background executor, posting outcomes back to main. A generation bumped by
// external clears/imports discards queued saves of the old state so they cannot
// resurrect wiped rows, while pack switches keep the generation so a pending save of
// the previous pack still completes for that pack.

import java.io.File
import java.util.concurrent.Executor

class LearningPersistence(
    private val filesDir: File,
    private val executor: Executor,
    private val postToMain: (Runnable) -> Unit,
    private val nowEpochDay: () -> Long = { LearningStore.currentEpochDay() },
    private val onDiag: (DiagEvent, Int, Int) -> Unit = { _, _, _ -> },
    private val saveStore: (File, String, List<LearningEntry>, Long) -> Boolean =
        { dir, pack, entries, day -> LearningStore.save(dir, pack, entries, day) },
    private val loadStore: (File, String, Long, Set<String>) -> List<LearningEntry> =
        { dir, pack, day, blocked -> LearningStore.load(dir, pack, day, blocked) },
    private val loadBlocklist: (File, String) -> List<String> =
        { dir, pack -> LearningBlocklistStore.load(dir, pack) },
    private val fileExists: (File, String) -> Boolean =
        { dir, pack -> LearningStore.fileFor(dir, pack)?.isFile == true },
) {
    var entries: List<LearningEntry> = emptyList()
        private set
    var blocked: Set<String> = emptySet()
        private set
    var activePackId: String? = null
        private set
    var dirty: Boolean = false
        private set

    private class LoadedState(
        val epoch: Long,
        val blocked: Set<String>,
        val entries: List<LearningEntry>,
        val exists: Boolean,
    )

    // Main-owned counter of state changes: a worker save clears dirty only when no
    // edit happened since its snapshot, and a reload never overwrites newer edits.
    private var stateVersion = 0L
    private var reloadToken = 0L
    // Gate epoch of the state currently held in main. A save or reload captured
    // against a different gate epoch is stale: settings changed the learning files
    // in between, so the old rows must not overwrite them.
    private var stateGateEpoch = LearningFileGate.currentEpoch()
    // Bumped on external clear/import so queued saves of the old state skip; read by
    // worker tasks without the main thread.
    @Volatile private var generation = 0L
    @Volatile private var closed = false

    // Main-thread state updates (learning updates and undo penalties).
    fun replaceEntries(updated: List<LearningEntry>) {
        if (updated == entries) return
        entries = updated
        stateVersion++
    }

    fun markDirty() {
        dirty = true
        stateVersion++
    }

    // Captures the current immutable snapshot and enqueues its save on the ordered
    // executor. Snapshots are captured on main in call order and tasks run FIFO on the
    // single-thread executor, so an older save can never overwrite a newer one.
    fun flush(activePackId: String?) {
        if (closed) return
        flushInternal(activePackId)
    }

    private fun flushInternal(activePackId: String?) {
        if (!dirty) return
        val pack = activePackId ?: return
        if (pack != this.activePackId) return
        val snapshot = entries
        val version = stateVersion
        val gen = generation
        val gateEpoch = stateGateEpoch
        val day = try {
            nowEpochDay()
        } catch (_: Throwable) {
            0L
        }
        val task = Runnable {
            // Writes happen under the gate lock and only while the gate epoch still
            // matches the state that produced the snapshot; otherwise the snapshot is
            // stale (settings mutated the files) and is dropped without clearing dirty.
            val outcome = try {
                LearningFileGate.withLock {
                    if (generation != gen || LearningFileGate.currentEpoch() != gateEpoch) {
                        null
                    } else {
                        saveStore(filesDir, pack, snapshot, day)
                    }
                }
            } catch (_: Throwable) {
                false
            }
            if (outcome == null || closed) return@Runnable
            postToMain {
                if (closed || generation != gen) return@postToMain
                if (outcome) {
                    if (stateVersion == version && activePackId == pack &&
                        LearningFileGate.currentEpoch() == gateEpoch
                    ) {
                        dirty = false
                    }
                } else {
                    onDiag(DiagEvent.LEARNING_FLUSH_FAILED, 0, 0)
                }
            }
        }
        try {
            executor.execute(task)
        } catch (_: Throwable) {
            // Executor rejected (shutdown): dirty stays for a later attempt.
        }
    }

    // Reads blocklist + learning on the ordered executor (after any pending save of the
    // same pack queued earlier) and applies the result on main if the pack, generation
    // and reload token are still current. A dirty state or newer edits are preserved
    // instead of overwritten so unsaved rows are never dropped by a stale read.
    fun reload(packId: String, onLoaded: () -> Unit = {}) {
        if (closed) return
        activePackId = packId
        val token = ++reloadToken
        val gen = generation
        val version = stateVersion
        val day = try {
            nowEpochDay()
        } catch (_: Throwable) {
            0L
        }
        val task = Runnable {
            if (closed || generation != gen) return@Runnable
            val loaded = try {
                LearningFileGate.withLock {
                    if (closed || generation != gen) return@withLock null
                    val epoch = LearningFileGate.currentEpoch()
                    val loadedBlocked = try {
                        loadBlocklist(filesDir, packId).toSet()
                    } catch (_: Throwable) {
                        emptySet()
                    }
                    val loadedEntries = try {
                        loadStore(filesDir, packId, day, loadedBlocked)
                    } catch (_: Throwable) {
                        emptyList()
                    }
                    val exists = try {
                        fileExists(filesDir, packId)
                    } catch (_: Throwable) {
                        false
                    }
                    LoadedState(epoch, loadedBlocked, loadedEntries, exists)
                }
            } catch (_: Throwable) {
                null
            } ?: return@Runnable
            if (closed) return@Runnable
            postToMain {
                if (closed || generation != gen || token != reloadToken ||
                    activePackId != packId
                ) {
                    return@postToMain
                }
                if (LearningFileGate.currentEpoch() != loaded.epoch) return@postToMain
                if (stateVersion == version && !dirty) {
                    entries = loaded.entries
                    blocked = loaded.blocked
                    stateGateEpoch = loaded.epoch
                    stateVersion++
                    if (loaded.exists) {
                        dirty = true
                        flushInternal(packId)
                    }
                }
                onLoaded()
            }
        }
        try {
            executor.execute(task)
        } catch (_: Throwable) {
            // Executor rejected (shutdown): keep current state.
        }
    }

    // External clear/import invalidated the files: queued saves and pending reloads of
    // the old state are discarded and main state clears until the next reload.
    fun invalidateForExternalChange() {
        generation++
        reloadToken++
        stateVersion++
        entries = emptyList()
        blocked = emptySet()
        dirty = false
        stateGateEpoch = LearningFileGate.currentEpoch()
    }

    // Pack switch: a pending save of the previous pack must still complete for that
    // pack (generation is not bumped), but old state and pending reloads are dropped.
    fun resetForPackChange() {
        reloadToken++
        stateVersion++
        entries = emptyList()
        blocked = emptySet()
        activePackId = null
        dirty = false
        stateGateEpoch = LearningFileGate.currentEpoch()
    }

    // Rejects new work while letting already queued saves finish; queued worker tasks
    // still write their snapshot and skip posting state back after close.
    fun close() {
        closed = true
        reloadToken++
    }
}
