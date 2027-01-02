package com.racinggame.app

import android.app.Activity

/** The right to host races with friends. Google Play sells it once. Joining never needs it. */
interface Hosting {
    val isUnlocked: Boolean

    /** In the player's own money, or empty while it isn't known. */
    val price: String

    /** What the player should know about the payment, or empty. */
    val note: String

    fun buy(activity: Activity)

    /** Looks for an earlier payment and says what it found. */
    fun restore()

    /** The same without saying anything. */
    fun refresh()
}
