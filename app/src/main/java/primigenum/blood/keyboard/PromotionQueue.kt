package primigenum.blood.keyboard

import java.util.concurrent.ExecutorService
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

// Runs boundary promotion confirmations on a dedicated single background thread
// ("promotion-worker") so the caller (main/UI) thread never waits on the bounded
// isKnown query or on atomic fsync writes, and promotion I/O never delays prediction
// requests on the engine thread. Confirmations run in submission order.
class PromotionQueue(
    private val postToMain: (Runnable) -> Unit = { it.run() },
    private val onDiag: (DiagEvent, Int, Int) -> Unit = { _, _, _ -> },
    private val executor: ExecutorService = defaultExecutor(),
) {
    /**
     * Captures one boundary confirmation and returns immediately. Returns false
     * without scheduling work when learning was disabled at the boundary or the
     * worker no longer accepts tasks. [queryKnown] and [confirm] run on the worker
     * thread; diagnostics and [onLexiconChanged] are posted through [postToMain].
     */
    fun enqueueIfEnabled(
        learningEnabled: Boolean,
        packId: String,
        word: String,
        todayEpochDay: Long,
        queryKnown: (String) -> Boolean,
        confirm: (
            packId: String,
            word: String,
            todayEpochDay: Long,
            knownInPack: Boolean,
            onDiag: (DiagEvent, Int, Int) -> Unit,
        ) -> PromotionConfirmResult,
        onLexiconChanged: (packId: String, result: PromotionConfirmResult) -> Unit,
    ): Boolean {
        if (!learningEnabled) return false
        val task = Runnable {
            try {
                val knownInPack = queryKnown(word)
                val result = confirm(packId, word, todayEpochDay, knownInPack) { event, value, detail ->
                    postToMain { onDiag(event, value, detail) }
                }
                if (result.lexiconChanged) {
                    postToMain { onLexiconChanged(packId, result) }
                }
            } catch (_: Throwable) {
                postToMain { onDiag(DiagEvent.LEARNING_FLUSH_FAILED, 0, 0) }
            }
        }
        return try {
            executor.execute(task)
            true
        } catch (_: Throwable) {
            // Shut down: drop the confirmation quietly like other post-destroy tasks.
            false
        }
    }

    /** Stops accepting work; already queued confirmations still finish persisting. */
    fun shutdown() {
        try {
            executor.shutdown()
        } catch (_: Throwable) {
            // Already shut down.
        }
    }

    companion object {
        private fun defaultExecutor(): ExecutorService =
            ThreadPoolExecutor(
                1,
                1,
                0L,
                TimeUnit.MILLISECONDS,
                LinkedBlockingQueue(),
            ) { runnable ->
                Thread(runnable, "promotion-worker").apply { isDaemon = true }
            }
    }
}
