package com.racinggame.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import racing.core.Award
import racing.core.Awards
import racing.core.EventType
import racing.core.Item
import racing.core.Kart
import racing.core.OutStage
import racing.core.Phase
import racing.core.Race
import racing.core.RaceSession
import racing.core.Tracks
import kotlin.math.ceil

/** A rectangle in pixels from the top left corner of the screen. */
class ScreenArea(val left: Int, val top: Int, val width: Int, val height: Int)

class RaceResult(val racer: Racer, val kart: Int, val award: Award)

/**
 * Connects the shared race to the screen: takes the controls, runs the race and keeps what the HUD shows.
 * Everything here runs on the main thread. HUD values change only when their text would change.
 */
class RaceGame {
    val layout = Tracks.donutHills()
    val player = 0
    private var racesStarted = 1

    var session = newSession(); private set
    val race: Race get() = session.race
    val playerKart: Kart get() = race.karts[player]

    // Controls, set by touch.
    var steer = 0f
    var boost = false
    private var honk = false
    private var punch = false
    private var useItem = false

    // What the HUD shows.
    var place by mutableIntStateOf(race.karts.size); private set
    var lap by mutableIntStateOf(1); private set
    var meter by mutableFloatStateOf(0f); private set
    var item by mutableStateOf(Item.NONE); private set
    var itemUses by mutableIntStateOf(0); private set
    var punchReady by mutableStateOf(true); private set
    var banner by mutableStateOf(""); private set
    var progressTick by mutableIntStateOf(0); private set
    var paused by mutableStateOf(false); private set
    var results by mutableStateOf<List<RaceResult>?>(null); private set
    var showSteeringHint by mutableStateOf(true); private set

    /** False while the 3D picture is being prepared. The race stands still until then. */
    var ready by mutableStateOf(false)

    /** Where the rear-view mirror is on the screen, or null while it is hidden. */
    var mirror: ScreenArea? = null

    /** Hears every race event once, just before it is forgotten. */
    var onEvent: ((EventType, Int) -> Unit)? = null

    private var bannerTime = 0f
    private var finishedFor = 0f
    private var frames = 0

    fun honk() {
        honk = true
    }

    fun punch() {
        punch = true
    }

    fun useItem() {
        useItem = true
    }

    fun pause() {
        if (results == null) paused = true
        boost = false
        steer = 0f
    }

    fun resume() {
        paused = false
    }

    fun restart() {
        racesStarted++
        session = newSession()
        results = null
        paused = false
        finishedFor = 0f
        banner = ""
    }

    /** Called once for every drawn frame. Returns how far time moved, which is 0 while paused. */
    fun update(frameSeconds: Float): Float {
        if (paused || !ready) return 0f
        if (steer != 0f) showSteeringHint = false
        session.setPlayerInput(player, steer, boost, honk, punch, useItem)
        honk = false
        punch = false
        useItem = false
        session.advance(frameSeconds)
        readEvents()
        refreshHud(frameSeconds)
        return frameSeconds
    }

    private fun readEvents() {
        val events = race.events
        for (i in 0 until events.size) {
            val type = events.type(i)
            val kart = events.kart(i)
            when (type) {
                EventType.COUNTDOWN -> showBanner(ceil(race.countdown).toInt().coerceAtLeast(1).toString(), 1.1f)
                EventType.GO -> showBanner("GO!", 0.9f)
                EventType.LAP -> if (kart == player) {
                    showBanner(if (race.lapOf(playerKart) == race.laps) "Last lap!" else "Lap ${race.lapOf(playerKart)}", 1.5f)
                }
                EventType.HONK -> if (kart == player && banner.isEmpty()) showBanner("HONK!", 0.6f)
                EventType.KNOCKOUT -> if (kart == player) showBanner("Bye, ${Racers.all[events.kart(i + 1)].name}!", 1.4f)
                EventType.BIG_AIR -> if (kart == player) showBanner("Big air!", 0.9f)
                EventType.SPLAT -> if (kart == player) showBanner("Splat!", 0.9f)
                EventType.SLIP -> if (kart == player) showBanner("Grease!", 0.9f)
                EventType.PUNCH_HIT -> if (kart == player) showBanner("Ouch!", 0.7f)
                EventType.SWIRL -> if (kart == player) showBanner("Wheee!", 0.9f)
                EventType.OUT -> if (kart == player) showBanner("Shoved off!", 1.4f)
                EventType.FINISH -> if (kart == player) showBanner("Finish!", 2f)
                else -> {}
            }
            onEvent?.invoke(type, kart)
        }
        events.clear()
    }

    private fun refreshHud(seconds: Float) {
        place = playerKart.place
        lap = race.lapOf(playerKart)
        item = playerKart.item
        itemUses = playerKart.itemUses
        punchReady = playerKart.punchWait <= 0f
        meter = (playerKart.boostMeter * 60).toInt() / 60f
        if (playerKart.outStage == OutStage.DRAGGING && banner.isEmpty()) showBanner("Hold BOOST to pull!", 0.3f)
        if (++frames % 8 == 0) progressTick++
        bannerTime -= seconds
        if (bannerTime <= 0f && banner.isNotEmpty()) banner = ""
        if (race.phase == Phase.FINISHED && results == null) {
            finishedFor += seconds
            if (finishedFor > 2f) results = makeResults()
        }
    }

    private fun makeResults(): List<RaceResult> {
        val awards = Awards.give(race)
        return (1..race.karts.size).map { place ->
            val id = race.kartInPlace(place).id
            RaceResult(Racers.all[id], id, awards[id])
        }
    }

    private fun showBanner(text: String, seconds: Float) {
        banner = text
        bannerTime = seconds
    }

    private fun newSession() = RaceSession(Race(layout.track, seed = 1 + racesStarted * 7919))
}
