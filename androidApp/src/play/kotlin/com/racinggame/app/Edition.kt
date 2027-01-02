package com.racinggame.app

import android.content.Context
import androidx.compose.runtime.Composable

/** The version from Google Play: Play updates it and sells the right to host. */
class Edition(context: Context) {
    /** The line with the frame rate. */
    val showsNumbers = false

    val hosting: Hosting = PlayHosting(context)

    /** A payment can be finished outside the game, for example with cash in a shop. */
    fun onShown() = hosting.refresh()

    @Suppress("UNUSED_PARAMETER")
    fun onHidden(idle: Boolean) {}

    @Composable
    fun Corner() = PrivacyCorner()
}
