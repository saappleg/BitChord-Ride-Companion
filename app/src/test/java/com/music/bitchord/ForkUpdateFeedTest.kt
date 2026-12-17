package com.music.bitchord

import com.music.bitchord.data.AppUpdateChecker
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ForkUpdateFeedTest {

    @Test
    fun `configured update feed targets this fork repository`() {
        assertEquals(
            "https://api.github.com/repos/saappleg/BitChord-Ride-Companion/releases/latest",
            BuildConfig.UPDATE_LATEST_RELEASE_URL,
        )
    }

    @Test
    fun `recent releases URL strips trailing latest segment cleanly`() {
        assertEquals(
            "https://api.github.com/repos/saappleg/BitChord-Ride-Companion/releases?per_page=30",
            AppUpdateChecker.recentReleasesUrlFor(BuildConfig.UPDATE_LATEST_RELEASE_URL),
        )
        assertEquals(
            "https://api.github.com/repos/saappleg/BitChord-Ride-Companion/releases?per_page=30",
            AppUpdateChecker.recentReleasesUrlFor("${BuildConfig.UPDATE_LATEST_RELEASE_URL}/"),
        )
    }

    @Test
    fun `check stays quiet when feed URL is blank`() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            val result = AppUpdateChecker.candidateFromFeedUrl(
                feedUrl = "   ",
                isTv = false,
                supportedAbis = listOf("arm64-v8a"),
                prefix = "Ride-Companion-BitChord-",
            )
            assertNull(result)
            assertEquals(0, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `check fetches latest release from provided feed URL`() {
        val server = MockWebServer()
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "tag_name": "v1.11.2",
                      "html_url": "https://github.com/saappleg/BitChord-Ride-Companion/releases/tag/v1.11.2",
                      "body": "Notes",
                      "assets": [
                        {
                          "name": "Ride-Companion-BitChord-v1.11.2.apk",
                          "browser_download_url": "https://example.invalid/universal.apk",
                          "state": "uploaded",
                          "size": 1234
                        }
                      ]
                    }
                    """.trimIndent(),
                ),
        )
        server.start()
        try {
            val candidate = AppUpdateChecker.candidateFromFeedUrl(
                feedUrl = server.url("/repos/saappleg/BitChord-Ride-Companion/releases/latest").toString(),
                isTv = false,
                supportedAbis = listOf("arm64-v8a"),
                prefix = "Ride-Companion-BitChord-",
            )
            assertEquals("1.11.2", candidate?.version)
            assertEquals("Ride-Companion-BitChord-v1.11.2.apk", candidate?.asset?.name)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `version comparison handles prereleases and multi-digit segments`() {
        assertTrue(AppUpdateChecker.isVersionNewer("1.11.1", "1.11"))
        assertTrue(AppUpdateChecker.isVersionNewer("1.11.1", "1.11.1-beta1"))
        assertTrue(AppUpdateChecker.isVersionNewer("1.12", "1.9"))
        assertFalse(AppUpdateChecker.isVersionNewer("1.11.1-beta1", "1.11.1"))
        assertFalse(AppUpdateChecker.isVersionNewer("1.11.1", "1.11.1"))
    }
}
