package com.music.bitchord

import com.music.bitchord.data.Http
import com.music.bitchord.data.proxy.ProxyConfig
import com.music.bitchord.data.proxy.ProxyMode
import com.music.bitchord.data.proxy.ProxyProtocol
import com.music.bitchord.data.proxy.ProxyRouter
import com.music.bitchord.data.proxy.SourceProxy
import com.music.bitchord.data.sources.SourceConfig
import com.music.bitchord.data.sources.SourceKind
import com.music.bitchord.data.sources.SourceRegistry
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URI

class SourceRegistryEvictionTest {

    private val initialConfigs = SourceRegistry.configs.value
    private val addedIds = mutableListOf<String>()

    @After
    fun tearDown() {
        addedIds.forEach { SourceRegistry.remove(it) }
        SourceRegistry.configs.value = initialConfigs
        ProxyRouter.setGlobal(ProxyConfig())
        ProxyRouter.setSourceRoutes(emptyList())
        Http.evictConnections()
    }

    @Test
    fun `adding updating and removing an addon evicts pooled probe connections and updates routes`() {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"id":"test","name":"Test","resources":["search","stream"]}"""))
        server.start()
        try {
            val baseUrl = server.url("/").toString().trimEnd('/')
            Http.transportClient.newCall(Request.Builder().url("$baseUrl/manifest.json").build())
                .execute()
                .use { response ->
                    assertEquals(200, response.code)
                }
            assertTrue(Http.client.connectionPool.connectionCount() >= 1)

            val addon = SourceConfig(
                kind = SourceKind.ADDON,
                label = "Test Addon",
                baseUrl = "$baseUrl/manifest.json",
            )
            addedIds += addon.id

            SourceRegistry.add(addon)

            val stored = SourceRegistry.config(addon.id)
            assertNotNull(stored)
            assertEquals(baseUrl, stored!!.baseUrl)
            assertEquals(0, Http.client.connectionPool.connectionCount())

            val customProxy = SourceProxy(
                mode = ProxyMode.CUSTOM,
                protocol = ProxyProtocol.HTTP,
                host = "192.0.2.55",
                port = 8080,
            )
            SourceRegistry.update(stored.copy(proxy = customProxy))

            val proxy = ProxyRouter.proxyFor(URI("$baseUrl/search"))
            assertEquals(Proxy.Type.HTTP, proxy.type())
            assertEquals(InetSocketAddress.createUnresolved("192.0.2.55", 8080), proxy.address())

            SourceRegistry.remove(addon.id)
            assertNull(SourceRegistry.config(addon.id))
            assertEquals(Proxy.NO_PROXY, ProxyRouter.proxyFor(URI("$baseUrl/search")))
        } finally {
            server.shutdown()
        }
    }
}
