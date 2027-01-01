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
import kotlin.math.cos
import kotlin.math.sin

/** The rear-view mirror: a second, simpler look at the same scene, flipped left to right like a real mirror. */
internal class RearMirror(private val engine: Engine, scene: Scene, colours: ColorGrading) {
    private val cameraEntity = EntityManager.get().create()
    private val camera: Camera = engine.createCamera(cameraEntity)
    val view: View = engine.createView()

    init {
        camera.setExposure(16f, 1f / 125f, 100f)
        camera.setScaling(-1.0, 1.0)
        view.scene = scene
        view.camera = camera
        view.colorGrading = colours
        view.antiAliasing = View.AntiAliasing.NONE
        view.isFrontFaceWindingInverted = true
        view.setShadowingEnabled(false)
    }

    /** [area] is in pixels from the top left corner of the screen. */
    fun update(pose: KartPose, yaw: Float, area: ScreenArea, screenHeight: Int) {
        view.viewport = Viewport(area.left, screenHeight - area.top - area.height, area.width, area.height)
        val s = sin(yaw)
        val c = cos(yaw)
        val x = (pose.x - s * 2.2f).toDouble()
        val z = (pose.z - c * 2.2f).toDouble()
        val y = pose.y + 2.1
        camera.setProjection(27.0, area.width.toDouble() / area.height, 0.5, 600.0, Camera.Fov.VERTICAL)
        camera.lookAt(x, y, z, x - s * 10.0, y - 1.0, z - c * 10.0, 0.0, 1.0, 0.0)
    }

    fun destroy() {
        engine.destroyView(view)
        engine.destroyCameraComponent(cameraEntity)
        EntityManager.get().destroy(cameraEntity)
    }
}
