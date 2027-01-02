package racing.core

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * A connection to one other phone. It keeps the order and loses nothing. How it works, over Bluetooth, Wi-Fi or
 * the internet, is up to each phone's app. Everything is called from one thread.
 */
interface Link {
    val isOpen: Boolean
    fun send(message: ByteArray)

    /** The next message that came in, or null. */
    fun receive(): ByteArray?
}

internal enum class Message { HELLO, LOBBY, START, INPUT, STATE }

internal const val PROTOCOL = 9

/** What one player did in one step, small enough to send 60 times a second. */
internal class InputLog {
    private val ticks = IntArray(SIZE) { -1 }
    private val steers = ByteArray(SIZE)
    private val buttons = ByteArray(SIZE)
    var newest = -1; private set

    fun put(tick: Int, steer: Int, button: Int) {
        val k = tick and (SIZE - 1)
        ticks[k] = tick
        steers[k] = steer.toByte()
        buttons[k] = button.toByte()
        newest = maxOf(newest, tick)
    }

    fun put(tick: Int, input: KartInput) {
        var button = 0
        if (input.boost) button = button or 1
        if (input.honk) button = button or 2
        if (input.punch) button = button or 4
        if (input.brake) button = button or 8
        button = button or ((input.useSlot + 1) shl 4)
        put(tick, (input.steer * 100).roundToInt(), button)
    }

    fun has(tick: Int) = tick >= 0 && ticks[tick and (SIZE - 1)] == tick

    fun steer(tick: Int): Int = steers[tick and (SIZE - 1)].toInt()
    fun button(tick: Int): Int = buttons[tick and (SIZE - 1)].toInt()

    fun read(tick: Int, into: KartInput) {
        val button = button(tick)
        into.set(steer(tick) / 100f, button and 1 != 0, button and 2 != 0)
        into.punch = button and 4 != 0
        into.brake = button and 8 != 0
        into.useSlot = ((button and 0xf0) shr 4) - 1
    }

    private companion object {
        const val SIZE = 256
    }
}

/** The phone that runs the real race. Guests send their controls and get the state of the race back. */
class HostSession internal constructor(race: Race, private val raceNumber: Int, guests: List<Link>) : RaceSession(race) {
    private class Guest(val kart: Int, val link: Link) {
        val log = InputLog()
        val news = mutableListOf<Int>()
        var lateTaps = 0
        var seen = 0
        var quietFor = 0
        val latest = KartInput()
    }

    private val guests = guests.mapIndexed { i, link -> Guest(i + 1, link) }
    private var tick = 0

    override fun oneStep() {
        tick++
        for (guest in guests) useControls(guest)
        val eventsBefore = race.events.size
        super.oneStep()
        for (i in eventsBefore until race.events.size) {
            val packed = race.events.type(i).ordinal * 256 + race.events.kart(i) + 1
            for (guest in guests) guest.news += packed
        }
        if (tick % STATE_EVERY == 0) sendState()
    }

    private fun useControls(guest: Guest) {
        guest.quietFor++
        val here = guest.link.isOpen && guest.quietFor < GONE_AFTER
        if (here != race.isPlayer(guest.kart)) race.setPlayer(guest.kart, here)
        if (!here) return
        val input = guest.latest
        if (guest.log.has(tick)) guest.log.read(tick, input) else input.clearTaps()
        // A tap that came too late for its own step still counts.
        if (guest.lateTaps and 2 != 0) input.honk = true
        if (guest.lateTaps and 4 != 0) input.punch = true
        if (guest.lateTaps and 0xf0 != 0) input.useSlot = ((guest.lateTaps and 0xf0) shr 4) - 1
        guest.lateTaps = 0
        race.inputs[guest.kart].copyFrom(input)
    }

    internal fun receive(from: Link, s: StateStream) {
        val guest = guests.firstOrNull { it.link === from } ?: return
        guest.quietFor = 0
        guest.seen = s.int(0)
        val first = s.int(0)
        val count = s.byte(0)
        for (t in first until first + count) {
            val steer = s.byte(0)
            val button = s.byte(0)
            if (t > tick + 200) continue
            guest.log.put(t, steer, button)
            if (t > tick) continue
            // Taps add up. Of the gifts, the last one that was tapped counts.
            guest.lateTaps = (guest.lateTaps or button) and 0x0f or (if (button and 0xf0 != 0) button and 0xf0 else guest.lateTaps and 0xf0)
            guest.latest.set(steer / 100f, button and 1 != 0, false)
            guest.latest.brake = button and 8 != 0
        }
    }

    private fun sendState() {
        var body: ByteArray? = null
        for (guest in guests) {
            // A slow connection gets fewer states instead of older and older ones.
            if (!guest.link.isOpen || tick - guest.seen > MAX_UNSEEN && tick % SLOW_STATE_EVERY != 0) continue
            val state = body ?: StateStream.writer().also { race.sync(it) }.toBytes().also { body = it }
            val head = StateStream.writer()
            head.byte(Message.STATE.ordinal)
            head.int(raceNumber)
            head.int(tick)
            head.byte((guest.log.newest - tick).coerceIn(-100, 100))
            head.byte(minOf(guest.news.size, 100))
            for (packed in guest.news.take(100)) head.int(packed)
            guest.news.clear()
            guest.link.send(head.toBytes() + state)
        }
    }

    private companion object {
        const val STATE_EVERY = 3
        const val MAX_UNSEEN = 30
        const val SLOW_STATE_EVERY = 30
        const val GONE_AFTER = 120
    }
}

/**
 * A race that runs on another phone. This phone runs the same race a moment ahead, so the own kart reacts at once.
 * When the real state comes in, it goes back to that moment, and replays the own controls since then.
 */
class GuestSession internal constructor(race: Race, private val raceNumber: Int, private val me: Int, private val host: Link) : RaceSession(race) {
    private val log = InputLog()
    private var tick = 0
    private var hostTick = -1
    private var sent = 0
    private var spare = 0
    private val news = mutableListOf<Int>()

    // How far each kart is still drawn from where it really is, so corrections are never a jump.
    private val offX = FloatArray(race.karts.size)
    private val offY = FloatArray(race.karts.size)
    private val offZ = FloatArray(race.karts.size)
    private val offYaw = FloatArray(race.karts.size)

    /** True while nothing comes from the host. */
    val isWaiting: Boolean get() = hostTick < 0 || tick - hostTick >= MAX_AHEAD

    /** How many steps this phone runs ahead of the last thing it heard, for the test display. */
    val ahead: Int get() = tick - hostTick

    override fun advance(frameSeconds: Float) {
        if (!isWaiting) {
            // Run a little faster or slower, so the controls reach the host just in time.
            val rate = 1f + ((WANTED_SPARE - spare) * 0.02f).coerceIn(-0.15f, 0.15f)
            waiting += frameSeconds.coerceIn(0f, MAX_FRAME) * rate
            while (waiting >= Race.STEP && !isWaiting) {
                remember()
                oneStep()
                waiting -= Race.STEP
            }
            waiting = waiting.coerceIn(0f, Race.STEP)
        }
        blend(waiting / Race.STEP)
        val fade = maxOf(0f, 1f - 9f * frameSeconds)
        for (i in poses.indices) {
            offX[i] *= fade
            offY[i] *= fade
            offZ[i] *= fade
            offYaw[i] *= fade
        }
        showOffsets()
        for (packed in news) race.events.add(EventType.entries[packed / 256], packed % 256 - 1)
        news.clear()
    }

    override fun oneStep() {
        tick++
        log.put(tick, controls)
        controls.clearTaps()
        replay(tick)
        if (tick - sent >= SEND_EVERY) sendControls()
    }

    private fun replay(t: Int) {
        if (log.has(t)) log.read(t, race.inputs[me])
        val before = race.events.size
        race.step()
        // The host says what really happened.
        race.events.cut(before)
        for (input in race.inputs) input.clearTaps()
    }

    private fun sendControls() {
        val s = StateStream.writer()
        s.byte(Message.INPUT.ordinal)
        s.int(raceNumber)
        s.int(hostTick)
        s.int(sent + 1)
        val count = minOf(tick - sent, 100)
        s.byte(count)
        for (t in sent + 1..sent + count) {
            s.byte(if (log.has(t)) log.steer(t) else 0)
            s.byte(if (log.has(t)) log.button(t) else 0)
        }
        sent = tick
        host.send(s.toBytes())
    }

    internal fun receive(s: StateStream) {
        val newTick = s.int(0)
        spare = s.byte(0)
        repeat(s.byte(0)) { news += s.int(0) }
        val first = hostTick < 0
        for (i in poses.indices) {
            offX[i] = poses[i].x
            offY[i] = poses[i].y
            offZ[i] = poses[i].z
            offYaw[i] = poses[i].yaw
        }
        race.sync(s)
        hostTick = newTick
        if (first || newTick >= tick || spare < -TOO_LATE) {
            // Just joined, or far behind after a pause: start again a little ahead of the host.
            tick = newTick + FIRST_AHEAD
            sent = tick
            spare = WANTED_SPARE
        }
        remember()
        for (t in newTick + 1..tick) {
            if (t == tick) remember()
            replay(t)
        }
        blend(waiting / Race.STEP)
        for (i in poses.indices) {
            offX[i] -= poses[i].x
            offY[i] -= poses[i].y
            offZ[i] -= poses[i].z
            offYaw[i] = wrapAngle(offYaw[i] - poses[i].yaw)
            if (first || abs(offX[i]) + abs(offZ[i]) > JUMP) {
                offX[i] = 0f
                offY[i] = 0f
                offZ[i] = 0f
                offYaw[i] = 0f
            }
        }
        showOffsets()
    }

    private fun showOffsets() {
        for (i in poses.indices) {
            val pose = poses[i]
            pose.x += offX[i]
            pose.y += offY[i]
            pose.z += offZ[i]
            pose.yaw = wrapAngle(pose.yaw + offYaw[i])
        }
    }

    private companion object {
        const val SEND_EVERY = 2
        const val WANTED_SPARE = 4
        const val FIRST_AHEAD = 6
        const val TOO_LATE = 40
        const val MAX_AHEAD = 60
        const val JUMP = 8f
    }
}
