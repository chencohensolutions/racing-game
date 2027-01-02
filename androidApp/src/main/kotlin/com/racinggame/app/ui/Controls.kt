package com.racinggame.app.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.racinggame.app.RaceGame
import racing.core.Item
import kotlin.math.abs

private val STEER_REACH = 62.dp

/** Put a thumb anywhere in this area and slide it. The steering starts where the thumb lands. */
@Composable
internal fun SteeringPad(game: RaceGame, modifier: Modifier) {
    var base by remember { mutableStateOf<Offset?>(null) }
    var thumb by remember { mutableStateOf(0f) }
    Box(
        modifier
            .semantics { contentDescription = "Steering" }
            .pointerInput(game) {
                val reach = STEER_REACH.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown()
                    var centre = down.position
                    base = centre
                    thumb = 0f
                    try {
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            var slide = change.position.x - centre.x
                            // Sliding past the end drags the centre along, so turning back reacts at once.
                            if (abs(slide) > reach) {
                                centre = centre.copy(x = centre.x + slide - reach * if (slide > 0) 1 else -1)
                                slide = change.position.x - centre.x
                                base = centre
                            }
                            thumb = slide
                            game.steer = curve(slide / reach)
                            change.consume()
                        }
                    } finally {
                        game.steer = 0f
                        base = null
                    }
                }
            }
            .drawBehind {
                val at = base ?: return@drawBehind
                val reach = STEER_REACH.toPx()
                val half = 27.dp.toPx()
                drawRoundRect(
                    Ink.dark.copy(alpha = 0.35f), Offset(at.x - reach - half, at.y - half),
                    Size((reach + half) * 2, half * 2), CornerRadius(half),
                )
                drawCircle(Ink.dark, 27.dp.toPx(), Offset(at.x + thumb, at.y))
                drawCircle(Ink.cream, 24.dp.toPx(), Offset(at.x + thumb, at.y))
            },
    )
}

/** A small dead zone, then gentle near the middle and full at the end. */
private fun curve(slide: Float): Float {
    val size = ((abs(slide) - 0.06f) / 0.94f).coerceIn(0f, 1f)
    val bent = size * (0.6f + 0.4f * size)
    return if (slide < 0f) -bent else bent
}

/** A round button that works while held. With [meter], a green ring around it shows how full it is. */
@Composable
internal fun RoundButton(
    text: String, colour: Color, size: Dp, textSize: TextUnit, modifier: Modifier = Modifier, textColour: Color = Ink.dark,
    label: String = text, meter: (() -> Float)? = null, onHold: (Boolean) -> Unit,
) {
    var pressed by remember { mutableStateOf(false) }
    val hold by rememberUpdatedState(onHold)
    Box(
        modifier
            .size(size)
            .semantics { contentDescription = label }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    pressed = true
                    hold(true)
                    try {
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                        }
                    } finally {
                        pressed = false
                        hold(false)
                    }
                }
            }
            .drawBehind {
                if (meter == null) return@drawBehind
                val wide = 9.dp.toPx()
                val gap = 8.dp.toPx()
                val corner = Offset(-gap, -gap)
                val area = Size(this.size.width + gap * 2, this.size.height + gap * 2)
                drawArc(Ink.dark, 0f, 360f, false, corner, area, style = Stroke(wide + 6.dp.toPx()))
                drawArc(Ink.cream, 0f, 360f, false, corner, area, style = Stroke(wide))
                val full = meter()
                if (full > 0f) drawArc(Ink.green, -90f, 360f * full, false, corner, area, style = Stroke(wide, cap = StrokeCap.Round))
            }
            .puffy(colour, size / 2, pressed = { pressed }),
        contentAlignment = Alignment.Center,
    ) {
        Title(text, textSize, Modifier.offset { IntOffset(0, if (pressed) 1.dp.roundToPx() else -3.dp.roundToPx()) }, textColour, shadow = false)
    }
}

/** A round button with the picture of a gift. Without a gift it is an empty, faded place for one. */
@Composable
private fun GiftButton(item: Item, size: Dp, modifier: Modifier, onUse: () -> Unit) {
    val files = LocalContext.current.assets
    val picture = remember(item) {
        if (item == Item.NONE) null
        else files.open("icons/gift_${item.name.lowercase()}.png").use { BitmapFactory.decodeStream(it) }.asImageBitmap()
    }
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        RoundButton("", if (item == Item.NONE) Ink.faded else Ink.cream, size, 12.sp, label = if (item == Item.NONE) "No gift" else "Use ${item.name.lowercase()}") { if (it && item != Item.NONE) onUse() }
        if (picture != null) Image(picture, null, Modifier.size(size * 0.8f).offset(y = (-3).dp))
    }
}

/**
 * Everything for the right thumb, which rests on BOOST: the brake right beside it, the gift above it, and the punch
 * above the brake. Nothing reaches into the middle of the screen, where the kart is.
 */
@Composable
internal fun DriveButtons(game: RaceGame, modifier: Modifier) {
    Box(modifier.size(250.dp, 200.dp)) {
        RoundButton("HONK", Ink.pink, 50.dp, 12.sp, Modifier.align(Alignment.BottomStart).offset(y = (-8).dp)) { if (it) game.honk() }
        RoundButton("BRAKE", Ink.blue, 78.dp, 17.sp, Modifier.align(Alignment.BottomEnd).offset(x = (-116).dp), Ink.cream) { game.brake = it }
        RoundButton(
            if (game.fighting) "SLAP!" else if (game.plungerComes) "CATCH!" else "PUNCH",
            if (game.fighting) Ink.yellow else if (game.plungerComes) Ink.green else if (game.punchReady) Ink.red else Ink.faded,
            72.dp, 17.sp, Modifier.align(Alignment.TopEnd).offset(x = (-110).dp, y = 34.dp), if (game.fighting || game.plungerComes) Ink.dark else Ink.cream, label = "Punch",
        ) { if (it) game.punch() }
        // One button for all gifts: it shows the chosen one, and the badge on it goes on to the next.
        val gifts = game.gifts
        Box(Modifier.align(Alignment.TopEnd).offset(x = (-12).dp)) {
            GiftButton(gifts.getOrNull(game.chosenGift) ?: Item.NONE, 74.dp, Modifier) { game.useGift() }
            if (gifts.size > 1) RoundButton("+${gifts.size - 1}", Ink.yellow, 34.dp, 14.sp, Modifier.align(Alignment.TopStart).offset(x = (-16).dp, y = (-10).dp), label = "Next gift") { if (it) game.nextGift() }
        }
        RoundButton("BOOST", Ink.yellow, 96.dp, 23.sp, Modifier.align(Alignment.BottomEnd), meter = { game.meter }) { game.boost = it }
    }
}
