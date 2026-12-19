package com.music.bitchord.ui.screens

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderLoginTest {
    private fun isMonochromePage(url: String?) = isProviderPage(url, "monochrome.st")

    @Test fun bridgeSessionFormats() {
        assertTrue(monoInput("s=sample") == "sample")
        assertTrue(monoInput("""{"session":"sample"}""") == "sample")
        assertTrue(monoInput("https://conductor.monochrome.st/v2/play/1?s=sample") == "sample")
        assertTrue(monoInput("https://other.example/?s=sample") == null)
        assertTrue(monoInput("{}") == null)
    }

    @Test fun qobuzAccountFormats() {
        assertTrue(isProviderPage("https://play.qobuz.com/login", "play.qobuz.com"))
        assertFalse(isProviderPage("https://play.qobuz.com/login", "monochrome.st"))
        val input = qobuzInput("""{"user":{"user_auth_token":"sample"},"app_id":123}""")
        assertTrue(input?.token == "sample" && input.appId == "123")
        assertTrue(qobuzInput("sample")?.token == "sample")
        assertTrue(qobuzInput("{}") == null)
    }

    @Test fun acceptsOnlyTheMonochromeWebOrigin() {
        assertTrue(isMonochromePage("https://monochrome.st/player"))
        assertFalse(isMonochromePage("https://monochrome.st.example.org/"))
        assertFalse(isMonochromePage("https://monochrome.st@other.example/"))
        assertFalse(isMonochromePage("https://monochrome.st:8443/"))
        assertFalse(isMonochromePage("http://monochrome.st/"))
        assertFalse(isMonochromePage(null))
    }
    @Test fun browserCannotSupplySigningSecretsOrUseArbitraryTextAsASession() {
        val web = qobuzWebAccount("""{"user_auth_token":"user","app_id":123,"app_secret":"ignore"}""")
        assertTrue(web?.token == "user" && web.appId == "123" && web.appSecret == null)
        assertTrue(qobuzWebAccount("not a session") == null)
        assertTrue(qobuzWebAccount("{}") == null)
    }

    @Test fun manualCredentialsCanIncludeTheCompleteAppPair() {
        val input = qobuzInput("""{"qobuzAppId":"123","qobuzSecret":"key","qobuzUserToken":"user"}""")
        assertTrue(input?.appId == "123" && input.appSecret == "key" && input.token == "user")
    }

    @Test fun bridgeMustHaveAnEnabledConfiguredQobuzSource() {
        assertTrue(bridgeHasQobuz("""{"status":"ok","sources":[{"id":"qobuz","configured":true}]}"""))
        assertFalse(bridgeHasQobuz("""{"status":"ok","sources":[{"id":"qobuz","configured":false}]}"""))
        assertFalse(bridgeHasQobuz("""{"status":"ok","sources":[{"id":"monochrome","configured":true}]}"""))
        assertFalse(bridgeHasQobuz("unavailable"))
    }
}
