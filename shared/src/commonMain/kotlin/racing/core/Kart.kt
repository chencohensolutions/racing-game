package racing.core

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt

/** What a driver asks for in one step. The same for a player, a computer driver and, later, a remote phone. */
class KartInput {
    /** -1 is full left, 1 is full right. */
    var steer = 0f
    var boost = false

    /** Held down: the kart slows to a stop, and then rolls backwards. */
    var brake = false
    var honk = false
    var punch = false

    /** Which of the gathered gifts to use now, counted from 0, or -1. */
    var useSlot = -1

    /** Uses the oldest gift. */
    var useItem: Boolean
        get() = useSlot == 0
        set(value) { useSlot = if (value) 0 else -1 }

    internal fun copyFrom(other: KartInput) {
        set(other.steer, other.boost, other.honk)
        brake = other.brake
        punch = other.punch
        useSlot = other.useSlot
    }

    internal fun clearTaps() {
        honk = false
        punch = false
        useSlot = -1
    }

    /** Only what is held down. Taps belong to one step. */
    internal fun sync(s: StateStream) {
        steer = s.float(steer)
        boost = s.flag(boost)
        brake = s.flag(brake)
    }

    fun set(steer: Float, boost: Boolean, honk: Boolean) {
        this.steer = steer.coerceIn(-1f, 1f)
        this.boost = boost
        this.honk = honk
    }
}

/**
 * What happens to a kart that was pushed off the road and tips over: it tumbles until it lies still. On its wheels it drives
 * on. Otherwise the driver climbs out, flips it over, drags it back to the road and jumps in.
 */
enum class OutStage(val seconds: Float) { RACING(0f), FLYING(1.6f), CLIMBING(0.35f), FLIPPING(0.45f), DRAGGING(0.6f), JUMPING_IN(0.25f) }

enum class Face { HAPPY, SMUG, SHOCKED, DIZZY }

/** Where a kart's dog is. */
enum class DogStage { HOME, CHASING, HUGGING, RETURNING }

/** One kart. The view may read everything; only the race changes it. */
class Kart(val id: Int) {
    var x = 0f; internal set
    var z = 0f; internal set

    /** Where the nose points. 0 faces +z, and left is positive. */
    var yaw = 0f; internal set

    /** Speed along the nose. Negative when rolling backwards. */
    var speed = 0f; internal set

    /** True while it whirls around after a hit on a corner. */
    val swirling: Boolean get() = swirl > 0f

    /** True after a swirl, until it points along the road again. */
    val straightening: Boolean get() = recovering

    /** True while it slides on the water of a toilet. */
    val sliding: Boolean get() = wet > KartRules.WET_SECONDS - KartRules.SLIDE_SECONDS

    /** How much water is on it, from 1 just after hitting a toilet to 0. */
    val wetness: Float get() = (wet / KartRules.WET_SECONDS).coerceIn(0f, 1f)

    /** Direction of the road here, for a calm camera while the kart spins. */
    var roadYaw = 0f; internal set

    /** Front wheel angle from -1 (left) to 1 (right), smoothed. */
    var steer = 0f; internal set

    /** -1 or 1 while drifting left or right, otherwise 0. */
    var drift = 0; internal set
    var boostMeter = 0.3f; internal set
    var boosting = false; internal set

    /** True while the driver holds the brake. */
    var braking = false; internal set

    var outStage = OutStage.RACING; internal set

    /** How far the current [outStage] is, 0 to 1. */
    var outProgress = 0f; internal set
    val isOut: Boolean get() = outStage != OutStage.RACING

    /** Seconds in which nobody can touch this kart, just after it came back. */
    var safe = 0f; internal set
    var onGrass = false; internal set

    /** Height of the surface under the kart: grass, kerb or road. */
    var ground = Track.ROAD_HEIGHT; internal set

    /** Height above the surface, from honks, bumps and flying off. */
    var height = 0f; internal set
    var face = Face.HAPPY; internal set

    /** Metres up for each metre ahead, of the road under the kart. */
    var slope = 0f; internal set

    /** How far the nose points up, in radians. In the air it follows the flight, not the road. */
    var tilt = 0f; internal set

    /** The nearest sample of the track. */
    var sample = 0; internal set

    var place = 1; internal set
    var finished = false; internal set
    var finishTime = 0f; internal set

    /** Metres driven from the start line. Negative before crossing it the first time. */
    var travelled = 0f; internal set

    /** The gifts it gathered and has not used yet, oldest first. */
    internal val gifts = IntArray(MOST_GIFTS)
    var giftCount = 0; internal set

    /** The oldest gift. */
    val item: Item get() = gift(0)

    fun gift(slot: Int): Item = if (slot in 0 until giftCount) Item.entries[gifts[slot]] else Item.NONE

    // What gifts do to it, in seconds that are left. See [Gifts].
    /** A pogo spring is out under it. */
    var pogo = 0f; internal set

    /** An open umbrella, under which it falls slowly. */
    var umbrella = 0f; internal set

    /** A firework rocket on its tail: very fast and hard to steer. */
    var rocket = 0f; internal set

    /** Flat as a pancake under an anvil, and slow. */
    var flat = 0f; internal set

    /** Under a rain cloud, on a wet road. */
    var rained = 0f; internal set
    internal var rainedBy = -1

    /** In a soap bubble that takes the next hit. */
    var bubble = 0f; internal set

    /** Blowing a tuba. */
    var tuba = 0f; internal set

    /** Hypnotised: left is right and right is left. */
    var mirrored = 0f; internal set

    /** Somebody else steers it by remote control. */
    var remote = 0f; internal set
    internal var remoteSteer = 0f

    /** Its driver holds the remote control of kart [steers]. */
    var steering = 0f; internal set
    var steers = -1; internal set

    /** A fishing line is out to kart [rodTo], with [rodItem] on the hook. */
    var rod = 0f; internal set
    var rodTo = -1; internal set
    var rodItem = Item.NONE; internal set

    /** In love with the driver of kart [loves], and unable to drive away from them. */
    var love = 0f; internal set
    var loves = -1; internal set

    /** A tornado turns around it. */
    var tornado = 0f; internal set

    /** Its dog is away: on the way to kart [dogTo], on it, or on the way home. Seconds left of that part. */
    var dog = 0f; internal set
    var dogStage = DogStage.HOME; internal set
    var dogTo = -1; internal set

    /** The dog of kart [lickedBy] hugs and licks the driver, who is slow and can hardly steer. */
    var licked = 0f; internal set
    var lickedBy = -1; internal set

    /** The fastest it wants to go just now. Worked out again before every step. */
    internal var speedLimit = Float.MAX_VALUE

    /** Seconds that a plunger on a rope still holds this kart back. Below 0 it rests, so nobody gets stuck again and again. */
    internal var pulled = -Weapons.PULL_REST

    /** The kart at the other end of the rope, when [isPulled]. */
    var pulledBy = -1; internal set
    val isPulled: Boolean get() = pulled > 0f

    /** Above 0 while the rope pulls this kart forwards. */
    internal var pulling = 0f

    // Only for open streets, see [Town]. Races with friends are never there, so these are not sent.
    /** Number of the last checkpoint it drove through, counting on over all laps. -1 before the start line. */
    var passed = -1; internal set

    /** Seconds without getting any further, such as on a wrong street. */
    var lostFor = 0f; internal set

    /** True on a street that isn't part of the lap. */
    var astray = false; internal set

    /** Height of the ramp under the kart. */
    var floor = 0f; internal set
    internal var furthest = -Float.MAX_VALUE

    /** Seconds the boxing glove stays out. Starts at [Weapons.PUNCH_SECONDS]. */
    var punchTime = 0f; internal set

    /** 1 when the glove flies out to the left, -1 to the right. */
    var punchSide = 1; internal set
    var punchWait = 0f; internal set

    /** Seconds that a fight with the driver of kart [fightWith] still lasts. Nobody steers meanwhile. See [Fights]. */
    var fight = 0f; internal set
    val fighting: Boolean get() = fight > 0f
    var fightWith = -1; internal set

    /** 1 when the other kart is on the left, -1 on the right. */
    var fightSide = 1; internal set

    /** Slaps landed in this fight. */
    var fightHits = 0; internal set
    internal var fightRest = 0f

    val stats = KartStats()

    // The body on its springs, see [Chassis]. [nose] is above 0 when it points up, and [roll] when the left side is higher.
    internal var body = Track.ROAD_HEIGHT
    internal var nose = 0f
    internal var noseSpeed = 0f
    internal var roll = 0f
    internal var rollSpeed = 0f
    internal var middle = 0f
    internal var lastVx = 0f
    internal var lastVz = 0f
    internal val wheelGround = FloatArray(Chassis.WHEELS) { Track.ROAD_HEIGHT }
    internal val wheelNext = FloatArray(Chassis.WHEELS)

    /** How far each wheel is pushed up into the body, for the view. */
    internal val wheelUp = FloatArray(Chassis.WHEELS)

    /** How hard all wheels, and the front ones, press on the ground. 1 is standing still, and 0 is in the air. */
    internal var press = 1f
    internal var frontPress = 1f

    /** Share of the wheels on each side that are on grass. */
    internal var grassLeft = 0f
    internal var grassRight = 0f

    /** The hardest hit on a wheel just now. 1 is the weight of a kart at rest. For vibration. */
    var jolt = 1f; internal set

    // Real velocity over the ground, and turning speed in radians per second.
    internal var vx = 0f
    internal var vz = 0f
    internal var spin = 0f
    internal var swirl = 0f

    /** Seconds in which nothing can make it swirl again, so nobody is stuck spinning. */
    internal var calm = 0f
    internal var recovering = false
    internal var dragFromX = 0f
    internal var dragFromZ = 0f
    internal var dragFromYaw = 0f
    internal var riseSpeed = 0f
    internal var turnHeld = 0f
    internal var driftTime = 0f
    internal var burst = 0f
    internal var slippery = 0f

    /** Seconds until it is dry after hitting a toilet. Below 0 it is dry, but not ready for more. */
    internal var wet = -KartRules.DRY_REST
    internal var honkWait = 0f
    internal var wallWait = 0f

    /** Between houses: how long it has been around [jamX], [jamZ], and then for how long it turns to [wayOut]. */
    internal var jammed = 0f
    internal var jamX = 0f
    internal var jamZ = 0f
    internal var leaving = 0f
    internal var wayOut = 0f
    internal var shoved = 0f
    internal var shovedBy = -1

    /** True after a hard push from the side, until the tyres hold again. */
    internal var loose = false

    /** What other karts pushed it sideways lately, in metres a second. */
    internal var strain = 0f

    /** True once it has tipped over, and the angle from which the driver turns it back. */
    internal var tipped = false
    internal var tippedFrom = 0f
    internal var catchUp = 1f
    internal var faceTime = 0f
    internal var inLoop = false
    internal var airTime = 0f
    internal var topSpeed = KartRules.TOP_SPEED

    internal fun sync(s: StateStream) {
        x = s.float(x)
        z = s.float(z)
        yaw = s.float(yaw)
        speed = s.float(speed)
        roadYaw = s.float(roadYaw)
        steer = s.float(steer)
        boostMeter = s.float(boostMeter)
        outProgress = s.float(outProgress)
        safe = s.float(safe)
        ground = s.float(ground)
        height = s.float(height)
        slope = s.float(slope)
        tilt = s.float(tilt)
        finishTime = s.float(finishTime)
        travelled = s.float(travelled)
        punchTime = s.float(punchTime)
        punchWait = s.float(punchWait)
        vx = s.float(vx)
        vz = s.float(vz)
        spin = s.float(spin)
        swirl = s.float(swirl)
        calm = s.float(calm)
        body = s.float(body)
        nose = s.float(nose)
        noseSpeed = s.float(noseSpeed)
        roll = s.float(roll)
        rollSpeed = s.float(rollSpeed)
        middle = s.float(middle)
        strain = s.float(strain)
        tippedFrom = s.float(tippedFrom)
        lastVx = s.float(lastVx)
        lastVz = s.float(lastVz)
        press = s.float(press)
        frontPress = s.float(frontPress)
        grassLeft = s.float(grassLeft)
        grassRight = s.float(grassRight)
        for (w in wheelGround.indices) wheelGround[w] = s.float(wheelGround[w])
        for (w in wheelUp.indices) wheelUp[w] = s.float(wheelUp[w])
        dragFromX = s.float(dragFromX)
        dragFromZ = s.float(dragFromZ)
        dragFromYaw = s.float(dragFromYaw)
        riseSpeed = s.float(riseSpeed)
        turnHeld = s.float(turnHeld)
        driftTime = s.float(driftTime)
        burst = s.float(burst)
        slippery = s.float(slippery)
        wet = s.float(wet)
        honkWait = s.float(honkWait)
        wallWait = s.float(wallWait)
        shoved = s.float(shoved)
        pulled = s.float(pulled)
        pulling = s.float(pulling)
        catchUp = s.float(catchUp)
        faceTime = s.float(faceTime)
        airTime = s.float(airTime)
        topSpeed = s.float(topSpeed)
        fight = s.float(fight)
        fightRest = s.float(fightRest)
        pogo = s.float(pogo)
        umbrella = s.float(umbrella)
        rocket = s.float(rocket)
        flat = s.float(flat)
        rained = s.float(rained)
        bubble = s.float(bubble)
        tuba = s.float(tuba)
        mirrored = s.float(mirrored)
        remote = s.float(remote)
        remoteSteer = s.float(remoteSteer)
        steering = s.float(steering)
        rod = s.float(rod)
        love = s.float(love)
        tornado = s.float(tornado)
        dog = s.float(dog)
        licked = s.float(licked)
        boosting = s.flag(boosting)
        braking = s.flag(braking)
        onGrass = s.flag(onGrass)
        finished = s.flag(finished)
        recovering = s.flag(recovering)
        inLoop = s.flag(inLoop)
        loose = s.flag(loose)
        tipped = s.flag(tipped)
        drift = s.byte(drift)
        place = s.byte(place)
        giftCount = s.byte(giftCount)
        for (i in 0 until giftCount) gifts[i] = s.byte(gifts[i])
        rainedBy = s.byte(rainedBy)
        steers = s.byte(steers)
        rodTo = s.byte(rodTo)
        loves = s.byte(loves)
        dogTo = s.byte(dogTo)
        lickedBy = s.byte(lickedBy)
        dogStage = DogStage.entries[s.byte(dogStage.ordinal)]
        rodItem = Item.entries[s.byte(rodItem.ordinal)]
        punchSide = s.byte(punchSide)
        shovedBy = s.byte(shovedBy)
        pulledBy = s.byte(pulledBy)
        fightWith = s.byte(fightWith)
        fightSide = s.byte(fightSide)
        fightHits = s.byte(fightHits)
        sample = s.int(sample)
        outStage = OutStage.entries[s.byte(outStage.ordinal)]
        face = Face.entries[s.byte(face.ordinal)]
        stats.sync(s)
    }

    internal fun give(item: Item): Boolean {
        if (giftCount >= MOST_GIFTS || item == Item.NONE) return false
        gifts[giftCount++] = item.ordinal
        return true
    }

    internal fun takeGift(slot: Int): Item {
        val item = gift(slot)
        if (item == Item.NONE) return item
        for (i in slot until giftCount - 1) gifts[i] = gifts[i + 1]
        giftCount--
        return item
    }

    companion object {
        /** So many gifts fit in a kart. */
        const val MOST_GIFTS = 8
    }

    internal fun show(newFace: Face, seconds: Float) {
        face = newFace
        faceTime = seconds
    }
}

/** Counters behind the joke awards. */
class KartStats {
    var honks = 0; internal set
    var wallHits = 0; internal set
    var bumps = 0; internal set
    var swirls = 0; internal set
    var weaponHits = 0; internal set

    /** Rivals shoved off the road. */
    var knockouts = 0; internal set
    var driftSeconds = 0f; internal set
    var backwardsSeconds = 0f; internal set

    /** Fights between drivers, and how many of them this one won. */
    var fights = 0; internal set
    var fightsWon = 0; internal set

    /** Gifts used. */
    var gifts = 0; internal set

    /** Arrow signs crashed into. */
    var signs = 0; internal set

    internal fun sync(s: StateStream) {
        honks = s.int(honks)
        wallHits = s.int(wallHits)
        bumps = s.int(bumps)
        swirls = s.int(swirls)
        weaponHits = s.int(weaponHits)
        knockouts = s.int(knockouts)
        driftSeconds = s.float(driftSeconds)
        backwardsSeconds = s.float(backwardsSeconds)
        fights = s.int(fights)
        fightsWon = s.int(fightsWon)
        gifts = s.int(gifts)
        signs = s.int(signs)
    }
}

internal object KartRules {
    const val TOP_SPEED = 36f
    const val ACCELERATION = 17f

    /** Braking in m/s², and how a kart rolls backwards while the brake stays held. */
    const val BRAKING = 38f
    const val REVERSE_SPEED = 7f
    const val REVERSE_ACCELERATION = 9f
    const val BOOST_SPEED = 15f

    /** More speed for the one who pulls on a rope, and the share of it that is left for the one with the plunger on. */
    const val ROPE_SPEED = 10f
    const val HELD_BACK = 0.6f
    const val BOOST_ACCELERATION = 42f
    const val TURN_RATE = 1.9f
    const val DRIFT_TURN_RATE = 2.5f
    const val GRIP = 9f

    /** The most sideways force of all tyres together, as a share of how hard they press on the road. */
    const val TYRE_GRIP = 3.6f
    const val DRIFT_GRIP = 3.6f
    const val SLIPPERY_GRIP = 2f

    /** Tyres that slide sideways hold much less than tyres that roll. */
    const val LOOSE_GRIP = 0.6f
    const val WET_GRIP = 1.5f
    const val WET_SECONDS = 2f
    const val SLIDE_SECONDS = 1.2f
    const val DRY_REST = 2f
    const val SWIRL_GRIP = 0.9f

    /** A turn held this long, this hard, becomes a drift. */
    const val DRIFT_AFTER = 0.4f
    const val DRIFT_STEER = 0.65f
    const val DRIFT_KEEP_STEER = 0.25f
    const val DRIFT_MIN_SPEED = 18f

    const val METER_PER_DRIFT_SECOND = 0.32f
    const val METER_PER_SECOND = 0.02f
    const val METER_USE = 0.55f
    const val METER_TO_START = 0.15f

    const val GRAVITY = 24f

    /** Seconds without getting further, until a computer driver is put back on the lap. Players can ask for it sooner. */
    const val LOST_LONGEST = 5f

    /** Share of the speed left with all wheels on grass. */
    const val GRASS_SPEED = 0.88f

    /** A kart that slides over the edge this soon after a hard push can trip over it. */
    const val SHOVE_MEMORY = 1.3f
    const val SAFE_SECONDS = 1.5f
    const val KNOCKOUT_METER = 0.4f
    const val HONK_COOLDOWN = 3f
    const val HONK_RANGE = 9f
}

/** Moves one kart by one fixed step. */
internal object KartPhysics {
    private const val LOOP_SPEED = 8f
    private const val ROAD_HELP = 1.2f
    private const val GRASS_PULL = 0.3f
    private const val BIG_AIR_SECONDS = 0.65f

    fun step(kart: Kart, input: KartInput, track: Track, dt: Float, meterBonus: Float, events: RaceEvents) {
        kart.faceTime -= dt
        if (kart.faceTime <= 0f) kart.face = Face.HAPPY
        kart.honkWait = maxOf(0f, kart.honkWait - dt)
        if (kart.isOut) {
            OffRoadRescue.step(kart, input, track, dt)
            trackProgress(kart, track, dt, events)
            return
        }
        kart.steer = approach(kart.steer, input.steer, 7f * dt)
        // Nobody brakes upside down in a loop, on a rocket, or at the end of a rope.
        kart.braking = input.brake && !kart.swirling && !kart.inLoop && kart.rocket <= 0f && kart.pulling <= 0f && !kart.finished
        if (kart.braking) kart.boosting = false
        if (!kart.swirling) {
            updateDrift(kart, input.steer, dt, events)
            updateBoost(kart, input, dt, meterBonus, events)
        }
        drive(kart, dt)
        turn(kart, dt)
        kart.x += kart.vx * dt
        kart.z += kart.vz * dt
        kart.burst = maxOf(0f, kart.burst - dt)
        kart.slippery = maxOf(0f, kart.slippery - dt)
        kart.wet = maxOf(-KartRules.DRY_REST, kart.wet - dt)
        kart.swirl = maxOf(0f, kart.swirl - dt)
        kart.calm = maxOf(0f, kart.calm - dt)
        kart.wallWait = maxOf(0f, kart.wallWait - dt)
        kart.shoved = maxOf(0f, kart.shoved - dt)
        kart.strain -= kart.strain * minOf(1f, 3f * dt)
        kart.safe = maxOf(0f, kart.safe - dt)

        follow(kart, track)
        if (track.town != null) TownDriving.climb(kart, track)
        rideHills(kart, track, dt)
        val airTime = kart.airTime
        Chassis.step(kart, track, dt)
        land(kart, airTime, dt, events)
        touchSurface(kart, track)
        if (track.town == null) bounceOffWall(kart, track, events) else TownDriving.bounceOffHouses(kart, track.town, dt, events)
        trackProgress(kart, track, dt, events)
    }

    /** Places a kart and forgets all movement. [distance] may be negative, which is behind the start line. */
    fun place(kart: Kart, track: Track, distance: Float, offset: Float) {
        val i = track.indexAt(if (distance < 0f) distance + track.length else distance)
        kart.sample = i
        kart.x = track.x[i] + track.dirZ[i] * offset
        kart.z = track.z[i] - track.dirX[i] * offset
        kart.yaw = atan2(track.dirX[i], track.dirZ[i])
        kart.roadYaw = kart.yaw
        kart.spin = 0f
        kart.slope = track.slopeAt(kart.x, kart.z, i)
        setSpeed(kart, 0f)
        val along = track.distanceAt(kart.x, kart.z, i)
        kart.travelled = if (distance < 0f) along - track.length else along
        kart.loose = false
        kart.strain = 0f
        kart.tipped = false
        kart.passed = -1
        kart.furthest = kart.travelled
        kart.lostFor = 0f
        kart.jammed = 0f
        kart.leaving = 0f
        kart.astray = false
        kart.floor = track.rampAt(kart.x, kart.z, i)
        kart.ground = Track.ROAD_HEIGHT
        Chassis.rest(kart)
    }

    /** Makes a kart drive straight ahead. */
    fun setSpeed(kart: Kart, speed: Float) {
        kart.speed = speed
        kart.vx = sin(kart.yaw) * speed
        kart.vz = cos(kart.yaw) * speed
        // Not a push, so the body stays calm.
        kart.lastVx = kart.vx
        kart.lastVz = kart.vz
    }

    /** Engine and tyres: the engine works along the nose, the tyres stop it from sliding sideways. */
    private fun drive(kart: Kart, dt: Float) {
        val s = sin(kart.yaw)
        val c = cos(kart.yaw)
        var ahead = kart.vx * s + kart.vz * c
        var sideways = kart.vx * c - kart.vz * s
        val before = sqrt(ahead * ahead + sideways * sideways)
        val grip = when {
            kart.swirling -> KartRules.SWIRL_GRIP
            kart.sliding -> KartRules.WET_GRIP
            kart.slippery > 0f -> KartRules.SLIPPERY_GRIP
            kart.drift != 0 -> KartRules.DRIFT_GRIP
            else -> KartRules.GRIP
        }
        // Wheels that are pressed down harder hold on better, and grass gives way.
        val onGrass = (kart.grassLeft + kart.grassRight) / 2
        val most = KartRules.TYRE_GRIP * KartRules.GRAVITY * kart.press * (1f - 0.3f * onGrass) * dt
        if (kart.loose && !kart.swirling) {
            sideways = approach(sideways, 0f, minOf(most, KartRules.LOOSE_GRIP * KartRules.GRAVITY * kart.press * dt))
            if (abs(sideways) < 1f) kart.loose = false
        } else sideways -= (sideways * minOf(1f, grip * minOf(1f, kart.press) * dt)).coerceIn(-most, most)
        if (kart.swirling) {
            ahead = approach(ahead, 0f, 9f * dt)
        } else {
            // A turn changes the direction of the speed, it does not eat it.
            val after = sqrt(ahead * ahead + sideways * sideways)
            if (ahead > 0f && after > 0.01f && !kart.loose) {
                ahead *= before / after
                sideways *= before / after
            }
            val fast = kart.boosting || kart.burst > 0f || kart.pulling > 0f || kart.rocket > 0f
            var target = kart.topSpeed * kart.catchUp * (1f - 0.1f * abs(kart.steer)) + when {
                kart.rocket > 0f -> Gifts.ROCKET_SPEED
                kart.boosting || kart.burst > 0f -> KartRules.BOOST_SPEED
                kart.pulling > 0f -> KartRules.ROPE_SPEED
                else -> 0f
            }
            if (kart.isPulled) target *= KartRules.HELD_BACK
            if (kart.inLoop) target += LOOP_SPEED
            target *= 1f - 0.45f * kart.slope
            target *= 1f - (1f - KartRules.GRASS_SPEED) * onGrass
            if (kart.recovering) target *= 0.5f
            if (kart.flat > 0f) target *= Gifts.FLAT_SPEED
            target = minOf(target, kart.speedLimit)
            if (kart.braking) {
                // The brakes bite as hard as the tyres hold. Held on, the kart rolls backwards, to get back to something it missed.
                val rate = if (ahead > 0f) KartRules.BRAKING * (1f - 0.3f * onGrass) else KartRules.REVERSE_ACCELERATION
                ahead = approach(ahead, -KartRules.REVERSE_SPEED, rate * kart.press.coerceIn(0f, 1f) * dt)
            } else ahead = approach(ahead, target, (if (fast || kart.isPulled) KartRules.BOOST_ACCELERATION else KartRules.ACCELERATION) * kart.press.coerceIn(0f, 1f) * dt)
        }
        kart.speed = ahead
        kart.vx = s * ahead + c * sideways
        kart.vz = c * ahead - s * sideways
    }

    private fun turn(kart: Kart, dt: Float) {
        if (kart.swirling) {
            kart.spin -= kart.spin * 0.8f * dt
        } else {
            val turnRate = if (kart.drift != 0) KartRules.DRIFT_TURN_RATE else KartRules.TURN_RATE
            // Rolling backwards, the wheel turns the nose the other way, as in every car.
            var wanted = -kart.steer * turnRate * (kart.speed / 8f).coerceIn(-1f, 1f)
            // A light touch along the road, so a late turn does not end in the grass.
            wanted += wrapAngle(kart.roadYaw - kart.yaw).coerceIn(-0.5f, 0.5f) * ROAD_HELP * (1f - 0.5f * abs(kart.steer))
            if (kart.recovering) {
                // After a swirl the kart straightens itself, so nobody has to turn around by hand.
                val away = wrapAngle(kart.roadYaw - kart.yaw)
                if (abs(away) < 0.5f) kart.recovering = false else wanted = (away * 6f).coerceIn(-7f, 7f)
            }
            // Wheels on grass hold that side of the kart back.
            wanted += (kart.grassLeft - kart.grassRight) * GRASS_PULL * (kart.speed / KartRules.TOP_SPEED).coerceIn(0f, 1f)
            // Without front wheels on the ground, nobody can steer.
            kart.spin += (wanted - kart.spin) * minOf(1f, (if (kart.loose) 8f else 20f) * kart.frontPress.coerceIn(0.08f, 1f) * dt)
        }
        kart.yaw = wrapAngle(kart.yaw + kart.spin * dt)
    }

    fun follow(kart: Kart, track: Track) {
        track.town?.let { return TownDriving.follow(kart, track, it) }
        kart.sample = track.nearest(kart.x, kart.z, kart.sample)
        kart.roadYaw = atan2(track.dirX[kart.sample], track.dirZ[kart.sample])
    }

    /** The road falls away under a fast kart after a ramp, and then the kart flies. */
    private fun rideHills(kart: Kart, track: Track, dt: Float) {
        val slope = if (track.town != null && kart.floor == 0f) 0f else track.slopeAt(kart.x, kart.z, kart.sample)
        val along = kart.vx * track.dirX[kart.sample] + kart.vz * track.dirZ[kart.sample]
        if (!kart.isOut) kart.riseSpeed -= (slope - kart.slope) * along
        kart.slope = slope
        kart.inLoop = track.isLoop(kart.sample)
    }

    private fun land(kart: Kart, airTime: Float, dt: Float, events: RaceEvents) {
        if (kart.height > 0f) {
            kart.airTime += dt
            return
        }
        kart.airTime = 0f
        if (airTime < BIG_AIR_SECONDS || kart.swirling) return
        kart.boostMeter = minOf(1f, kart.boostMeter + 0.15f)
        events.add(EventType.BIG_AIR, kart.id)
    }

    private fun touchSurface(kart: Kart, track: Track) {
        if (track.town != null) {
            // Pavements are as good as the road. Behind them it gets bumpy.
            kart.onGrass = track.town.edgeAt(kart.x, kart.z) > CityTracks.PAVEMENT
            return
        }
        kart.onGrass = abs(track.offsetAt(kart.x, kart.z, kart.sample)) > track.halfWidth + Track.KERB_WIDTH
    }

    /** True when a pushed kart slides sideways over the edge of the road. */
    fun isOverTheEdge(kart: Kart, track: Track): Boolean =
        kart.shoved > 0f && kart.height < 0.3f && !kart.isOut && track.isOpen(kart.sample) && !kart.astray && kart.floor == 0f && abs(track.offsetAt(kart.x, kart.z, kart.sample)) > track.halfWidth + 0.4f

    private fun updateDrift(kart: Kart, steer: Float, dt: Float, events: RaceEvents) {
        if (kart.drift == 0) {
            val turning = abs(steer) > KartRules.DRIFT_STEER && kart.speed > KartRules.DRIFT_MIN_SPEED
            val sameWay = sign(steer) == sign(kart.turnHeld) || kart.turnHeld == 0f
            kart.turnHeld = if (turning && sameWay) kart.turnHeld + sign(steer) * dt else 0f
            if (abs(kart.turnHeld) >= KartRules.DRIFT_AFTER) {
                kart.drift = if (steer > 0f) 1 else -1
                kart.driftTime = 0f
                kart.turnHeld = 0f
                events.add(EventType.DRIFT_START, kart.id)
            }
            return
        }
        kart.driftTime += dt
        kart.stats.driftSeconds += dt
        val released = steer * kart.drift < KartRules.DRIFT_KEEP_STEER
        if (released || kart.speed < KartRules.DRIFT_MIN_SPEED * 0.7f) {
            if (released && kart.driftTime > 0.5f) {
                kart.burst = minOf(0.35f + kart.driftTime * 0.25f, 0.9f)
                events.add(EventType.DRIFT_BURST, kart.id)
            }
            kart.drift = 0
        }
    }

    private fun updateBoost(kart: Kart, input: KartInput, dt: Float, meterBonus: Float, events: RaceEvents) {
        var gain = KartRules.METER_PER_SECOND
        if (kart.drift != 0) gain += KartRules.METER_PER_DRIFT_SECOND
        kart.boostMeter = minOf(1f, kart.boostMeter + gain * meterBonus * dt)
        if (!kart.boosting && input.boost && !kart.braking && kart.boostMeter >= KartRules.METER_TO_START) {
            kart.boosting = true
            events.add(EventType.BOOST_START, kart.id)
        }
        if (kart.boosting) {
            kart.boostMeter -= KartRules.METER_USE * dt
            if (kart.boostMeter <= 0f || !input.boost) kart.boosting = false
            kart.boostMeter = maxOf(0f, kart.boostMeter)
        }
    }

    /** The world ends at an invisible rubber wall in the grass: the kart bounces back in and turns along the road. */
    private fun bounceOffWall(kart: Kart, track: Track, events: RaceEvents) {
        val i = kart.sample
        val offset = track.offsetAt(kart.x, kart.z, i)
        val limit = track.limit(i)
        if (abs(offset) <= limit) return

        val side = sign(offset)
        val outX = track.dirZ[i] * side
        val outZ = -track.dirX[i] * side
        kart.x -= outX * (abs(offset) - limit)
        kart.z -= outZ * (abs(offset) - limit)
        val outward = kart.vx * outX + kart.vz * outZ
        if (outward <= 0f) return
        kart.vx -= outX * (outward * 1.3f + 1f)
        kart.vz -= outZ * (outward * 1.3f + 1f)
        // Turn towards the road direction the kart is closest to facing.
        val away = wrapAngle(kart.roadYaw - kart.yaw)
        val along = if (abs(away) <= PI_F / 2) away else wrapAngle(away + PI_F)
        if (!kart.swirling) kart.yaw = wrapAngle(kart.yaw + along * 0.35f)
        if (kart.wallWait > 0f) return
        kart.wallWait = 0.35f
        kart.drift = 0
        kart.stats.wallHits++
        if (outward > 5f) kart.show(Face.DIZZY, 1f)
        events.add(EventType.WALL_HIT, kart.id)
    }

    private fun trackProgress(kart: Kart, track: Track, dt: Float, events: RaceEvents) {
        track.town?.let { return TownDriving.progress(kart, track, it, dt, events) }
        val lap = track.length
        val position = track.distanceAt(kart.x, kart.z, kart.sample)
        // Same place on the loop as before, give or take less than half a lap.
        var change = (position - kart.travelled) % lap
        if (change > lap / 2) change -= lap
        if (change < -lap / 2) change += lap
        kart.travelled += change
        if (change < -0.01f) kart.stats.backwardsSeconds += dt
    }
}
