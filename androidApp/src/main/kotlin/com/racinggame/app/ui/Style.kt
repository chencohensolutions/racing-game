package com.racinggame.app.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import com.racinggame.app.R

internal object Ink {
    val dark = Color(0xFF2B2140)
    val cream = Color(0xFFFFF8EA)
    val yellow = Color(0xFFFFC933)
    val red = Color(0xFFFF4B3E)
    val blue = Color(0xFF2E9BFF)
    val green = Color(0xFF4CC94A)
    val faded = Color(0xFFB9B3C6)
    val pink = Color(0xFFFF8FC0)
}

@OptIn(ExperimentalTextApi::class)
private fun family(file: Int, weight: Int) =
    FontFamily(Font(file, FontWeight(weight), variationSettings = FontVariation.Settings(FontVariation.weight(weight))))

private val titleFont = family(R.font.fredoka, 700)
private val textFont = family(R.font.rubik, 500)

/** Big, round words with a dark shadow so they read on top of the race. */
@Composable
internal fun Title(text: String, size: TextUnit, modifier: Modifier = Modifier, colour: Color = Ink.cream, shadow: Boolean = true, lines: Int = 1) {
    BasicText(
        text, modifier, maxLines = lines,
        style = TextStyle(
            color = colour, fontSize = size, fontFamily = titleFont,
            shadow = if (shadow) Shadow(Ink.dark, Offset(0f, 7f), 3f) else null,
        ),
    )
}

@Composable
internal fun Words(text: String, size: TextUnit, modifier: Modifier = Modifier, colour: Color = Ink.dark) {
    BasicText(text, modifier, style = TextStyle(color = colour, fontSize = size, fontFamily = textFont))
}

/** The look of everything in the interface: a dark outline around a puffy shape with a thick lower lip. */
internal fun Modifier.puffy(colour: Color, radius: Dp, lip: Dp = 6.dp, pressed: () -> Boolean = { false }): Modifier = drawBehind {
    val line = 3.dp.toPx()
    val lipSize = lip.toPx()
    val down = if (pressed()) lipSize * 0.7f else 0f
    val round = CornerRadius(radius.toPx())
    val inner = CornerRadius((radius.toPx() - line).coerceAtLeast(0f))
    drawRoundRect(Ink.dark, Offset(0f, down), Size(size.width, size.height - down), round)
    drawRoundRect(
        lerp(colour, Ink.dark, 0.28f), Offset(line, line + down),
        Size(size.width - line * 2, size.height - line * 2 - down), inner,
    )
    drawRoundRect(colour, Offset(line, line + down), Size(size.width - line * 2, size.height - line * 2 - lipSize), inner)
    drawRoundRect(
        Color.White.copy(alpha = 0.35f), Offset(line + radius.toPx() * 0.6f, line * 2.2f + down),
        Size((size.width - line * 2 - radius.toPx() * 1.2f).coerceAtLeast(0f), line), CornerRadius(line),
    )
}

@Composable
internal fun ToyButton(
    text: String, colour: Color, size: TextUnit, modifier: Modifier = Modifier, textColour: Color = Ink.dark, onClick: () -> Unit,
) {
    var pressed by remember { mutableStateOf(false) }
    PuffyBox(
        modifier
            .semantics { role = Role.Button; onClick(text) { onClick(); true } }
            .pointerInput(onClick) {
                awaitEachGesture {
                    awaitFirstDown()
                    pressed = true
                    val up = waitForUpOrCancellation()
                    pressed = false
                    if (up != null) onClick()
                }
            },
        colour, 24.dp, PaddingValues(horizontal = 24.dp, vertical = 10.dp), { pressed },
    ) { Title(text, size, colour = textColour, shadow = false) }
}

@Composable
internal fun PuffyBox(
    modifier: Modifier, colour: Color, radius: Dp, padding: PaddingValues, pressed: () -> Boolean = { false }, content: @Composable BoxScope.() -> Unit,
) {
    Box(modifier.puffy(colour, radius, pressed = pressed), contentAlignment = Alignment.Center) {
        Box(
            Modifier.padding(bottom = 5.dp).padding(padding).offset { IntOffset(0, if (pressed()) 4.dp.roundToPx() else 0) },
            content = content,
        )
    }
}
