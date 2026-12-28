package primigenum.blood.keyboard

import java.util.concurrent.locks.ReentrantLock

// Process-wide gate for learning.tsv and learning_blocklist.txt. Learning file I/O
// takes this lock, and settings-side mutations run their whole load-modify-save
// transaction under it while bumping the external epoch. An IME save already in
// flight therefore finishes before the external write, and any queued IME save or
// reload captured against an older epoch is discarded instead of resurrecting rows.
// Pure JVM, no Android imports.
object LearningFileGate {
    private val lock = ReentrantLock()
    @Volatile private var externalEpoch = 0L

    fun currentEpoch(): Long = externalEpoch

    fun <T> withLock(block: () -> T): T {
        lock.lock()
        try {
            return block()
        } finally {
            lock.unlock()
        }
    }

    // Must be called while holding the lock, after an external write actually
    // changed the learning files. Read-only snapshots must not bump the epoch.
    fun markExternalChangeLocked() {
        externalEpoch++
    }
}
