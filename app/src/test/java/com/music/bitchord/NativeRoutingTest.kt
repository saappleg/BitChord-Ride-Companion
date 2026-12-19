package com.music.bitchord

import com.music.bitchord.data.settings.AudioQuality
import com.music.bitchord.data.sources.NativeHiFi
import com.music.bitchord.data.sources.QobuzWebBundle
import com.music.bitchord.data.sources.SourceResolver
import com.music.bitchord.data.sources.SourceStream
import com.music.bitchord.data.sources.StreamFormat
import com.music.bitchord.data.sources.TrackMatcher
import com.music.bitchord.ui.screens.qobuzViewport
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import java.util.Base64

class NativeRoutingTest {
    private val mono = NativeHiFi.Config(endpoint = "https://example.org")
    private val both = NativeHiFi.Config(mono.endpoint, "", "id", "secret", "token")
    private val lossless = AudioQuality.LOSSLESS

    @Test fun nativeOnlyInstallationAndRetriesRespectPlaybackPolicy() {
        assertEquals(listOf(NativeHiFi.MONO), NativeHiFi.providers(mono, true, lossless, false))
        assertEquals(listOf(NativeHiFi.QOBUZ), NativeHiFi.providers(both, true, lossless, false, NativeHiFi.MONO))
        assertTrue(NativeHiFi.providers(both, false, lossless, false).isEmpty())
        assertTrue(NativeHiFi.providers(both, true, AudioQuality.HIGH, false).isEmpty())
        assertTrue(NativeHiFi.providers(both, true, lossless, true).isEmpty())
        assertTrue(NativeHiFi.providers(NativeHiFi.Config(), true, lossless, false).isEmpty())
    }

    @Test fun nativeUpgradeRequiresTheSameRecordingAndAQualityGain() {
        val stream = SourceStream("https://example.org/song", StreamFormat(codec = "flac"), durationSec = 228)
        assertTrue(SourceResolver.acceptNativeUpgrade(stream, 229, 2, StreamFormat(codec = "opus")))
        assertFalse(SourceResolver.acceptNativeUpgrade(stream, 235, 2, null))
        assertFalse(SourceResolver.acceptNativeUpgrade(stream, 228, 2, StreamFormat(codec = "eac3-joc")))
        assertFalse(SourceResolver.acceptNativeUpgrade(stream.copy(durationSec = null), 228, 2, null))
    }

    @Test fun publicCatalogueShapeMatchesOnlyThePlayableVocal() {
        val title = "we can't be friends (wait for your love)"
        val target = TrackMatcher.Target(title, "Ariana Grande", 228)
        val rows = NativeHiFi.rows(Json.parseToJsonElement("""{"tracks":[
          {"trackId":"vocal","artistNames":["Ariana Grande"],"duration":228639,"title":"$title","playable":true},
          {"trackId":"other","artistNames":["Ariana Grande"],"duration":228639,"title":"$title","version":"instrumental"},
          {"trackId":"missing","artistNames":["Ariana Grande"],"duration":228639,"title":"$title","playable":false}
        ]}"""))
        assertEquals(listOf("vocal"), NativeHiFi.matches(rows, NativeHiFi.MONO, target, 5).map { it.id })
    }

    @Test fun readsNestedCatalogueAndStreamShapes() {
        val rows = NativeHiFi.rows(Json.parseToJsonElement("""{"tracks":{"items":[{"id":1}]}}"""))
        assertEquals(1, rows?.size)
        val result = Json.parseToJsonElement("""[{"data":{"stream_url":"https://example.org/song"}}]""")
        assertEquals("https://example.org/song", NativeHiFi.streamLocation(result))
        assertNull(NativeHiFi.streamLocation(Json.parseToJsonElement("""{"error":"unavailable"}""")))
    }

    @Test fun extractsQobuzAppIdAndDecodesRotatingSigningSecret() {
        val encoded = Base64.getEncoder().encodeToString("web-player-secret".toByteArray())
        val seed = encoded.take(5)
        val info = encoded.drop(5).take(4)
        val extras = encoded.drop(9) + "z".repeat(44)
        val bundle = """production:{api:{appId:"123456789"}} a.initialSeed("$seed",window.utimezone.utc) x name:"site/Utc",info:"$info",extras:"$extras""""
        val credentials = QobuzWebBundle.extract(bundle)
        assertEquals("123456789", credentials?.appId)
        assertEquals(listOf("web-player-secret"), credentials?.secrets)
    }

    @Test fun locatesOnlyHttpsQobuzWebPlayerBundles() {
        assertEquals("/resources/1.2.3-ab12/bundle.js", QobuzWebBundle.bundlePath(
            "<script src=\"/resources/1.2.3-ab12/bundle.js\"></script>"))
        assertTrue(QobuzWebBundle.isQobuzUrl("https://play.qobuz.com/resources/bundle.js"))
        assertFalse(QobuzWebBundle.isQobuzUrl("http://play.qobuz.com/resources/bundle.js"))
        assertFalse(QobuzWebBundle.isQobuzUrl("https://qobuz.com.attacker.example/bundle.js"))
    }

    @Test fun qobuzFitsPortraitAndLandscapeAndAllowsZoom() {
        val portrait = qobuzViewport(320, 640)
        assertTrue(portrait.contains("initial-scale=0.25,"))
        assertTrue(portrait.contains("user-scalable=yes"))
        assertTrue(qobuzViewport(800, 320).contains("initial-scale=0.4,"))
        assertTrue(portrait.contains("location.origin !== 'https://play.qobuz.com'"))
    }
}
