package primigenum.blood.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class PromotionQueueTest {

    private fun workerExecutor(): ExecutorService =
        Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "promotion-worker-test").apply { isDaemon = true }
        }

    private fun result(lexiconChanged: Boolean): PromotionConfirmResult = PromotionConfirmResult(
        promoted = lexiconChanged,
        evicted = null,
        status = if (lexiconChanged) PromotionStatus.PROMOTED else PromotionStatus.TRACKED,
        lexiconChanged = lexiconChanged,
    )

    @Test
    fun enqueueReturnsBeforeWorkerCompletes() {
        val executor = workerExecutor()
        val posted = CopyOnWriteArrayList<Runnable>()
        val queue = PromotionQueue(
            postToMain = { posted.add(it) },
            onDiag = { _, _, _ -> },
            executor = executor,
        )
        val workerStarted = CountDownLatch(1)
        val releaseWorker = CountDownLatch(1)
        val callerReturned = CountDownLatch(1)
        val confirmed = CountDownLatch(1)
        val record = CopyOnWriteArrayList<String>()
        val caller = Thread {
            queue.enqueueIfEnabled(
                learningEnabled = true,
                packId = "es_es",
                word = "nueva",
                todayEpochDay = 100L,
                queryKnown = { word ->
                    record.add("query:${Thread.currentThread().name}:$word")
                    workerStarted.countDown()
                    releaseWorker.await(5, TimeUnit.SECONDS)
                    false
                },
                confirm = { packId, word, epochDay, known, _ ->
                    record.add("confirm:${Thread.currentThread().name}:$packId:$word:$epochDay:$known")
                    confirmed.countDown()
                    result(lexiconChanged = false)
                },
                onLexiconChanged = { _, _ -> },
            )
            callerReturned.countDown()
        }
        caller.isDaemon = true
        caller.start()
        assertTrue(workerStarted.await(3, TimeUnit.SECONDS))
        assertTrue(callerReturned.await(3, TimeUnit.SECONDS))
        assertEquals(1L, confirmed.count)
        releaseWorker.countDown()
        assertTrue(confirmed.await(3, TimeUnit.SECONDS))
        caller.join(3000L)
        assertFalse(caller.isAlive)
        assertEquals(
            listOf(
                "query:promotion-worker-test:nueva",
                "confirm:promotion-worker-test:es_es:nueva:100:false",
            ),
            record.toList(),
        )
        assertTrue(posted.isEmpty())
        queue.shutdown()
    }

    @Test
    fun confirmationsRunInSubmissionOrderAndOnlyChangedLexiconReturnsToMain() {
        val executor = workerExecutor()
        val posted = CopyOnWriteArrayList<Runnable>()
        val queue = PromotionQueue(
            postToMain = { posted.add(it) },
            onDiag = { _, _, _ -> },
            executor = executor,
        )
        val firstStarted = CountDownLatch(1)
        val releaseFirst = CountDownLatch(1)
        val confirmed = CountDownLatch(3)
        val calls = CopyOnWriteArrayList<String>()
        val changed = CopyOnWriteArrayList<String>()
        val specs = listOf(
            Triple("uno", 100L, false),
            Triple("dos", 101L, true),
            Triple("tres", 102L, false),
        )
        for ((word, epochDay, changedLexicon) in specs) {
            assertTrue(
                queue.enqueueIfEnabled(
                    learningEnabled = true,
                    packId = "es_es",
                    word = word,
                    todayEpochDay = epochDay,
                    queryKnown = { candidate ->
                        if (candidate == "uno") {
                            firstStarted.countDown()
                            assertTrue(releaseFirst.await(3, TimeUnit.SECONDS))
                        }
                        candidate == "dos"
                    },
                    confirm = { packId, confirmedWord, confirmedDay, known, _ ->
                        calls.add("$packId:$confirmedWord:$confirmedDay:$known")
                        confirmed.countDown()
                        result(lexiconChanged = changedLexicon)
                    },
                    onLexiconChanged = { packId, _ -> changed.add(packId) },
                )
            )
        }
        assertTrue(firstStarted.await(3, TimeUnit.SECONDS))
        assertEquals(3L, confirmed.count)
        assertTrue(posted.isEmpty())
        releaseFirst.countDown()
        assertTrue(confirmed.await(3, TimeUnit.SECONDS))
        assertEquals(
            listOf("es_es:uno:100:false", "es_es:dos:101:true", "es_es:tres:102:false"),
            calls.toList(),
        )
        // Only the confirmation that changed the lexicon asks main to replay personal data,
        // and it does so through postToMain instead of running on the worker thread.
        assertEquals(1, posted.size)
        assertTrue(changed.isEmpty())
        posted.removeAt(0).run()
        assertEquals(listOf("es_es"), changed.toList())
        queue.shutdown()
    }

    @Test
    fun disabledLearningDoesNotEnqueueOrQueryKnown() {
        val executor = workerExecutor()
        val posted = CopyOnWriteArrayList<Runnable>()
        val queue = PromotionQueue(
            postToMain = { posted.add(it) },
            onDiag = { _, _, _ -> },
            executor = executor,
        )
        val touched = CopyOnWriteArrayList<String>()
        val enqueued = queue.enqueueIfEnabled(
            learningEnabled = false,
            packId = "es_es",
            word = "nueva",
            todayEpochDay = 100L,
            queryKnown = { word ->
                touched.add("query:$word")
                false
            },
            confirm = { _, word, _, _, _ ->
                touched.add("confirm:$word")
                result(lexiconChanged = true)
            },
            onLexiconChanged = { packId, _ -> touched.add("changed:$packId") },
        )
        assertFalse(enqueued)
        // A sentinel on the same single-thread executor proves nothing was queued ahead.
        val sentinel = CountDownLatch(1)
        executor.execute { sentinel.countDown() }
        assertTrue(sentinel.await(3, TimeUnit.SECONDS))
        assertTrue(touched.isEmpty())
        assertTrue(posted.isEmpty())
        queue.shutdown()
    }

    @Test
    fun workerFailureReportsDiagnosticOnMainWithoutLexiconChange() {
        val executor = workerExecutor()
        val posted = CopyOnWriteArrayList<Runnable>()
        val diags = CopyOnWriteArrayList<String>()
        val changed = CopyOnWriteArrayList<String>()
        val queue = PromotionQueue(
            postToMain = { posted.add(it) },
            onDiag = { event, value, detail -> diags.add("$event:$value:$detail") },
            executor = executor,
        )
        assertTrue(
            queue.enqueueIfEnabled(
                learningEnabled = true,
                packId = "es_es",
                word = "nueva",
                todayEpochDay = 100L,
                queryKnown = { false },
                confirm = { _, _, _, _, _ -> throw RuntimeException("disk full") },
                onLexiconChanged = { packId, _ -> changed.add(packId) },
            )
        )
        val sentinel = CountDownLatch(1)
        executor.execute { sentinel.countDown() }
        assertTrue(sentinel.await(3, TimeUnit.SECONDS))
        assertTrue(diags.isEmpty())
        assertEquals(1, posted.size)
        posted.removeAt(0).run()
        assertEquals(listOf("LEARNING_FLUSH_FAILED:0:0"), diags.toList())
        assertTrue(changed.isEmpty())
        queue.shutdown()
    }
}
