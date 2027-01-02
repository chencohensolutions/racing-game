package com.racinggame.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.racinggame.app.RaceGame
import kotlin.math.sin

/** After driving into a toilet: fat drops run down over the picture and dry up. The road stays visible between them. */
@Composable
internal fun WaterOnScreen(game: RaceGame) {
    Canvas(Modifier.fillMaxSize()) {
        val wet = game.wetness
        if (wet <= 0f) return@Canvas
        val gone = 1f - wet
        drawRect(WATER, alpha = 0.4f * wet)
        for (k in 0 until DROPS) {
            // Steps that spread the drops evenly over the whole picture (the R2 sequence).
            val across = (k * 0.7549f + 0.13f) % 1f
            val down = (k * 0.5698f + 0.07f) % 1f
            val fat = (k * 0.618f + 0.3f) % 1f
            val radius = (20 + 46 * fat).dp.toPx() * minOf(1f, wet * 2.5f)
            val x = size.width * across + sin(gone * 9f + k) * radius * 0.15f
            val y = size.height * (down * 0.95f + gone * gone * (0.4f + fat * 0.8f))
            val trail = size.height * gone * (0.15f + 0.3f * fat)
            drawRoundRect(WATER, Offset(x - radius * 0.35f, y - trail), Size(radius * 0.7f, trail), CornerRadius(radius * 0.35f), alpha = 0.45f)
            drawCircle(EDGE, radius, Offset(x, y), alpha = 0.55f)
            drawCircle(WATER, radius * 0.88f, Offset(x, y), alpha = 0.75f)
            drawCircle(Color.White, radius * 0.2f, Offset(x - radius * 0.35f, y - radius * 0.38f), alpha = 0.9f)
        }
    }
}

private const val DROPS = 22
private val WATER = Color(0xFF8FDCFF)
private val EDGE = Color(0xFF2A8FD6)
