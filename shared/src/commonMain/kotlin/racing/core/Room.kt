package racing.core

/** A group of phones that race together, one race after another. Call [update] once for every drawn frame. */
sealed class Room(protected val track: Track) {
    /** Kart of the player on this phone. */
    abstract val me: Int

    /** How many people are in, this phone included. */
    abstract val people: Int

    /** The race that runs now, or null in the waiting room. It changes when a new race starts. */
    abstract val session: RaceSession?
    abstract val isOpen: Boolean

    abstract fun update()

    protected fun newRace(seed: Int, people: Int, racers: Int) = Race(track, racers, seed = seed, playerIds = (0 until people).toSet())

    companion object {
        const val KARTS = 8
        const val MAX_PEOPLE = 4
    }
}

class HostRoom(track: Track, private var nextSeed: Int) : Room(track) {
    private val guests = mutableListOf<Link>()
    private val greeted = mutableListOf<Link>()
    private var raceNumber = 0

    override val me get() = 0
    override val people get() = 1 + greeted.size

    private var wanted = KARTS

    /** How many karts race. The computer drives the ones without a person. Never fewer than the people who are in. */
    val racers: Int get() = maxOf(wanted, people)

    fun addRacer() {
        wanted = minOf(racers + 1, KARTS)
    }

    /** Down to only people. That choice stays when more of them come in. */
    fun removeRacer() {
        wanted = if (racers - 1 <= people) 0 else racers - 1
    }
    override var session: HostSession? = null; private set
    override val isOpen get() = true

    fun add(link: Link) {
        guests += link
    }

    /** Starts a race with everyone who is in now. */
    fun start() {
        raceNumber++
        nextSeed += 7919
        for ((i, link) in greeted.withIndex()) {
            val s = StateStream.writer()
            s.byte(Message.START.ordinal)
            s.int(raceNumber)
            s.int(nextSeed)
            s.byte(people)
            s.byte(racers)
            s.byte(i + 1)
            link.send(s.toBytes())
        }
        session = HostSession(newRace(nextSeed, people, racers), raceNumber, greeted.toList())
    }

    override fun update() {
        for (link in guests) while (true) {
            val message = link.receive() ?: break
            read(link, StateStream.reader(message))
        }
        val before = people
        greeted.removeAll { !it.isOpen }
        guests.removeAll { !it.isOpen }
        if (people != before) tellEveryone()
    }

    private fun read(link: Link, s: StateStream) {
        when (Message.entries.getOrNull(s.byte(0))) {
            Message.HELLO -> {
                val fits = s.int(0) == PROTOCOL && greeted.size < MAX_PEOPLE - 1
                if (fits && link !in greeted) greeted += link
                tellEveryone()
                if (!fits) lobby(link, 0)
            }
            Message.INPUT -> if (s.int(0) == raceNumber) session?.receive(link, s)
            else -> {}
        }
    }

    private fun tellEveryone() {
        for ((i, link) in greeted.withIndex()) lobby(link, i + 1)
    }

    private fun lobby(link: Link, kart: Int) {
        val s = StateStream.writer()
        s.byte(Message.LOBBY.ordinal)
        s.byte(people)
        s.byte(kart)
        link.send(s.toBytes())
    }
}

class GuestRoom(track: Track, private val host: Link) : Room(track) {
    private var raceNumber = 0

    override var me = 0; private set
    override var people = 0; private set
    override var session: GuestSession? = null; private set
    override val isOpen get() = host.isOpen && !refused

    /** True when the room is full, or the other phone has another version of the game. */
    var refused = false; private set

    init {
        val s = StateStream.writer()
        s.byte(Message.HELLO.ordinal)
        s.int(PROTOCOL)
        host.send(s.toBytes())
    }

    override fun update() {
        while (true) {
            val message = host.receive() ?: break
            read(StateStream.reader(message))
        }
    }

    private fun read(s: StateStream) {
        when (Message.entries.getOrNull(s.byte(0))) {
            Message.LOBBY -> {
                people = s.byte(0)
                val kart = s.byte(0)
                // During a race everyone keeps their kart, even when somebody leaves.
                if (session == null) me = kart
                if (kart == 0) refused = true
            }
            Message.START -> {
                raceNumber = s.int(0)
                val seed = s.int(0)
                people = s.byte(0)
                val racers = s.byte(0)
                me = s.byte(0)
                session = GuestSession(newRace(seed, people, racers), raceNumber, me, host)
            }
            Message.STATE -> if (s.int(0) == raceNumber) session?.receive(s)
            else -> {}
        }
    }
}
