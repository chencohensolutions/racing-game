package com.racinggame.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.racinggame.app.ui.Ink
import com.racinggame.app.ui.PuffyBox
import com.racinggame.app.ui.ToyButton
import com.racinggame.app.ui.Words

@Composable
internal fun UpdateCorner(updates: Updates) {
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
