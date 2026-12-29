package io.mo.xatype.config

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemUiRefreshTest {
    @Test(timeout = 5000)
    fun blockedProviderDoesNotBlockCallerOrBuildUpWork() {
        val executor = Executors.newSingleThreadExecutor()
        val started = CountDownLatch(1)
        val thaw = CountDownLatch(1)
        val queued = AtomicInteger()
        val refresh = SystemUiRefresh {
            queued.incrementAndGet()
            executor.execute(it)
        }
        try {
            refresh.request {
                started.countDown()
                thaw.await()
            }
            assertTrue(started.await(2, TimeUnit.SECONDS))
            repeat(1000) { refresh.request {} }
            assertEquals(1, queued.get())
            thaw.countDown()
            executor.submit {}.get(2, TimeUnit.SECONDS)
            refresh.request {}
            assertEquals(2, queued.get())
        } finally {
            thaw.countDown()
            executor.shutdownNow()
        }
    }

    @Test
    fun failedReadAllowsRetry() {
        val jobs = ArrayDeque<() -> Unit>()
        val refresh = SystemUiRefresh { jobs.addLast(it) }
        refresh.request { error("provider unavailable") }
        assertTrue(runCatching { jobs.removeFirst().invoke() }.isFailure)
        refresh.request {}
        assertEquals(1, jobs.size)
    }
}
