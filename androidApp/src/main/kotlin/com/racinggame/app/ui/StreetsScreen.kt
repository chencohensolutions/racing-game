package com.racinggame.app.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.racinggame.app.RaceGame
import com.racinggame.app.Streets
import com.racinggame.app.Streets.State
import racing.core.CityRoute

/** From "where am I" to a race around the block. */
@Composable
internal fun StreetsScreen(game: RaceGame) {
    val streets = game.streets
    val context = LocalContext.current
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { streets.start() }
    LaunchedEffect(Unit) { if (streets.mayLocate) streets.start() }

    fun putRight(fix: Streets.Fix) {
        val intent = when (fix) {
            Streets.Fix.PERMISSION -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
            Streets.Fix.LOCATION -> Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
        }
        try {
            context.startActivity(intent)
            streets.cancel()
        } catch (_: ActivityNotFoundException) {
            // The note still says what to turn on.
        }
    }

    Box(Modifier.fillMaxSize().background(Ink.dark.copy(alpha = 0.4f)).safeDrawingPadding().padding(16.dp), contentAlignment = Alignment.Center) {
        when (val state = streets.state) {
            is State.Ready -> Choice(game, state)
            else -> Column(Modifier.width(420.dp).verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Title("Race my streets", 42.sp, colour = Ink.yellow)
                StreetNote(
                    when (state) {
                        State.Locating -> "Finding where you are..."
                        State.Downloading -> "Getting your streets and shops..."
                        State.Building -> "Painting the houses..."
                        is State.Failed -> state.why
                        else -> "Race on the real streets around you. To get them, the game tells two map servers roughly where you are."
                    },
                )
                if (state is State.Idle) ToyButton("Find my streets", Ink.yellow, 26.sp) { if (streets.mayLocate) streets.start() else ask.launch(Streets.PERMISSIONS) }
                if (state is State.Failed) {
                    when (state.fix) {
                        Streets.Fix.PERMISSION -> ToyButton("Open permissions", Ink.yellow, 22.sp) { putRight(Streets.Fix.PERMISSION) }
                        Streets.Fix.LOCATION -> ToyButton("Turn on Location", Ink.yellow, 22.sp) { putRight(Streets.Fix.LOCATION) }
                        null -> ToyButton("Try again", Ink.yellow, 22.sp, onClick = streets::start)
                    }
                }
                ToyButton("Back", Ink.cream, 16.sp, onClick = game::goHome)
            }
        }
    }
}

@Composable
private fun Choice(game: RaceGame, state: State.Ready) {
    Row(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            PuffyBox(Modifier, Ink.cream, 24.dp, PaddingValues(12.dp)) { LapMap(state.route, Modifier.size(210.dp)) }
            Words("OpenFreeMap © OpenMapTiles\nData from OpenStreetMap\nPlaces: Overture Maps Foundation", 12.sp, colour = Ink.cream)
        }
        Column(Modifier.width(300.dp).verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            StreetNote("${state.route.realMetres} metres around\n${state.route.streets.take(3).joinToString(", ").ifEmpty { "your block" }}")
            ToyButton("Race", Ink.yellow, 30.sp, Modifier.fillMaxWidth()) { game.raceStreets(state.route) }
            if (state.routes.size > 1) ToyButton("Another route", Ink.pink, 20.sp, Modifier.fillMaxWidth(), onClick = game.streets::anotherRoute)
            ToyButton("Back", Ink.cream, 16.sp, onClick = game::goHome)
        }
    }
}

/** The lap seen from above with north up, and a dot where the player is. */
@Composable
private fun LapMap(route: CityRoute, modifier: Modifier) {
    Canvas(modifier) {
        val line = route.line
        val n = line.size / 2
        // The player is at 0, 0 and always in the picture.
        val left = minOf(0f, (0 until n).minOf { -line[it * 2] })
        val right = maxOf(0f, (0 until n).maxOf { -line[it * 2] })
        val bottom = minOf(0f, (0 until n).minOf { line[it * 2 + 1] })
        val top = maxOf(0f, (0 until n).maxOf { line[it * 2 + 1] })
        val edge = 12.dp.toPx()
        val scale = minOf((size.width - edge * 2) / (right - left), (size.height - edge * 2) / (top - bottom))
        // West is +x in the game, so x is turned around.
        fun place(x: Float, z: Float) = Offset(
            size.width / 2 + (-x - (left + right) / 2) * scale,
            size.height / 2 - (z - (top + bottom) / 2) * scale,
        )
        val path = Path()
        for (i in 0 until n) {
            val at = place(line[i * 2], line[i * 2 + 1])
            if (i == 0) path.moveTo(at.x, at.y) else path.lineTo(at.x, at.y)
        }
        path.close()
        drawPath(path, Ink.dark, style = Stroke(11.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawPath(path, Ink.yellow, style = Stroke(5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawCircle(Ink.dark, 9.dp.toPx(), place(0f, 0f))
        drawCircle(Ink.red, 6.dp.toPx(), place(0f, 0f))
    }
}

@Composable
private fun StreetNote(text: String) {
    PuffyBox(Modifier.fillMaxWidth(), Ink.cream, 20.dp, PaddingValues(16.dp, 10.dp)) { Words(text, 16.sp) }
}
