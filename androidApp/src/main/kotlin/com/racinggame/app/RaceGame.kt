package com.racinggame.app

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import racing.core.Award
import racing.core.Awards
import racing.core.CityRoute
import racing.core.EventType
import racing.core.GuestSession
import racing.core.Item
import racing.core.Kart
import racing.core.OutStage
import racing.core.Phase
import racing.core.Race
import racing.core.RaceSession
import racing.core.TrackLayout
import racing.core.Tracks
import racing.core.wrapAngle
import kotlin.math.atan2
import kotlin.math.ceil

/** A rectangle in pixels from the top left corner of the screen. */
class ScreenArea(val left: Int, val top: Int, val width: Int, val height: Int)

class RaceResult(val racer: Racer, val kart: Int, val award: Award)

/**
 * Connects the shared race to the screen: takes the controls, runs the race and keeps what the HUD shows.
 * Everything here runs on the main thread. HUD values change only when their text would change.
 */
class RaceGame(context: Context) {
    enum class Screen { HOME, FRIENDS, STREETS, RACE }

    private val donutHills = Tracks.donutHills()

    /** The track of [session]. The renderer starts again when it changes. */
    var layout by mutableStateOf(donutHills); private set

    /** What differs between the version from GitHub and the one from Google Play. */
    val edition = Edition(context)
    val friends = Friends(context, donutHills.track, edition.hosting)
    val streets = Streets(context)
    private var racesStarted = 1

    /** Behind the home screen the computer races alone. */
    var screen by mutableStateOf(Screen.HOME); private set

    /** Kart of the player on this phone. */
    var player = 0; private set
    var session = newSession(alone = true); private set
    val race: Race get() = session.race
    val playerKart: Kart get() = race.karts[player]

    // Controls, set by touch.
    var steer = 0f
    var boost = false
    var brake = false
    private var honk = false
    private var punch = false
    private var useSlot = -1

    // What the HUD shows.
    var place by mutableIntStateOf(race.karts.size); private set
    var lap by mutableIntStateOf(1); private set
    var meter by mutableFloatStateOf(0f); private set
    /** The gifts the player has gathered, oldest first. */
    var gifts by mutableStateOf(emptyList<Item>()); private set
    var plungerComes by mutableStateOf(false); private set
    var punchReady by mutableStateOf(true); private set

    /** The player's driver is in a fight with the driver next door, and every tap on the punch button is a slap. */
    var fighting by mutableStateOf(false); private set
    var banner by mutableStateOf(""); private set

    /** Water on the screen, from 1 to 0. */
    var wetness by mutableFloatStateOf(0f); private set

    /** The real street the player is on, in a race through real streets. */
    var street by mutableStateOf(""); private set

    /** In open streets: the last checkpoint, the direction of the next one (left is positive), and whether the player needs help. */
    var gate by mutableIntStateOf(0); private set
    var arrow by mutableFloatStateOf(0f); private set
    var lost by mutableStateOf(false); private set
    var mayGoBack by mutableStateOf(false); private set
    var mapTick by mutableIntStateOf(0); private set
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

    /** Which of the [gifts] is on the gift button now. The badge on the button goes on to the next one. */
    var chosenGift by mutableIntStateOf(0); private set

    /** Uses the gift that is on the button. */
    fun useGift() {
        if (chosenGift < gifts.size) useSlot = chosenGift
    }

    fun nextGift() {
        if (gifts.size > 1) chosenGift = (chosenGift + 1) % gifts.size
    }

    /** Back to the lap after a wrong turn. */
    fun goBack() {
        race.takeBack(playerKart)
        mayGoBack = false
        lost = false
    }

    fun pause() {
        if (results == null) paused = true
        boost = false
        brake = false
        steer = 0f
    }

    fun resume() {
        paused = false
    }

    /** A race with other phones can't stand still, so its menu opens over the running race. */
    val isOnline: Boolean get() = friends.room != null

    /** The host starts for everyone; alone, it is just a new race. */
    fun restart() {
        if (isOnline) friends.startRace() else begin(newSession(), 0)
    }

    fun goHome() {
        friends.close()
        streets.cancel()
        goTo(donutHills)
        begin(newSession(alone = true), 0)
        screen = Screen.HOME
    }

    fun openFriends() {
        screen = Screen.FRIENDS
    }

    fun openStreets() {
        screen = Screen.STREETS
    }

    fun raceStreets(route: CityRoute) {
        goTo(route.layout)
        begin(newSession(), 0)
    }

    private fun goTo(next: TrackLayout) {
        if (next === layout) return
        ready = false
        layout = next
    }

    private fun begin(next: RaceSession, kart: Int) {
        racesStarted++
        screen = Screen.RACE
        player = kart
        session = next
        results = null
        paused = false
        finishedFor = 0f
        banner = ""
        street = ""
        lost = false
        mayGoBack = false
        gate = 0
    }

    /** Called once for every drawn frame. Returns how far time moved, which is 0 while paused. */
    fun update(frameSeconds: Float): Float {
        if (!ready) return 0f
        followRoom()
        if (screen == Screen.RACE) {
            if (paused && !isOnline) return 0f
            if (steer != 0f) showSteeringHint = false
            session.setPlayerInput(player, steer, boost, honk, punch, useSlot = useSlot, brake = brake)
        }
        honk = false
        punch = false
        useSlot = -1
        session.advance(frameSeconds)
        readEvents()
        refreshHud(frameSeconds)
        return frameSeconds
    }

    /** Starts, and ends, races together with the other phones. */
    private fun followRoom() {
        val before = friends.room
        friends.update()
        val room = friends.room
        val next = room?.session
        if (next != null && next !== session) begin(next, room.me)
        // The other phone is gone.
        if (before != null && room == null && screen == Screen.RACE) {
            begin(newSession(alone = true), 0)
            screen = Screen.FRIENDS
        }
    }

    private fun readEvents() {
        val events = race.events
        for (i in 0 until events.size) {
            val type = events.type(i)
            val kart = events.kart(i)
            if (screen == Screen.RACE) when (type) {
                EventType.COUNTDOWN -> showBanner(ceil(race.countdown).toInt().coerceAtLeast(1).toString(), 1.1f)
                EventType.GO -> showBanner("GO!", 0.9f)
                EventType.LAP -> if (kart == player) {
                    showBanner(if (race.lapOf(playerKart) == race.laps) "Last lap!" else "Lap ${race.lapOf(playerKart)}", 1.5f)
                }
                EventType.CHECKPOINT -> if (kart == player && banner.isEmpty()) showBanner("Checkpoint!", 0.7f)
                EventType.SIGN_BROKEN -> if (kart == player && banner.isEmpty()) showBanner("Smash!", 0.6f)
                EventType.HONK -> if (kart == player && banner.isEmpty()) showBanner("HONK!", 0.6f)
                EventType.KNOCKOUT -> if (kart == player) showBanner("Bye, ${Racers.all[events.kart(i + 1)].name}!", 1.4f)
                EventType.BIG_AIR -> if (kart == player) showBanner("Big air!", 0.9f)
                EventType.STUCK -> if (kart == player) showBanner("Plunged!", 0.9f)
                EventType.CATCH -> if (kart == player) showBanner("Pinned it!", 0.9f)
                EventType.YANK -> if (kart == player) showBanner("Yanked!", 1.1f)
                EventType.NO_TARGET -> if (kart == player) showBanner("Nobody in reach", 0.8f)
                EventType.ANVIL -> if (kart == player) showBanner("Look up!", 0.9f)
                EventType.ANVIL_HIT -> if (kart == player) showBanner("Flattened!", 1.2f)
                EventType.RAINED -> if (kart == player) showBanner("Rain cloud!", 1f)
                EventType.BOUNCED -> if (kart == player) showBanner("Boing!", 0.8f)
                EventType.BUBBLE_POP -> if (kart == player) showBanner("Pop!", 0.7f)
                EventType.HYPNOTISED -> if (kart == player) showBanner("Left is right!", 1.4f)
                EventType.REMOTE -> if (kart == player) showBanner("Remote controlled!", 1.4f) else if (playerKart.steers == kart && playerKart.steering > 0f) showBanner("You steer ${Racers.all[kart].name}!", 1.4f)
                EventType.HOOKED -> if (kart == player) showBanner("Gift stolen!", 1f)
                EventType.IN_LOVE -> if (kart == player) showBanner("In love!", 1.4f)
                EventType.JACK -> if (kart == player) showBanner("Jack in the box!", 1.2f)
                EventType.LICKED -> if (kart == player) showBanner("Honk to shoo the dog!", 1.6f)
                EventType.DOG_HOME -> if (kart == player) showBanner("Good dog!", 0.8f)
                EventType.SPLASH -> if (kart == player) showBanner("Flushed!", 0.9f)
                EventType.PUNCH_HIT -> if (kart == player) showBanner("Ouch!", 0.7f)
                EventType.SWIRL -> if (kart == player) showBanner("Wheee!", 0.9f)
                EventType.OUT -> if (kart == player) showBanner("Shoved off!", 1.4f)
                EventType.FINISH -> if (kart == player) showBanner("Finish!", 2f)
                EventType.FIGHT_WON -> if (kart == player) showBanner("You won the fight!", 1.2f)
                EventType.FIGHT_LOST -> if (kart == player) showBanner("Slapped away!", 1.2f)
                else -> {}
            }
            onEvent?.invoke(type, kart)
        }
        events.clear()
    }

    private fun refreshHud(seconds: Float) {
        if (screen != Screen.RACE) {
            if (race.phase == Phase.FINISHED) session = newSession(alone = true)
            return
        }
        place = playerKart.place
        lap = race.lapOf(playerKart)
        layout.track.town?.let { town ->
            val kart = playerKart
            street = town.nameAt(kart.x, kart.z, kart.yaw).orEmpty()
            gate = if (kart.passed < 0) 0 else kart.passed % town.gates.size
            val isLost = !kart.finished && race.phase == Phase.RACING && !kart.isOut && race.time > 4f
            lost = isLost && (kart.astray || kart.lostFor > 2f)
            mayGoBack = isLost && kart.lostFor > 3f
            val at = town.gates[town.nextGate(kart)]
            arrow = wrapAngle(atan2(layout.track.x[at] - kart.x, layout.track.z[at] - kart.z) - kart.yaw)
            if (frames % 2 == 0) mapTick++
        }
        // A dog's tongue is as wet as a toilet.
        wetness = maxOf(playerKart.wetness, if (playerKart.licked > 0f) 0.8f else 0f)
        if (gifts.size != playerKart.giftCount || gifts.indices.any { gifts[it] != playerKart.gift(it) }) gifts = List(playerKart.giftCount) { playerKart.gift(it) }
        // With the chosen gift used up, the oldest one is next.
        if (chosenGift >= gifts.size) chosenGift = 0
        punchReady = playerKart.punchWait <= 0f
        fighting = playerKart.fighting
        if (fighting) {
            val rival = race.karts.getOrNull(playerKart.fightWith)
            showBanner("Tap SLAP!  ${playerKart.fightHits} : ${rival?.fightHits ?: 0}", 0.3f)
        }
        plungerComes = punchReady && race.weapons.plungerComesTo(playerKart)
        meter = (playerKart.boostMeter * 60).toInt() / 60f
        if (playerKart.outStage == OutStage.DRAGGING && banner.isEmpty()) showBanner("Hold BOOST to pull!", 0.3f)
        if (++frames % 8 == 0) progressTick++
        if ((session as? GuestSession)?.isWaiting == true) showBanner("Waiting for the host...", 0.3f)
        if (isOnline && playerKart.finished && race.phase != Phase.FINISHED && banner.isEmpty()) showBanner("Waiting for your friends", 0.3f)
        bannerTime -= seconds
        if (bannerTime <= 0f && banner.isNotEmpty()) banner = ""
        if (race.phase == Phase.FINISHED && results == null) {
            finishedFor += seconds
            if (finishedFor > 2f) {
                results = makeResults()
                friends.openAgain()
            }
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

    private fun newSession(alone: Boolean = false) =
        RaceSession(Race(layout.track, seed = 1 + racesStarted * 7919, playerIds = if (alone) emptySet() else setOf(0)))
}
