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
    private var gpu = 0L
    private var cpu = 0L

    /** How long the GPU worked on a recent frame, in nanoseconds. Not known on every phone. */
    fun gpuTime(nanoseconds: Long) {
        gpu = maxOf(gpu, nanoseconds)
    }

    /** How long the main thread worked on this frame, in nanoseconds. */
    fun cpuTime(nanoseconds: Long) {
        cpu = maxOf(cpu, nanoseconds)
    }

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
        text = "${(count * 1e9 / passed).toInt()} fps, slowest ${worst / 1_000_000} ms, gpu ${tenths(gpu)}, cpu ${tenths(cpu)}"
        windowStart = now
        count = 0
        worst = 0
        gpu = 0
        cpu = 0
    }

    private fun tenths(nanoseconds: Long) = (nanoseconds / 100_000) / 10f

    fun restart() {
        windowStart = 0
        last = 0
        worst = 0
    }
}
