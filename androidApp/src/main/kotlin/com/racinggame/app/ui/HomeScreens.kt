package com.racinggame.app.ui

import android.bluetooth.BluetoothAdapter
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.racinggame.app.Friends
import com.racinggame.app.NearbyPhones
import com.racinggame.app.NearbyPhones.Missing
import com.racinggame.app.RaceGame
import com.racinggame.app.Racers
import com.racinggame.app.Updates
import racing.core.Room

@Composable
internal fun Home(game: RaceGame) {
    val context = LocalContext.current
    val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
    ) {
        Title("Donut Hills", 58.sp, colour = Ink.yellow)
        ToyButton("Race", Ink.yellow, 30.sp, Modifier.width(260.dp), onClick = game::restart)
        ToyButton("Race my streets", Ink.green, 24.sp, Modifier.width(260.dp), onClick = game::openStreets)
        ToyButton("Race friends", Ink.pink, 24.sp, Modifier.width(260.dp), onClick = game::openFriends)
        Words("Version $version", 14.sp, colour = Ink.cream)
    }
    Box(Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp), contentAlignment = Alignment.BottomEnd) { UpdateCorner(game.updates) }
}

@Composable
private fun UpdateCorner(updates: Updates) {
    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        when (val state = updates.state) {
            Updates.State.UpToDate -> {}
            is Updates.State.Found -> ToyButton("Get version ${state.version}", Ink.green, 20.sp, onClick = updates::update)
            is Updates.State.Downloading -> UpdateNote("Getting version ${state.version}: ${state.percent}%")
            is Updates.State.Ready -> {
                UpdateNote("The game closes to update. Open it again after that.")
                ToyButton("Install version ${state.version}", Ink.green, 20.sp, onClick = updates::update)
            }
            is Updates.State.Installing -> UpdateNote("Installing version ${state.version}...")
            is Updates.State.Failed -> {
                UpdateNote(state.why)
                ToyButton("Try again", Ink.green, 20.sp, onClick = updates::update)
            }
        }
        ToyButton(if (updates.automatic) "Auto update: on" else "Auto update: off", if (updates.automatic) Ink.cream else Ink.faded, 16.sp, onClick = updates::changeAutomatic)
    }
}

@Composable
private fun UpdateNote(text: String) {
    PuffyBox(Modifier.widthIn(max = 190.dp), Ink.cream, 18.dp, PaddingValues(14.dp, 8.dp)) { Words(text, 14.sp) }
}

@Composable
internal fun FriendsScreen(game: RaceGame) {
    val friends = game.friends
    val context = LocalContext.current
    var afterwards by remember { mutableStateOf({}) }

    fun whenReady(action: () -> Unit) {
        val missing = NearbyPhones.missing(context)
        if (missing == null) action() else friends.needs(missing)
    }

    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { whenReady(afterwards) }

    fun start(action: () -> Unit) {
        afterwards = action
        // Android shows nothing when the player said no before. Then the screen offers the settings.
        if (NearbyPhones.missing(context) == Missing.PERMISSION) ask.launch(NearbyPhones.permissions) else whenReady(action)
    }

    fun putRight(missing: Missing) {
        val app = Uri.fromParts("package", context.packageName, null)
        val intent = when (missing) {
            Missing.PLAY_SERVICES -> Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=com.google.android.gms"))
            Missing.PERMISSION -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app)
            Missing.LOCATION -> Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
            Missing.BLUETOOTH -> Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)
        }
        try {
            context.startActivity(intent)
            friends.close()
        } catch (_: ActivityNotFoundException) {
            // The note still says what to turn on.
        }
    }

    Box(Modifier.fillMaxSize().background(Ink.dark.copy(alpha = 0.4f)).safeDrawingPadding().padding(16.dp), contentAlignment = Alignment.Center) {
        Column(Modifier.width(420.dp).verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            when (friends.step) {
                Friends.Step.CHOOSE -> {
                    Title("Race friends", 42.sp)
                    Note(friends.problem.ifEmpty { "Up to ${Room.MAX_PEOPLE} phones in the same room. No internet needed. One of you hosts, the others join." })
                    friends.missing?.let { missing ->
                        val label = when (missing) {
                            Missing.PLAY_SERVICES -> "Update it"
                            Missing.PERMISSION -> "Open permissions"
                            Missing.LOCATION -> "Turn on Location"
                            Missing.BLUETOOTH -> "Turn on Bluetooth"
                        }
                        ToyButton(label, Ink.yellow, 22.sp) { putRight(missing) }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        ToyButton("Host", Ink.yellow, 26.sp) { start(friends::host) }
                        ToyButton("Join", Ink.pink, 26.sp) { start(friends::search) }
                    }
                }
                Friends.Step.HOSTING -> {
                    Title(friends.roomName, 42.sp, colour = Ink.yellow)
                    Faces(friends.people)
                    RacersChoice(friends)
                    if (friends.people < 2) Note("Waiting for friends. They tap Join and pick \"${friends.roomName}\".")
                    else ToyButton("Start the race", Ink.yellow, 26.sp, onClick = friends::startRace)
                }
                Friends.Step.SEARCHING -> {
                    Title("Join a race", 42.sp)
                    if (friends.found.isEmpty()) Note(friends.problem.ifEmpty { "Looking for races close by. This can take a few seconds..." })
                    Column(Modifier.heightIn(max = 170.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (room in friends.found) ToyButton(room.name, Ink.pink, 24.sp, Modifier.fillMaxWidth()) { friends.join(room) }
                    }
                }
                Friends.Step.JOINING -> {
                    Title(friends.roomName, 42.sp, colour = Ink.yellow)
                    Note("Connecting...")
                }
                Friends.Step.JOINED -> {
                    Title(friends.roomName, 42.sp, colour = Ink.yellow)
                    Faces(friends.people)
                    Note("You're in! The host starts the race.")
                }
            }
            ToyButton("Back", Ink.cream, 16.sp) { if (friends.step == Friends.Step.CHOOSE) game.goHome() else friends.close() }
        }
    }
}

@Composable
private fun Note(text: String) {
    PuffyBox(Modifier.fillMaxWidth(), Ink.cream, 20.dp, PaddingValues(16.dp, 10.dp)) { Words(text, 16.sp) }
}

/** How many karts race: from only the people who are in, up to a full road. */
@Composable
private fun RacersChoice(friends: Friends) {
    val computers = friends.racers - friends.people
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        ToyButton("−", if (computers > 0) Ink.pink else Ink.faded, 24.sp) { friends.changeRacers(more = false) }
        PuffyBox(Modifier.width(250.dp), Ink.cream, 20.dp, PaddingValues(12.dp, 10.dp)) {
            Words(if (computers > 0) "${friends.racers} racers, $computers by computer" else "Only people", 16.sp)
        }
        ToyButton("+", if (friends.racers < Room.KARTS) Ink.pink else Ink.faded, 24.sp) { friends.changeRacers(more = true) }
    }
}

/** Who is in, as the animals they will drive. */
@Composable
private fun Faces(people: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        for (i in 0 until Room.MAX_PEOPLE) {
            val here = i < people
            PuffyBox(Modifier, if (here) Racers.all[i].colour else Ink.faded, 20.dp, PaddingValues(12.dp, 6.dp)) { Words(if (here) Racers.all[i].face else "?", 28.sp) }
        }
    }
}
