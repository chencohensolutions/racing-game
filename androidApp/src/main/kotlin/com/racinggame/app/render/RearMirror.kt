package com.racinggame.app.render

import com.google.android.filament.ColorGrading
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.Camera
import com.google.android.filament.Scene
import com.google.android.filament.View
import com.google.android.filament.Viewport
import com.racinggame.app.ScreenArea
import racing.core.KartPose
import racing.core.Track
import kotlin.math.cos
import kotlin.math.sin

/** The rear-view mirror: a second, simpler look at the same scene, flipped left to right like a real mirror. */
internal class RearMirror(private val engine: Engine, scene: Scene, colours: ColorGrading, private val track: Track) {
    private val cameraEntity = EntityManager.get().create()
    private val camera: Camera = engine.createCamera(cameraEntity)
    val view: View = engine.createView()
    private val eye = FloatArray(16)
    private val target = FloatArray(16)

    init {
        camera.setExposure(16f, 1f / 125f, 100f)
        camera.setScaling(-1.0, 1.0)
        view.scene = scene
        view.camera = camera
        view.colorGrading = colours
        view.antiAliasing = View.AntiAliasing.NONE
        view.isFrontFaceWindingInverted = true
        view.setShadowingEnabled(false)
        view.setVisibleLayers(Models.NOT_IN_MIRROR, 0)
    }

    /** [area] is in pixels from the top left corner of the screen. */
    fun update(pose: KartPose, yaw: Float, area: ScreenArea, screenHeight: Int) {
        view.viewport = Viewport(area.left, screenHeight - area.top - area.height, area.width, area.height)
        val s = sin(yaw)
        val c = cos(yaw)
        val y = pose.y + 2.1f
        track.toWorld(pose.x - s * 2.2f, y, pose.z - c * 2.2f, pose.sample, eye)
        track.toWorld(pose.x - s * 12.2f, y - 1f, pose.z - c * 12.2f, pose.sample, target)
        camera.setProjection(27.0, area.width.toDouble() / area.height, 0.5, 600.0, Camera.Fov.VERTICAL)
        camera.lookAt(
            eye[12].toDouble(), eye[13].toDouble(), eye[14].toDouble(),
            target[12].toDouble(), target[13].toDouble(), target[14].toDouble(),
            eye[4].toDouble(), eye[5].toDouble(), eye[6].toDouble(),
        )
    }

    fun destroy() {
        engine.destroyView(view)
        engine.destroyCameraComponent(cameraEntity)
        EntityManager.get().destroy(cameraEntity)
    }
}
