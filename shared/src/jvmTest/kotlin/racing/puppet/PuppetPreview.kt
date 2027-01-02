package racing.puppet

import racing.core.EventType
import racing.core.KartPhysics
import racing.core.KartPose
import racing.core.OffRoadRescue
import racing.core.Race
import racing.core.RaceSession
import racing.core.Track
import racing.core.Tracks
import racing.core.Tumble
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test

/**
 * Writes the bones of a real race to a file, so tools/models/preview_karts.py can draw it without a phone:
 *
 *     PUPPET_FRAMES=/tmp/frames.bin ./gradlew :shared:jvmTest --tests '*PuppetPreview*'
 *
 * PUPPET_SCENE picks what kart 0 does, PUPPET_SECONDS how long. Without PUPPET_FRAMES this does nothing.
 */
class PuppetPreview {
    @Test
    fun writeFrames() {
        val out = System.getenv("PUPPET_FRAMES") ?: return
        val scene = System.getenv("PUPPET_SCENE") ?: "drive"
        val seconds = (System.getenv("PUPPET_SECONDS") ?: "8").toFloat()
        val rate = (System.getenv("PUPPET_RATE") ?: "30").toInt()
        val count = (System.getenv("PUPPET_KARTS") ?: "4").toInt()
        val rigs = List(count) { KartRig(File("../assets/models/kart_$it.rig").readText()) }
        val session = RaceSession(Race(Tracks.donutHills().track, kartCount = count, seed = (System.getenv("PUPPET_SEED") ?: "5").toInt()))
        val puppets = List(count) { KartPuppet(rigs[it], it) }
        val bones = rigs[0].count
        val frames = (seconds * rate).toInt()
        val buffer = ByteBuffer.allocate(8 + frames * count * (bones + 1) * 64).order(ByteOrder.LITTLE_ENDIAN)
        buffer.putFloat(count.toFloat()).putFloat(bones.toFloat())
        val root = Local()
        val track = session.race.track
        val onRoad = FloatArray(16)
        writeRoad(track, File("$out.road"))
        val flip = Local()
        for (frame in 0 until frames) {
            val time = frame.toFloat() / rate
            val racing = time - 3f
            when (scene) {
                // Weaves hard, then a long boost, then a honk.
                "drive" -> session.setPlayerInput(0, steer = if (racing < 0.8f) 0f else sin(racing * 1.7f).coerceIn(-0.9f, 0.9f), boost = racing > 3.2f && racing < 4.6f, honk = abs(racing - 5.2f) < 0.02f)
                // For showing off: the computer drives, as well as it can.
                "show" -> {}
                // Two karts side by side: their drivers fight, and kart 0 slaps faster.
                "fight" -> {
                    session.setPlayerInput(0, steer = 0f, boost = false, punch = frame % 7 == 0)
                    if (abs(racing - 2.5f) < 0.5f / rate) {
                        val other = session.race.karts[1]
                        val kart = session.race.karts[0]
                        val offset = track.offsetAt(kart.x, kart.z, kart.sample)
                        KartPhysics.place(other, track, track.distanceAt(kart.x, kart.z, kart.sample), offset + if (offset > 0f) -2.6f else 2.6f)
                        KartPhysics.setSpeed(other, kart.speed)
                    }
                }
                "drift" -> session.setPlayerInput(0, steer = if (racing < 2f) 0f else if (racing < 4.5f) 1f else -1f, boost = false)
                // Shoved off the road after two seconds, and the whole way back.
                "out" -> {
                    session.setPlayerInput(0, steer = 0f, boost = false)
                    if (abs(racing - 2f) < 0.5f / rate) {
                        val kart = session.race.karts[0]
                        kart.vx += cos(kart.yaw) * 9f
                        kart.vz -= sin(kart.yaw) * 9f
                        kart.shovedBy = 1
                        if (Tumble.trip(kart)) OffRoadRescue.start(kart)
                    }
                }
                else -> session.setPlayerInput(0, steer = 0f, boost = false)
            }
            session.advance(1f / rate)
            val events = session.race.events
            for (i in 0 until events.size) if (events.kart(i) >= 0) puppets[events.kart(i)].on(events.type(i))
            events.clear()
            for (k in 0 until count) {
                val kart = session.race.karts[k]
                val pose = session.poses[k]
                // As the view does it: a kart that tumbles turns around the middle of its weight.
                val roll = if (kart.isOut) pose.roll else 0f
                val up = if (kart.isOut) pose.middle - pose.y - KartPose.WEIGHT_UP * cos(roll) else 0f
                flip.clear().move(KartPose.WEIGHT_UP * sin(roll), up, 0f).turnZ(roll)
                puppets[k].update(session.race, kart, pose, if (kart.isOut) flip.m else null, 1f / rate)
                // The race runs on a flat plan; the track knows where that is on its hills, jumps and loops.
                track.toWorld(pose.x, pose.y, pose.z, pose.sample, onRoad)
                root.clear().turnY(pose.yaw - kart.drift * 0.3f).turnX(pose.pitch).turnZ(if (kart.isOut) 0f else pose.roll)
                for (column in 0..3) for (row in 0..3) {
                    var sum = 0f
                    for (i in 0..3) sum += onRoad[i * 4 + row] * root.m[column * 4 + i]
                    buffer.putFloat(sum)
                }
                for (value in puppets[k].matrices) buffer.putFloat(value)
            }
        }
        File(out).writeBytes(buffer.array())
    }

    /** The road for the picture: for every sample four points across it, from the grass on the left to the grass on the right. */
    private fun writeRoad(track: Track, file: File) {
        val across = floatArrayOf(track.halfWidth + 14f, track.halfWidth, -track.halfWidth, -track.halfWidth - 14f)
        val buffer = ByteBuffer.allocate(4 + track.count * across.size * 12).order(ByteOrder.LITTLE_ENDIAN)
        buffer.putFloat(track.count.toFloat())
        val place = FloatArray(16)
        for (i in 0 until track.count) for (offset in across) {
            // On the plan, left of the way ahead (dirX, dirZ) is (dirZ, -dirX).
            track.toWorld(track.x[i] + track.dirZ[i] * offset, 0f, track.z[i] - track.dirX[i] * offset, i, place)
            buffer.putFloat(place[12]).putFloat(place[13]).putFloat(place[14])
        }
        file.writeBytes(buffer.array())
    }

}
