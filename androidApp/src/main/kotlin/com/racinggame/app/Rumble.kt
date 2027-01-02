package com.racinggame.app

import android.content.Context
import android.os.VibrationEffect
import android.os.Vibrator
import racing.core.Kart
import java.util.concurrent.Executors

/** The phone shakes when a wheel of the player's kart hits something: a kerb, the ground after a jump, the bumps in the grass. */
class Rumble(context: Context) {
    private val vibrator = context.getSystemService(Vibrator::class.java)?.takeIf { it.hasVibrator() }
    private val hasStrength = vibrator?.hasAmplitudeControl() == true
    private var quietFor = 0f

    /** Asking the system to shake takes a moment, and the picture should not wait for it. */
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "Rumble").apply { isDaemon = true } }

    fun update(kart: Kart, seconds: Float) {
        quietFor += seconds
        if (vibrator == null || quietFor < PAUSE || kart.jolt < if (hasStrength) FAINT else HARD) return
        quietFor = 0f
        val power = ((kart.jolt - 1f) / MOST).coerceIn(0f, 1f)
        val strength = if (hasStrength) (40 + 215 * power).toInt() else VibrationEffect.DEFAULT_AMPLITUDE
        val length = (12 + 33 * power).toLong()
        worker.execute { vibrator.vibrate(VibrationEffect.createOneShot(length, strength)) }
    }

    private companion object {
        /** Seconds between two shakes, so that bumps stay apart. */
        const val PAUSE = 0.07f

        // How hard the ground hits a wheel, as times of what it carries at rest.
        const val FAINT = 2.6f
        const val HARD = 5f
        const val MOST = 14f
    }
}
