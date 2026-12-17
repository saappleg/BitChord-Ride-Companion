package com.music.bitchord.data

import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HttpEvictionTest {

    @AfterTest
    fun tearDown() {
        Http.evictConnections()
    }

    @Test
    fun `off-main-thread eviction runs synchronously before returning`() {
        var ran = false
        var dispatched = false

        Http.evictConnectionsWith(
            onMainThread = false,
            evict = { ran = true },
            dispatchOffMain = { dispatched = true },
        )

        assertTrue(ran)
        assertFalse(dispatched)
    }

    @Test
    fun `main-thread eviction dispatches off the calling thread`() {
        var ranOnCaller = false
        val latch = CountDownLatch(1)
        var workerThreadName: String? = null
        val callerThreadName = Thread.currentThread().name

        Http.evictConnectionsWith(
            onMainThread = true,
            evict = {
                workerThreadName = Thread.currentThread().name
                latch.countDown()
            },
        )
        ranOnCaller = latch.count == 0L && workerThreadName == callerThreadName

        assertTrue(latch.await(5, TimeUnit.SECONDS))
        assertFalse(ranOnCaller)
        assertTrue(workerThreadName != callerThreadName)
    }

    @Test
    fun `evictConnections closes idle pooled connections`() {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(200).setBody("ok"))
        server.start()
        try {
            Http.transportClient.newCall(Request.Builder().url(server.url("/ping")).build())
                .execute()
                .use { response ->
                    assertEquals(200, response.code)
                }
            assertTrue(Http.client.connectionPool.connectionCount() >= 1)

            Http.evictConnections()

            assertEquals(0, Http.client.connectionPool.connectionCount())
        } finally {
            server.shutdown()
        }
    }
}
