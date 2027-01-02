package com.racinggame.app.ui

import android.content.Context
import android.content.pm.PackageManager
import android.view.SurfaceView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.android.filament.Engine
import com.racinggame.app.RaceGame
import com.racinggame.app.RaceResult
import com.racinggame.app.Racers
import com.racinggame.app.ScreenArea
import com.racinggame.app.render.FrameStats
import com.racinggame.app.render.RaceRenderer
import racing.core.Award
import kotlin.math.roundToInt

@Composable
fun RaceScreen(game: RaceGame) {
    val stats = remember { FrameStats() }
    val context = LocalContext.current
    var vulkan by remember { mutableStateOf(false) }
    val canUseVulkan = remember { hasVulkan(context) }

    // Steering is on the left and buttons on the right in every language.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Box(Modifier.fillMaxSize()) {
            key(vulkan, game.layout) { RaceView(game, stats, if (vulkan) Engine.Backend.VULKAN else Engine.Backend.OPENGL) }
            val results = game.results
            when {
                !game.ready -> Title("Warming up the ducks...", 34.sp, Modifier.align(Alignment.Center))
                game.screen == RaceGame.Screen.HOME -> Home(game)
                game.screen == RaceGame.Screen.FRIENDS -> FriendsScreen(game)
                game.screen == RaceGame.Screen.STREETS -> StreetsScreen(game)
                results != null -> Results(game, results)
                game.paused -> PauseMenu(game, if (canUseVulkan) vulkan else null) { vulkan = it }
                else -> Hud(game)
            }
            Words(
                "${stats.text} ${if (vulkan) "Vulkan" else "OpenGL"} ${game.friends.connection}${if (game.layout.city == null) "" else " © OpenStreetMap"}", 11.sp,
                Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp)
                    .background(Ink.cream.copy(alpha = 0.6f)).padding(horizontal = 6.dp, vertical = 1.dp),
            )
        }
    }
    BackHandler(enabled = game.screen != RaceGame.Screen.HOME) {
        if (game.screen == RaceGame.Screen.RACE && !game.paused && game.results == null) game.pause() else game.goHome()
    }
}

private fun hasVulkan(context: Context): Boolean {
    val version11 = (1 shl 22) or (1 shl 12)
    return context.packageManager.hasSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_VERSION, version11)
}

/** The 3D picture. Filament draws into its own surface below the interface. */
@Composable
private fun RaceView(game: RaceGame, stats: FrameStats, backend: Engine.Backend) {
    val context = LocalContext.current
    val surface = remember { SurfaceView(context) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(Unit) {
        val renderer = RaceRenderer(context, surface, game, stats, backend)
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START) renderer.start()
            if (event == Lifecycle.Event.ON_STOP) renderer.stop()
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            renderer.destroy()
        }
    }
    AndroidView({ surface }, Modifier.fillMaxSize())
}

@Composable
private fun Hud(game: RaceGame) {
    WaterOnScreen(game)
    SteeringPad(game, Modifier.fillMaxHeight().fillMaxWidth(0.55f))
    Box(Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp)) {
        Row(Modifier.align(Alignment.TopStart), verticalAlignment = Alignment.Bottom) {
            Title(game.place.toString(), 62.sp, colour = if (game.place == 1) Ink.yellow else Ink.cream)
            Title(ordinal(game.place), 26.sp, Modifier.padding(bottom = 10.dp, start = 2.dp))
        }
        Title("Lap ${game.lap} of ${game.race.laps}", 21.sp, Modifier.align(Alignment.TopStart).padding(top = 70.dp))
        game.layout.track.town?.let { town ->
            Title("🏁 ${game.gate} of ${town.gates.size}", 16.sp, Modifier.align(Alignment.TopStart).padding(top = 98.dp))
            StreetMapView(game, town, Modifier.align(Alignment.TopStart).padding(top = 124.dp).size(112.dp))
            if (game.lost) WayBack(game, Modifier.align(Alignment.TopCenter).padding(top = 66.dp))
        }
        ProgressStrip(game, Modifier.align(Alignment.TopCenter))
        if (game.street.isNotEmpty()) PuffyBox(Modifier.align(Alignment.TopCenter).padding(top = 34.dp), Ink.blue, 12.dp, PaddingValues(14.dp, 3.dp)) {
            Words(game.street, 16.sp, colour = Ink.cream)
        }
        Mirror(game, Modifier.align(Alignment.TopEnd).padding(top = 60.dp, end = 4.dp))
        ToyButton("II", Ink.cream, 20.sp, Modifier.align(Alignment.TopEnd), onClick = game::pause)
        Title(game.banner, 50.sp, Modifier.align(Alignment.TopCenter).padding(top = 66.dp), Ink.yellow)
        if (game.showSteeringHint && !game.fighting) {
            PuffyBox(Modifier.align(Alignment.BottomStart).padding(bottom = 20.dp), Ink.cream, 24.dp, PaddingValues(16.dp, 10.dp)) {
                Words("Slide here to steer. Long turns fill BOOST, BRAKE stops.\nDrive through a bubble to take its gift. Tap a gift to use it.\nPUNCH just before a plunger hits you to pin it on the road.\nSide by side with a rival, the drivers fight: tap SLAP fast.", 15.sp)
            }
        }
        DriveButtons(game, Modifier.align(Alignment.BottomEnd).padding(end = 12.dp, bottom = 12.dp))
        MoreGifts(game, Modifier.align(Alignment.BottomEnd).padding(end = 226.dp, bottom = 157.dp))
        // Held, it stops the kart, and then rolls it back: for a missed checkpoint or a wall in front of the nose.
        RoundButton("BRAKE", Ink.blue, 70.dp, 15.sp, Modifier.align(Alignment.BottomEnd).padding(end = 232.dp, bottom = 14.dp), Ink.cream) { game.brake = it }
    }
}

/** Only the frame. The renderer draws the picture inside it. */
@Composable
private fun Mirror(game: RaceGame, modifier: Modifier) {
    DisposableEffect(game) { onDispose { game.mirror = null } }
    Box(
        modifier.size(150.dp, 42.dp)
            .onGloballyPositioned {
                val area = it.boundsInWindow()
                game.mirror = ScreenArea(area.left.roundToInt(), area.top.roundToInt(), area.width.roundToInt(), area.height.roundToInt())
            }
            .drawBehind {
                val line = 4.dp.toPx()
                val round = CornerRadius(10.dp.toPx())
                val at = Offset(-line / 2, -line / 2)
                val area = Size(size.width + line, size.height + line)
                drawRoundRect(Ink.dark, at, area, round, Stroke(line * 2.2f))
                drawRoundRect(Ink.pink, at, area, round, Stroke(line))
            },
    )
}

/** How far everyone is in the whole race. */
@Composable
private fun ProgressStrip(game: RaceGame, modifier: Modifier) {
    val width = 250.dp
        Box(modifier.size(width + 26.dp, 28.dp).drawBehind {
            val middle = size.height / 2
            val edge = 13.dp.toPx()
            drawLine(Ink.dark, Offset(edge, middle), Offset(size.width - edge, middle), 12.dp.toPx(), StrokeCap.Round)
            drawLine(Ink.cream, Offset(edge, middle), Offset(size.width - edge, middle), 6.dp.toPx(), StrokeCap.Round)
        }) {
            // The player last, so their face is on top.
            for (id in game.race.karts.indices.sortedBy { it == game.player }) {
                val racer = Racers.all[id]
                val size = if (id == game.player) 28.dp else 22.dp
                Box(
                    Modifier
                        .offset {
                            game.progressTick
                            val share = game.race.progressOf(game.race.karts[id])
                            IntOffset((width * share + 13.dp - size / 2).roundToPx(), (14.dp - size / 2).roundToPx())
                        }
                        .size(size)
                        .drawBehind {
                            drawCircle(if (game.race.isPlayer(id)) Ink.cream else Ink.dark)
                            drawCircle(racer.colour, this.size.width / 2 - 2.dp.toPx())
                        },
                    contentAlignment = Alignment.Center,
                ) { Words(racer.face, if (id == game.player) 15.sp else 12.sp) }
            }
        }
}

@Composable
private fun PauseMenu(game: RaceGame, vulkan: Boolean?, onVulkan: (Boolean) -> Unit) {
    var showLicences by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize().background(Ink.dark.copy(alpha = 0.55f)), contentAlignment = Alignment.Center) {
        if (showLicences) {
            Licences { showLicences = false }
            return@Box
        }
        Column(Modifier.width(300.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Title(if (game.isOnline) "Still racing!" else "Paused", 44.sp)
            ToyButton("Keep racing", Ink.yellow, 24.sp, Modifier.fillMaxWidth(), onClick = game::resume)
            if (!game.isOnline) ToyButton("Start over", Ink.cream, 20.sp, Modifier.fillMaxWidth(), onClick = game::restart)
            ToyButton(if (game.isOnline) "Leave the race" else "Home", Ink.cream, 20.sp, Modifier.fillMaxWidth(), onClick = game::goHome)
            if (vulkan != null && !game.isOnline) {
                val text = if (vulkan) "Draw with OpenGL" else "Draw with Vulkan"
                ToyButton(text, Ink.blue, 18.sp, Modifier.fillMaxWidth(), Ink.cream) { onVulkan(!vulkan) }
            }
            ToyButton("Licences", Ink.cream, 15.sp) { showLicences = true }
        }
    }
}

@Composable
private fun Results(game: RaceGame, results: List<RaceResult>) {
    Row(
        Modifier.fillMaxSize().background(Ink.dark.copy(alpha = 0.35f)).safeDrawingPadding().padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PuffyBox(Modifier.width(430.dp), Ink.cream, 28.dp, PaddingValues(18.dp, 12.dp)) {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                for ((i, result) in results.withIndex()) {
                    val you = result.kart == game.player
                    Row(
                        Modifier.fillMaxWidth().then(if (you) Modifier.puffy(Ink.yellow, 14.dp, 3.dp) else Modifier).padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Title("${i + 1}", 19.sp, Modifier.width(26.dp), Ink.dark, shadow = false)
                        Words(result.racer.face, 18.sp, Modifier.width(32.dp))
                        Words(if (you) "You" else result.racer.name, 16.sp, Modifier.width(110.dp))
                        Words(awardText(result.award), 14.sp)
                    }
                }
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
            val place = results.indexOfFirst { it.kart == game.player } + 1
            Title("$place${ordinal(place)}", 64.sp, colour = Ink.yellow)
            if (game.isOnline && !game.friends.isHost) Title("The host starts\nthe next race", 20.sp, lines = 2)
            else ToyButton("Rematch", Ink.yellow, 28.sp, onClick = game::restart)
            ToyButton(if (game.isOnline) "Leave" else "Home", Ink.cream, 18.sp, onClick = game::goHome)
        }
    }
}

@Composable
private fun Licences(onClose: () -> Unit) {
    val context = LocalContext.current
    val text = remember {
        val names = listOf("NOTICE.txt", "fredoka-OFL.txt", "rubik-OFL.txt", "Apache-2.0.txt")
        names.joinToString("\n\n") { name -> context.assets.open("licences/$name").bufferedReader().use { it.readText() } }
    }
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        PuffyBox(Modifier.weight(1f).fillMaxWidth(), Ink.cream, 24.dp, PaddingValues(18.dp, 14.dp)) {
            Words(text, 11.sp, Modifier.fillMaxSize().verticalScroll(rememberScrollState()))
        }
        ToyButton("Back", Ink.yellow, 18.sp, onClick = onClose)
    }
}

private fun ordinal(place: Int): String = when (place) {
    1 -> "st"
    2 -> "nd"
    3 -> "rd"
    else -> "th"
}

private fun awardText(award: Award): String = when (award) {
    Award.WINNER -> "Actually won"
    Award.BULLY -> "Shoves people off"
    Award.FOOD_FIGHTER -> "Plays with food"
    Award.MOST_HONKS -> "Honked at everyone"
    Award.WALL_HUGGER -> "Loves walls"
    Award.BUMPER_CAR -> "Bumper car"
    Award.DRIFT_ARTIST -> "Mostly sideways"
    Award.DROVE_BACKWARDS -> "Went the wrong way"
    Award.BEST_AT_BEING_LAST -> "Best at being last"
    Award.TRIED_HARD -> "Tried very hard"
}
