package com.music.bitchord.ui.screens

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MonochromeLoginTest {
    @Test fun acceptsOnlyTheMonochromeWebOrigin() {
        assertTrue(isMonochromePage("https://monochrome.st/player"))
        assertFalse(isMonochromePage("https://monochrome.st.example.org/"))
        assertFalse(isMonochromePage("https://monochrome.st@other.example/"))
        assertFalse(isMonochromePage("https://monochrome.st:8443/"))
        assertFalse(isMonochromePage("http://monochrome.st/"))
        assertFalse(isMonochromePage(null))
    }
}
