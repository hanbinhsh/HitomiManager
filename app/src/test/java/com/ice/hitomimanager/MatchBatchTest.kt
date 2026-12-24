package com.ice.hitomimanager

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test

class MatchBatchTest {
    @Test fun laterItemsDoNotWaitForTheSlowestWorker() = runBlocking {
        val releaseFirst = CompletableDeferred<Unit>()
        val finished = mutableListOf<Int>()
        var active = 0
        var peak = 0
        withTimeout(5000) {
            processBatch((1..100).toList(), 3, { assertNull(it) }) { number ->
                active++
                peak = maxOf(peak, active)
                if (number == 1) releaseFirst.await()
                yield()
                if (number == 99) releaseFirst.complete(Unit)
                finished += number
                active--
            }
        }
        assertEquals(3, peak)
        assertEquals((1..100).toList(), finished.sorted())
        assertTrue(finished.indexOf(99) < finished.indexOf(1))
    }

    @Test fun aFailedItemDoesNotAbortTheQueue() = runBlocking {
        val failures = mutableListOf<Exception?>()
        processBatch(listOf(1, 2, 3), 1, { failures.add(it) }) {
            if (it == 2) error("sample")
        }
        assertEquals(3, failures.size)
        assertEquals("sample", failures.filterNotNull().single().message)
        assertNull(failures.last())
    }

    @Test fun cancellingDoesNotStartAnotherItemOrReportSuccess() = runBlocking {
        var started = 0
        var completed = 0
        val entered = CompletableDeferred<Unit>()
        val batch = launch {
            processBatch(listOf(1, 2, 3), 1, { completed++ }) {
                started++
                entered.complete(Unit)
                awaitCancellation()
            }
        }
        withTimeout(5000) { entered.await() }
        batch.cancelAndJoin()
        assertEquals(1, started)
        assertEquals(0, completed)
    }
}
