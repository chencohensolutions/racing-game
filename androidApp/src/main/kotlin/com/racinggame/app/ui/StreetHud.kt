package com.racinggame.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.racinggame.app.RaceGame
import com.racinggame.app.Racers
import racing.core.Town
import kotlin.math.PI

private const val DEGREES = (180 / PI).toFloat()

/** A small map of the streets around the player, who always drives up on it. */
@Composable
internal fun StreetMapView(game: RaceGame, town: Town, modifier: Modifier) {
    val track = game.layout.track
    // Drawn once in game metres, and then only moved and turned. West is +x in the game, so x is turned around.
    val streets = remember(town) {
        Path().apply { for (s in town.streets) { moveTo(-s.x1, -s.z1); lineTo(-s.x2, -s.z2) } }
    }
    val lap = remember(town) {
        Path().apply {
            for (i in 0 until track.count step 3) if (i == 0) moveTo(-track.x[i], -track.z[i]) else lineTo(-track.x[i], -track.z[i])
            close()
        }
    }
    Canvas(modifier.clip(CircleShape)) {
        game.mapTick
        val me = game.playerKart
        val zoom = size.minDimension / (2 * SEEN)
        drawCircle(MAP_GROUND)
        withTransform({
            translate(center.x, center.y + size.height * 0.18f)
            // Turning left makes yaw larger, and the map turns right.
            rotate(me.yaw * DEGREES, Offset.Zero)
            scale(zoom, zoom, Offset.Zero)
            translate(me.x, me.z)
        }) {
            drawPath(streets, Color.White, style = Stroke(13f, cap = StrokeCap.Round))
            drawPath(lap, Ink.dark, style = Stroke(20f, join = StrokeJoin.Round))
            drawPath(lap, Ink.yellow, style = Stroke(13f, join = StrokeJoin.Round))
            val gate = town.gates[town.nextGate(me)]
            val at = Offset(-track.x[gate], -track.z[gate])
            drawCircle(Ink.dark, 21f, at)
            drawCircle(Ink.pink, 16f, at)
            for (kart in game.race.karts) if (kart !== me) {
                drawCircle(Ink.dark, 10f, Offset(-kart.x, -kart.z))
                drawCircle(Racers.all[kart.id].colour, 7.5f, Offset(-kart.x, -kart.z))
            }
            rotate(-me.yaw * DEGREES, Offset(-me.x, -me.z)) {
                val arrow = Path().apply {
                    moveTo(-me.x, -me.z - 20f)
                    lineTo(-me.x + 14f, -me.z + 14f)
                    lineTo(-me.x, -me.z + 7f)
                    lineTo(-me.x - 14f, -me.z + 14f)
                    close()
                }
                drawPath(arrow, Ink.dark, style = Stroke(8f, join = StrokeJoin.Round))
                drawPath(arrow, Ink.red)
            }
        }
        drawCircle(Ink.dark, size.minDimension / 2 - 2.dp.toPx(), style = Stroke(4.dp.toPx()))
    }
}

/** After a wrong turn: an arrow to the next checkpoint, and soon a button that brings the kart back. */
@Composable
internal fun WayBack(game: RaceGame, modifier: Modifier) {
    // In one line above the kart, so the road stays visible.
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(48.dp)) {
            rotate(-game.arrow * DEGREES) {
                val w = size.width
                val arrow = Path().apply {
                    moveTo(w * 0.5f, w * 0.06f)
                    lineTo(w * 0.92f, w * 0.52f)
                    lineTo(w * 0.66f, w * 0.52f)
                    lineTo(w * 0.66f, w * 0.92f)
                    lineTo(w * 0.34f, w * 0.92f)
                    lineTo(w * 0.34f, w * 0.52f)
                    lineTo(w * 0.08f, w * 0.52f)
                    close()
                }
                drawPath(arrow, Ink.dark, style = Stroke(8.dp.toPx(), join = StrokeJoin.Round))
                drawPath(arrow, Ink.yellow)
            }
        }
        if (game.mayGoBack) ToyButton("Take me back", Ink.pink, 18.sp, onClick = game::goBack) else Title("Wrong way!", 24.sp, colour = Ink.yellow)
    }
}

/** Metres of street on each side of the map. */
private const val SEEN = 190f
private val MAP_GROUND = Color(0xFFD3C7A6)
