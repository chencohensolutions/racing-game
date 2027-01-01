package com.racinggame.app.render

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Frames really drawn each second, and the longest wait between two of them. */
class FrameStats {
    var text by mutableStateOf(""); private set

    private var windowStart = 0L
    private var last = 0L
    private var count = 0
    private var worst = 0L

    fun drawn(now: Long) {
        if (last != 0L) worst = maxOf(worst, now - last)
        last = now
        count++
        if (windowStart == 0L) {
            windowStart = now
            count = 0
            return
        }
        val passed = now - windowStart
        if (passed < 1_000_000_000L) return
        text = "${(count * 1e9 / passed).toInt()} fps, slowest ${worst / 1_000_000} ms"
        windowStart = now
        count = 0
        worst = 0
    }

    fun restart() {
        windowStart = 0
        last = 0
        worst = 0
    }
}
