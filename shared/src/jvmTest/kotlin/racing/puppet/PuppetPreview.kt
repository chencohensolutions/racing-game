package racing.puppet

import racing.core.EventType
import racing.core.Kart
import racing.core.OffRoadRescue
import racing.core.OutStage
import racing.core.Race
import racing.core.RaceSession
import racing.core.Tracks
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
        val flip = Local()
        for (frame in 0 until frames) {
            val time = frame.toFloat() / rate
            val racing = time - 3f
            when (scene) {
                // Weaves hard, then a long boost, then a honk.
                "drive" -> session.setPlayerInput(0, steer = if (racing < 0.8f) 0f else sin(racing * 1.7f).coerceIn(-0.9f, 0.9f), boost = racing > 3.2f && racing < 4.6f, honk = abs(racing - 5.2f) < 0.02f)
                "drift" -> session.setPlayerInput(0, steer = if (racing < 2f) 0f else if (racing < 4.5f) 1f else -1f, boost = false)
                // Shoved off the road after two seconds, and the whole way back.
                "out" -> {
                    session.setPlayerInput(0, steer = 0f, boost = false)
                    if (abs(racing - 2f) < 0.5f / rate) OffRoadRescue.start(session.race.karts[0], session.race.track)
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
                val roll = rollOf(kart)
                val upsideDown = (1f - cos(roll)) / 2f
                flip.clear().move(0f, upsideDown * 2f + abs(sin(roll)) * 0.6f, 0f).turnZ(roll)
                puppets[k].update(session.race, kart, pose, if (kart.isOut) flip.m else null, 1f / rate)
                root.clear().move(pose.x, pose.y, pose.z).turnY(pose.yaw - kart.drift * 0.3f).turnX(pose.pitch).turnZ(pose.roll)
                for (value in root.m) buffer.putFloat(value)
                for (value in puppets[k].matrices) buffer.putFloat(value)
            }
        }
        File(out).writeBytes(buffer.array())
    }

    /** As the view does it today. */
    private fun rollOf(kart: Kart): Float = when (kart.outStage) {
        OutStage.FLYING -> minOf(1f, kart.outProgress * 1.05f) * 3f * PI * -kart.outSide
        OutStage.CLIMBING -> PI
        OutStage.FLIPPING -> PI * (1f + smooth((kart.outProgress - 0.25f) / 0.6f))
        else -> 0f
    }
}
