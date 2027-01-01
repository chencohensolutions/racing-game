package com.racinggame.app.ui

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
import com.racinggame.app.RaceGame
import com.racinggame.app.Racers
import racing.core.Room

@Composable
internal fun Home(game: RaceGame) {
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
    ) {
        Title("Donut Hills", 58.sp, colour = Ink.yellow)
        ToyButton("Race", Ink.yellow, 30.sp, Modifier.width(260.dp), onClick = game::restart)
        ToyButton("Race friends", Ink.pink, 24.sp, Modifier.width(260.dp), onClick = game::openFriends)
    }
}

@Composable
internal fun FriendsScreen(game: RaceGame) {
    val friends = game.friends
    val context = LocalContext.current
    var afterwards by remember { mutableStateOf({}) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { answers ->
        if (answers.values.all { it }) afterwards() else friends.notAllowed()
    }

    fun whenAllowed(action: () -> Unit) {
        if (NearbyPhones.isAllowed(context)) return action()
        afterwards = action
        ask.launch(NearbyPhones.permissions)
    }

    Box(Modifier.fillMaxSize().background(Ink.dark.copy(alpha = 0.4f)).safeDrawingPadding().padding(16.dp), contentAlignment = Alignment.Center) {
        Column(Modifier.width(420.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            when (friends.step) {
                Friends.Step.CHOOSE -> {
                    Title("Race friends", 42.sp)
                    Note(friends.problem.ifEmpty { "Up to ${Room.MAX_PEOPLE} phones in the same room. No internet needed. One of you hosts, the others join." })
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        ToyButton("Host", Ink.yellow, 26.sp) { whenAllowed(friends::host) }
                        ToyButton("Join", Ink.pink, 26.sp) { whenAllowed(friends::search) }
                    }
                }
                Friends.Step.HOSTING -> {
                    Title(friends.roomName, 42.sp, colour = Ink.yellow)
                    Faces(friends.people)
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
