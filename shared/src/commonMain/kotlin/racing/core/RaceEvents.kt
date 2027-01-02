package racing.core

/**
 * KNOCKOUT names the kart that shoved a rival off the road, and the OUT right after it names the rival.
 * FIGHT_HIT names the driver who lands a slap in a fight between two karts, see [Fights].
 */
enum class EventType { COUNTDOWN, GO, DRIFT_START, DRIFT_BURST, BOOST_START, HONK, HONKED_AT, BUMP, WALL_HIT, SWIRL, PICK_UP, PUNCH, PUNCH_HIT, FIRE, STUCK, CATCH, DROP, SPLASH, KNOCKOUT, OUT, BIG_AIR, LAP, FINISH, CHECKPOINT, UNSTUCK, FIGHT_START, FIGHT_HIT, FIGHT_WON, FIGHT_LOST, YANK, NO_TARGET, POGO, UMBRELLA, ROCKET, ANVIL, ANVIL_HIT, RAINED, BOUNCED, BUBBLE, BUBBLE_POP, TUBA, HYPNOTISED, REMOTE, HOOKED, IN_LOVE, JACK, TORNADO, DOG, LICKED, DOG_HOME, SIGN_BROKEN }

/**
 * Things that happened since the view last looked, for sounds and effects.
 * The space is fixed so a race creates no garbage; if the view stops reading, new events are dropped.
 */
class RaceEvents(private val capacity: Int = 256) {
    private val types = Array(capacity) { EventType.GO }
    private val karts = IntArray(capacity)
    var size = 0; private set

    fun type(i: Int): EventType = types[i]
    fun kart(i: Int): Int = karts[i]
    fun clear() { size = 0 }

    /** Forgets everything after the first [keep] events. */
    internal fun cut(keep: Int) { size = minOf(size, keep) }

    internal fun add(type: EventType, kart: Int) {
        if (size == capacity) return
        types[size] = type
        karts[size] = kart
        size++
    }
}
