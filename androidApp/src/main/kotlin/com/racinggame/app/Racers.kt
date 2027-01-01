package com.racinggame.app

import androidx.compose.ui.graphics.Color

/** Name, face and kart colour for the HUD. The order matches kart_0.glb to kart_7.glb. */
class Racer(val name: String, val face: String, val colour: Color)

object Racers {
    val all = listOf(
        Racer("Sir Quacks", "🦆", Color(0xFFEF3A34)),
        Racer("Hamlet", "🐷", Color(0xFF14B5BD)),
        Racer("Croaky", "🐸", Color(0xFF8E44CE)),
        Racer("Moo-na", "🐮", Color(0xFFFFC31F)),
        Racer("Quackers", "🦆", Color(0xFF2B7CEE)),
        Racer("Oinkers", "🐷", Color(0xFFFF7A1A)),
        Racer("Hopkins", "🐸", Color(0xFFFF8FB2)),
        Racer("Beefy", "🐮", Color(0xFF3FAE5A)),
    )
}
