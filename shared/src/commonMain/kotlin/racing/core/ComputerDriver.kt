package racing.core

import kotlin.math.abs
import kotlin.math.atan2

/** Steers a kart along the track. Each driver keeps to its own lane and has its own habits. */
internal class ComputerDriver(private val kart: Kart, seed: Int) {
    private val random = GameRandom(seed)
    private val lane = random.next() * 2f - 1f
    private val eagerness = 0.35f + random.next() * 0.5f
    private var boostFor = 0f

    fun drive(race: Race, input: KartInput, dt: Float) {
        val track = race.track
        val i = kart.sample
        val ahead = 7f + kart.speed * 0.38f
        val goal = track.wrap(i + (ahead / track.step).toInt())
        // Cut towards the inside of the coming turn.
        val inside = (track.curvature(goal) * 60f).coerceIn(-1f, 1f) * track.halfWidth * 0.45f
        val offset = (lane * track.halfWidth * 0.5f + inside).coerceIn(-track.halfWidth * 0.65f, track.halfWidth * 0.65f)
        val gx = track.x[goal] + track.dirZ[goal] * offset
        val gz = track.z[goal] - track.dirX[goal] * offset
        val wanted = atan2(gx - kart.x, gz - kart.z)
        val turn = wrapAngle(wanted - kart.yaw)
        val steer = (-turn * 2.6f).coerceIn(-1f, 1f)

        boostFor = maxOf(0f, boostFor - dt)
        val straight = track.sharpestTurn(i, 32f) < 0.022f
        if (boostFor <= 0f && straight && abs(turn) < 0.2f && kart.boostMeter > eagerness) boostFor = 0.9f

        val honk = kart.honkWait <= 0f && random.next() < 0.08f * dt && race.someoneNear(kart)
        input.set(steer, boostFor > 0f, honk)
    }
}
