package com.music.bitchord.data

import android.os.Looper

/**
 * Checks [Looper.isCurrentThread] on the main looper when available.
 *
 * Plain JVM unit tests on Android targets stub [Looper.getMainLooper] to null
 * (`isReturnDefaultValues = true`), so null must evaluate to false rather than
 * matching a null `myLooper()`.
 */
internal actual fun isMainThread(): Boolean =
    Looper.getMainLooper()?.isCurrentThread == true
