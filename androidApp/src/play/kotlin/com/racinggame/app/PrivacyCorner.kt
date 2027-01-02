package com.racinggame.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.racinggame.app.ui.Ink
import com.racinggame.app.ui.PuffyBox
import com.racinggame.app.ui.ToyButton
import com.racinggame.app.ui.Words

/** Google Play wants the privacy policy inside the game too. Keep it the same as the page that Play Console links to. */
@Composable
internal fun PrivacyCorner() {
    var open by remember { mutableStateOf(false) }
    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (open) PuffyBox(Modifier.width(380.dp), Ink.cream, 20.dp, PaddingValues(16.dp, 12.dp)) {
            Column(Modifier.heightIn(max = 210.dp).verticalScroll(rememberScrollState())) { Words(POLICY, 13.sp) }
        }
        ToyButton(if (open) "Close" else "Privacy", Ink.cream, 16.sp) { open = !open }
    }
}

private val POLICY = """
    Privacy policy of Donut Hills, by Scoot Over Games. 2 January 2027.

    The game has no accounts, no ads and no tracking. We have no server and receive nothing about you.

    Your location: only when you tap "Race my streets", the game reads your phone's location to find the streets around you. Your exact location stays on your phone. To get the map, the game asks for the map squares around you, each about 2 km wide or less. The requests go to OpenFreeMap (street map) and to Overture Maps data on Amazon Web Services (names of places). Like every website, they also see your internet address. The maps stay on your phone until the game replaces them. You can refuse location and still play everything else.

    Racing friends: phones close by find each other with Bluetooth and Wi-Fi, through Google Play services. They send each other a made-up race name and the moves in the race. Android may ask for location for this, but the game doesn't look at where you are.

    Buying: Google Play takes the payment for hosting. We never see your card. The phone remembers that you paid.

    Google's libraries for payments and for finding phones may send Google technical information about how they work. Google's privacy policy covers that: policies.google.com/privacy

    Deleting: removing the game removes everything it kept on your phone.

    Children: the game doesn't ask anyone for personal details.

    Questions: write to the email address on the game's Google Play page.
""".trimIndent()
