package io.github.jay41chen.pokedex.data.sync

import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Timeouts: runTest(timeout) is wall-clock for the whole test, so a pool that never returns
 * (e.g. queue.close() removed) fails instead of hanging.
 */
class WorkerPoolTest {

    private val timeout = 5.seconds

    @Test
    fun `W1 concurrency never exceeds size and reaches size`() = runTest(timeout = timeout) {
        val size = 3
        val current = AtomicInteger()
        var max = 0
        WorkerPool(size).run((1..20).toList()) {
            val now = current.incrementAndGet()
            if (now > max) max = now
            repeat(3) { yield() }
            current.decrementAndGet()
        }
        assertEquals(size, max)
    }

    @Test
    fun `W2 items start in list order`() = runTest(timeout = timeout) {
        val started = mutableListOf<Int>()
        val items = (1..20).toList()
        WorkerPool(4).run(items) {
            started += it
            repeat(2) { yield() }
        }
        assertEquals(items, started)

        val single = mutableListOf<Int>()
        WorkerPool(1).run(items) { single += it }
        assertEquals(items, single)
    }

    @Test
    fun `W3 every item processed exactly once and empty list returns`() = runTest(timeout = timeout) {
        val seen = mutableListOf<Int>()
        WorkerPool(5).run((1..50).toList()) {
            seen += it
            yield()
        }
        assertEquals((1..50).toList(), seen.sorted())

        var called = false
        WorkerPool(5).run(emptyList<Int>()) { called = true }
        assertTrue(!called)
    }

    @Test
    fun `W4 a throwing block cancels the others and propagates`() = runTest(timeout = timeout) {
        val otherStarted = CompletableDeferred<Unit>()
        val otherCancelled = CompletableDeferred<Unit>()
        try {
            WorkerPool(2).run(listOf(1, 2)) {
                if (it == 1) {
                    otherStarted.await()
                    throw IllegalStateException("boom")
                } else {
                    try {
                        otherStarted.complete(Unit)
                        awaitCancellation()
                    } finally {
                        otherCancelled.complete(Unit)
                    }
                }
            }
            fail("expected exception")
        } catch (e: IllegalStateException) {
            assertEquals("boom", e.message)
        }
        assertTrue(otherCancelled.isCompleted)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `W6 size zero throws IllegalArgumentException`() {
        WorkerPool(0)
    }
}
