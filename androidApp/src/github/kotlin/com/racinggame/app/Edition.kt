package com.racinggame.app

import android.app.Activity
import android.content.Context
import androidx.compose.runtime.Composable

/** The version from GitHub: it updates itself, and everyone can host. */
class Edition(context: Context) {
    /** The line with the frame rate. */
    val showsNumbers = true

    private val updates = Updates(context)

    val hosting = object : Hosting {
        override val isUnlocked = true
        override val price = ""
        override val note = ""
        override fun buy(activity: Activity) {}
        override fun restore() {}
        override fun refresh() {}
    }

    fun onShown() = updates.onShown()

    fun onHidden(idle: Boolean) = updates.onHidden(idle)

    /** The corner of the home screen. */
    @Composable
    fun Corner() = UpdateCorner(updates)
}
