package io.mo.xatype.ui

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

class StoreCacheTest {
    @Test fun expiresFromLoadEvenWhenReadFrequently() {
        var time = 0L
        val cache = StoreCache<String, String>(2, 100, now = { time })
        assertEquals("first", cache.get("hot") { "first" })
        time = 99
        assertEquals("first", cache.get("hot") { error("unexpected request") })
        time++
        assertEquals("fresh", cache.get("hot") { "fresh" })
    }

    @Test fun respectsWeightAndRecency() {
        val cache = StoreCache<Int, String>(5, 10000, { it.length })
        cache.get(1) { "a" }
        cache.get(2) { "bb" }
        cache.peek(1)
        cache.get(3) { "ccc" }
        assertNull(cache.peek(2))
        assertEquals("a", cache.peek(1))
        assertEquals("123456", cache.get(4) { "123456" })
        assertNull(cache.peek(4))
        assertNotNull(cache.peek(3))
    }

    @Test fun refreshOnlyEvictsMatchingPages() {
        val cache = StoreCache<String, String>(4, 10000)
        for (key in listOf("hot1", "hot2", "latest")) cache.get(key) { key }
        cache.removeMatching { it.startsWith("hot") }
        assertNull(cache.peek("hot1"))
        assertNull(cache.peek("hot2"))
        assertEquals("latest", cache.peek("latest"))
    }

    @Test fun failedRequestCanRetry() {
        val cache = StoreCache<Int, String>(1, 10000)
        assertThrows(IllegalArgumentException::class.java) { cache.get(1) { require(false); "" } }
        assertEquals("ok", cache.get(1) { "ok" })
    }

    @Test fun logoutDuringLoadCannotRestoreOldData() {
        val cache = StoreCache<Int, String>(1, 10000)
        val started = CountDownLatch(1)
        val finish = CountDownLatch(1)
        val old = FutureTask {
            cache.get(1) {
                started.countDown()
                check(finish.await(5, TimeUnit.SECONDS))
                "old"
            }
        }
        Thread(old).start()
        assertTrue(started.await(5, TimeUnit.SECONDS))
        cache.clear()
        cache.get(1) { "new" }
        finish.countDown()
        old.get(5, TimeUnit.SECONDS)
        assertEquals("new", cache.peek(1))
    }
}
