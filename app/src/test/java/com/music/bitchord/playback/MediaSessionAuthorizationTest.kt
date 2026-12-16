package com.music.bitchord.playback

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaSessionAuthorizationTest {

    @Test
    fun `own app and system media controllers are allowed`() {
        assertTrue(isControllerAllowed("com.music.bitchord", "com.music.bitchord", false, false, false))
        assertTrue(isControllerAllowed("com.android.systemui", "com.music.bitchord", false, false, false))
        assertTrue(isControllerAllowed("com.google.android.projection.gearhead", "com.music.bitchord", false, false, false))
    }

    @Test
    fun `automotive and trusted controllers keep working`() {
        assertTrue(isControllerAllowed("vendor.car", "com.music.bitchord", false, true, false))
        assertTrue(isControllerAllowed("vendor.companion", "com.music.bitchord", false, false, true))
        assertTrue(isControllerAllowed("vendor.trusted", "com.music.bitchord", true, false, false))
    }

    @Test
    fun `an app granted media control by the user is allowed`() {
        // Dynamic Island / game-booster apps with notification access, which
        // Media3 reports as untrusted under package visibility.
        assertTrue(isControllerAllowed("app.island", "com.music.bitchord", false, false, false, mediaControlGranted = true))
    }

    @Test
    fun `an unknown third-party app is rejected`() {
        assertFalse(isControllerAllowed("com.example.malware", "com.music.bitchord", false, false, false))
    }

    @Test
    fun `only the Ride Companion package is allowed as an external browser`() {
        assertTrue(isControllerAllowed("com.ridecompanion.app", "com.ridecompanion.bitchord", false, false, false))
        assertFalse(isControllerAllowed("com.ridecompanion.app.debug", "com.ridecompanion.bitchord", false, false, false))
    }

    @Test
    fun `only the exact Ride Companion package may append a passenger track`() {
        assertTrue(isRideCompanionController("com.ridecompanion.app"))
        assertFalse(isRideCompanionController("com.ridecompanion.app.debug"))
        assertFalse(isRideCompanionController("com.ridecompanion.bitchord"))
        assertFalse(isRideCompanionController("com.google.android.projection.gearhead"))
        assertFalse(isRideCompanionController("com.android.systemui"))
    }
}
