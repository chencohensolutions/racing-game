package com.racinggame.app

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import racing.core.GuestRoom
import racing.core.HostRoom
import racing.core.Link
import racing.core.Room
import racing.core.Track
import kotlin.random.Random

/** Getting a few phones into one race. Holds what the friends screens show. */
class Friends internal constructor(context: Context, private val track: Track, val hosting: Hosting) {
    enum class Step { CHOOSE, UNLOCK, HOSTING, SEARCHING, JOINING, JOINED }

    class FoundRoom(val name: String, internal val phone: Any)

    private val phones = NearbyPhones(context.applicationContext)

    var step by mutableStateOf(Step.CHOOSE); private set
    var problem by mutableStateOf(""); private set

    /** What the player can put right with one button, when that is the [problem]. */
    internal var missing by mutableStateOf<NearbyPhones.Missing?>(null); private set
    var found by mutableStateOf<List<FoundRoom>>(emptyList()); private set
    var people by mutableIntStateOf(1); private set
    var racers by mutableIntStateOf(Room.KARTS); private set
    var roomName by mutableStateOf(""); private set

    var room: Room? = null; private set
    val isHost: Boolean get() = room is HostRoom

    /** For the line with the frame rate. */
    val connection: String get() = phones.speed

    /** Shows what hosting costs. Joining is free. */
    fun offerHosting() {
        close()
        step = Step.UNLOCK
        hosting.refresh()
    }

    fun host() {
        if (!hosting.isUnlocked) return offerHosting()
        close()
        roomName = "${FUNNY.random()} ${FOOD.random()}"
        room = HostRoom(track, Random.nextInt(1, 1_000_000))
        step = Step.HOSTING
        phones.host(roomName, listener)
    }

    fun search() {
        close()
        step = Step.SEARCHING
        phones.search(listener)
    }

    fun join(choice: FoundRoom) {
        problem = ""
        roomName = choice.name
        step = Step.JOINING
        phones.join(choice.phone as NearbyPhones.Found)
    }

    /** One computer driver more or less. Only the host can do this. */
    fun changeRacers(more: Boolean) {
        val room = room as? HostRoom ?: return
        if (more) room.addRacer() else room.removeRacer()
        racers = room.racers
    }

    /** Only the host can do this. */
    fun startRace() {
        (room as? HostRoom)?.start()
        // Looking for more phones disturbs the connection during a race.
        phones.stopHosting()
    }

    /** After a race, lets more friends in. */
    fun openAgain() {
        if (isHost) phones.host(roomName, listener)
    }

    fun close(why: String = "") {
        phones.stop()
        room = null
        step = Step.CHOOSE
        problem = why
        missing = null
        found = emptyList()
        people = 1
    }

    /** Once for every drawn frame. */
    fun update() {
        val room = room ?: return
        room.update()
        people = room.people
        if (room is HostRoom) racers = room.racers
        if (room.isOpen) return
        close(if ((room as? GuestRoom)?.refused == true) "That race is full, or one of you needs to update the game." else "The other phone left.")
    }

    internal fun needs(missing: NearbyPhones.Missing) {
        close(
            when (missing) {
                NearbyPhones.Missing.PLAY_SERVICES -> "Racing friends needs a newer Google Play services on this phone."
                NearbyPhones.Missing.PERMISSION -> "Phones can't find each other until you allow it in this game's permissions."
                NearbyPhones.Missing.LOCATION -> "Turn on Location. This Android version needs it to find phones close by. Racing friends doesn't look at where you are."
                NearbyPhones.Missing.BLUETOOTH -> "Turn on Bluetooth, so phones can find each other."
            },
        )
        this.missing = missing
    }

    private val listener = object : NearbyPhones.Listener {
        override fun onFound(rooms: List<NearbyPhones.Found>) {
            found = rooms.map { FoundRoom(it.name, it) }
        }

        override fun onConnected(link: Link) {
            val current = room
            if (current is HostRoom) current.add(link)
            else {
                room = GuestRoom(track, link)
                step = Step.JOINED
            }
        }

        override fun onProblem(problem: NearbyPhones.Problem, code: Int?) {
            if (step == Step.HOSTING || step == Step.SEARCHING) close("Can't look for phones. Turn Bluetooth and Wi-Fi off and on, then try again. (Code ${code ?: "unknown"})")
            else if (step == Step.JOINING) {
                search()
                this@Friends.problem = "That didn't work. Try again. (Code ${code ?: "unknown"})"
            }
        }
    }

    private companion object {
        val FUNNY = listOf("Wobbly", "Sneaky", "Grumpy", "Bouncy", "Dizzy", "Sticky", "Turbo", "Fluffy")
        val FOOD = listOf("Waffle", "Pickle", "Donut", "Noodle", "Banana", "Muffin", "Taco", "Pancake")
    }
}
