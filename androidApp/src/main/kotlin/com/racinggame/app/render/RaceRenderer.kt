package com.racinggame.app.render

import android.content.Context
import android.util.Log
import android.view.Choreographer
import android.view.HapticFeedbackConstants
import android.view.Surface
import android.view.SurfaceView
import com.google.android.filament.Colors
import com.google.android.filament.ColorGrading
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.Fence
import com.google.android.filament.LightManager
import com.google.android.filament.Renderer
import com.google.android.filament.SwapChain
import com.google.android.filament.ToneMapper
import com.google.android.filament.View
import com.google.android.filament.Viewport
import com.google.android.filament.android.DisplayHelper
import com.google.android.filament.android.UiHelper
import com.google.android.filament.gltfio.Gltfio
import com.google.android.filament.utils.KTX1Loader
import com.google.android.filament.utils.Utils
import com.racinggame.app.R
import com.racinggame.app.RaceGame
import com.racinggame.app.ScreenArea
import racing.core.EventType
import racing.core.Prop
import racing.core.PropKind
import racing.core.RaceSession
import kotlin.math.sin

/**
 * Draws the race with Filament. It also drives the clock: every screen refresh moves the race and draws it.
 * Create, use and [destroy] it on the main thread. Filament does the GPU work on its own thread.
 */
class RaceRenderer(
    context: Context,
    private val surfaceView: SurfaceView,
    private val game: RaceGame,
    private val stats: FrameStats,
    backend: Engine.Backend,
) : Choreographer.FrameCallback {
    private val engine: Engine
    private val layout = game.layout
    private val display = DisplayHelper(context)
    private val window = UiHelper(UiHelper.ContextErrorPolicy.DONT_CHECK)
    private var swapChain: SwapChain? = null
    private var running = false
    private var lastFrame = 0L
    private var shownSession: RaceSession? = null
    private var framesSent = 0
    private val frameInfo = arrayOf(Renderer.FrameInfo())
    private var firstPicture: Fence? = null

    /** For the log: when this renderer was made, when everything was loaded, and how long the karts took. */
    private val made = System.nanoTime()
    private var loaded = 0L
    private var kartLoading = 0L

    init {
        Gltfio.init()
        Utils.init()
        engine = Engine.Builder().backend(backend).build()
        // Lets Filament draw equal models, such as trees, in one call.
        engine.setAutomaticInstancingEnabled(true)
    }

    private val renderer = engine.createRenderer()
    private val scene = engine.createScene()
    private val view = engine.createView()
    private val cameraEntity = EntityManager.get().create()
    private val camera = engine.createCamera(cameraEntity)
    private val chase = ChaseCamera(camera, layout.track)
    private val sun = EntityManager.get().create()
    private val colours = ColorGrading.Builder()
        .toneMapper(ToneMapper.PBRNeutral())
        .saturation(1.08f)
        .build(engine)

    private val files = context.assets
    private val light = KTX1Loader.createIndirectLight(engine, files.readBuffer("environment/sky_ibl.ktx"))
    private val sky = KTX1Loader.createSkybox(engine, files.readBuffer("environment/sky_skybox.ktx"))
    private val track = TrackMesh(engine, scene, files, layout.ground)
    private val city = layout.city?.let { CityMesh(engine, scene, files) }
    private val signs = layout.city?.let { SignMesh(engine, scene, files, context.resources.getFont(R.font.rubik)) }
    private val models = Models(engine, scene, files, track.toys)
    private val mirror = RearMirror(engine, scene, colours, layout.track)
    private val ground = Ground(engine.transformManager, layout.track)
    private var karts = emptyList<KartView>()
    private lateinit var puffs: Puffs
    private lateinit var water: Puffs
    private lateinit var weapons: WeaponsView
    private lateinit var gifts: GiftsView
    private var fences: SignsView? = null

    private var pointer = 0
    private val pointerPlace = Transform()
    private var clock = 0f
    private var dripping = 0

    /** Loading, in small steps. A few are done on each screen refresh, so a slow phone still answers touches meanwhile. */
    private val toLoad = ArrayDeque<() -> Unit>()

    init {
        camera.setExposure(16f, 1f / 125f, 100f)
        setUpLight()
        setUpView()
        for ((kind, props) in layout.props.groupBy { it.kind }) toLoad += { placeScenery(kind, props) }
        layout.blocks.chunked(BLOCKS_AT_ONCE).forEach { some -> toLoad += { for (block in some) city?.add(block) } }
        layout.city?.let { shape -> signs?.pages(shape.boards)?.forEach { page -> toLoad += { signs.add(page) } } }
        if (layout.track.town != null) toLoad += { pointer = models.loadMany("ice_cream", 1, shadows = false, inMirror = false).first().root }
        val kartCount = game.race.karts.size
        for (i in 0 until kartCount) toLoad += {
            val began = System.nanoTime()
            val rig = files.open("models/kart_$i.rig").bufferedReader().use { it.readText() }
            karts += KartView(engine, ground, models.loadKart("kart_$i"), rig, i)
            kartLoading += System.nanoTime() - began
        }
        toLoad += { puffs = Puffs(ground, models.loadMany("puff", PUFFS, shadows = false)) }
        toLoad += { water = Puffs(ground, models.loadMany("drop", DROPS, shadows = false)) }
        toLoad += { weapons = WeaponsView(ground, models, game.race.weapons, kartCount) }
        toLoad += { gifts = GiftsView(ground, models, game.race) }
        if (game.race.signs.all.isNotEmpty()) toLoad += { fences = SignsView(ground, models, game.race.signs) }

        game.onEvent = ::onEvent
        game.ready = false
        window.renderCallback = WindowCallback()
        window.attachTo(surfaceView)
    }

    fun start() {
        if (running) return
        running = true
        lastFrame = 0
        stats.restart()
        Choreographer.getInstance().postFrameCallback(this)
    }

    fun stop() {
        running = false
        Choreographer.getInstance().removeFrameCallback(this)
    }

    override fun doFrame(now: Long) {
        if (!running) return
        Choreographer.getInstance().postFrameCallback(this)
        // The game went to another track, and a new renderer is about to take over.
        if (game.layout !== layout) return
        if (toLoad.isNotEmpty()) {
            val began = System.nanoTime()
            while (toLoad.isNotEmpty() && System.nanoTime() - began < LOAD_FOR) toLoad.removeFirst()()
            if (toLoad.isEmpty()) loaded = System.nanoTime()
            return
        }
        // While the GPU still builds the shaders for the picture before, it gets no new one. The queue to it would
        // fill up, and this thread, which also answers touches, would wait with it until Android calls the game stuck.
        if (!game.ready && firstPictureIsInTheMaking()) return
        val seconds = if (lastFrame == 0L) 0f else ((now - lastFrame) / 1e9f).coerceIn(0f, 0.1f)
        lastFrame = now
        val started = System.nanoTime()
        moveEverything(game.update(seconds))

        val target = swapChain ?: return
        if (!window.isReadyToRender || !renderer.beginFrame(target, now)) return
        renderer.render(view)
        // While loading, draw a tiny mirror too, so its shaders are ready before the race.
        val area = game.mirror ?: if (game.ready) null else WARM_UP_MIRROR
        if (area != null && area.width > 0 && area.height > 0) {
            mirror.update(game.session.poses[game.player], chase.yaw, area, surfaceView.height)
            renderer.render(mirror.view)
        }
        renderer.endFrame()
        if (renderer.getFrameInfoHistory(frameInfo) > 0) stats.gpuTime(frameInfo[0].gpuFrameDuration)
        stats.cpuTime(System.nanoTime() - started)
        stats.drawn(now)
        if (!game.ready) {
            framesSent++
            firstPicture = engine.createFence()
        }
    }

    /**
     * The first frames prepare shaders, which can take seconds, or most of a minute on an emulator. Each one is sent alone,
     * and the race waits until the GPU has really drawn the last of them. True while the one before is not done.
     */
    private fun firstPictureIsInTheMaking(): Boolean {
        val fence = firstPicture ?: return false
        if (fence.wait(Fence.Mode.FLUSH, 0) == Fence.FenceStatus.TIMEOUT_EXPIRED) return true
        engine.destroyFence(fence)
        firstPicture = null
        if (framesSent < FIRST_PICTURES) return false
        game.ready = true
        // Loading is reading the models; the first pictures are where the GPU builds its shaders.
        val now = System.nanoTime()
        Log.i("Racing", "Ready: loading ${(loaded - made) / 1_000_000} ms, of which karts ${kartLoading / 1_000_000} ms, first pictures ${(now - loaded) / 1_000_000} ms")
        return false
    }

    private fun moveEverything(seconds: Float) {
        val session = game.session
        if (session !== shownSession) {
            shownSession = session
            chase.restart()
        }
        val own = game.playerKart
        for (i in karts.indices) {
            val inTheWay = i != game.player && i != own.fightWith && i < session.poses.size && chase.hides(session.poses[game.player], session.poses[i])
            if (i < session.race.karts.size && !inTheWay) karts[i].update(session.race, session.race.karts[i], session.poses[i], seconds, gifts.flatness(i)) else karts[i].hide()
        }
        puffs.update(session.race.karts, session.poses, karts, seconds)
        water.fade(seconds)
        // Water drips off a wet kart, rain falls on one under a cloud, and a licked one is slobbered on.
        for (kart in session.race.karts) if ((kart.wetness > 0f || kart.rained > 0f || kart.licked > 0f) && ++dripping % 5 == 0) water.spray(session.poses[kart.id], 1)
        weapons.update(session.race.weapons, session.race.karts, session.poses, seconds)
        gifts.update(session.race, session.poses, seconds, game.player, chase.x, chase.z)
        showNextGate(seconds)
        fences?.update(session.race.signs, seconds, chase.x, chase.z)
        chase.update(game.playerKart, session.poses[game.player], seconds)
    }

    /** A giant ice cream turns over the next checkpoint and points at it. */
    private fun showNextGate(seconds: Float) {
        val town = layout.track.town ?: return
        clock += seconds
        val at = town.gates[town.nextGate(game.playerKart)]
        val transforms = engine.transformManager
        val size = if (game.playerKart.finished || game.screen != RaceGame.Screen.RACE) 0.001f else POINTER_SIZE
        transforms.setTransform(transforms.getInstance(pointer), pointerPlace.set(layout.track.x[at], POINTER_HEIGHT + sin(clock * 3f) * 0.8f, layout.track.z[at], yaw = clock * 1.5f, scaleX = size))
    }

    private fun onEvent(type: EventType, kart: Int) {
        if (kart < 0) return
        karts.getOrNull(kart)?.on(type)
        puffs.burst(type, game.session.poses[kart])
        if (type == EventType.SPLASH) water.spray(game.session.poses[kart], 16)
        if (kart != game.player) return
        if (type == EventType.SIGN_BROKEN) chase.bump()
        when (type) {
            EventType.WALL_HIT, EventType.BUMP, EventType.SWIRL, EventType.PUNCH_HIT, EventType.STUCK, EventType.SPLASH, EventType.KNOCKOUT, EventType.OUT -> {
                chase.bump()
                surfaceView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            }
            EventType.BOOST_START, EventType.DRIFT_BURST, EventType.PUNCH, EventType.FIRE, EventType.PICK_UP, EventType.CATCH -> surfaceView.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            else -> {}
        }
    }

    private fun setUpLight() {
        scene.indirectLight = light.indirectLight?.apply { intensity = 30_000f }
        scene.skybox = sky.skybox
        val warm = Colors.cct(5_800f, null)
        LightManager.Builder(LightManager.Type.DIRECTIONAL)
            .color(warm[0], warm[1], warm[2])
            .intensity(85_000f)
            .direction(-0.5f, -0.7f, 0.5f)
            .castShadows(true)
            .shadowOptions(LightManager.ShadowOptions().apply {
                mapSize = 2048
                shadowCascades = 1
                shadowFar = 60f
                // Keeps shadow edges still while the camera moves.
                stable = true
                lispsm = false
            })
            .build(engine, sun)
        scene.addEntity(sun)
    }

    private fun setUpView() {
        view.scene = scene
        view.camera = camera
        view.colorGrading = colours
        view.setVisibleLayers(Models.NOT_IN_MIRROR, Models.NOT_IN_MIRROR)
        // Multisampling below smooths the edges, so a second pass over the whole screen is not needed.
        view.antiAliasing = View.AntiAliasing.NONE
        // Thin far edges, such as kerbs, crawl and flicker without this. Phone GPUs do it almost for free.
        view.multiSampleAntiAliasingOptions = view.multiSampleAntiAliasingOptions.apply {
            enabled = true
            sampleCount = 4
        }
        // Dynamic resolution stays off: each change of size makes every edge jump, which looks like flickering.
    }

    private fun placeScenery(kind: PropKind, props: List<Prop>) {
        val transforms = engine.transformManager
        val matrix = Transform()
        val casts = kind != PropKind.HILL && kind != PropKind.CLOUD
        val copies = models.loadMany(kind.name.lowercase(), props.size, casts, look = if (kind == PropKind.HILL) track.hills else null, inMirror = kind in MIRROR_SCENERY)
        for (i in props.indices) {
            val prop = props[i]
            transforms.setTransform(transforms.getInstance(copies[i].root), matrix.set(prop.x, prop.y, prop.z, yaw = prop.yaw, scaleX = prop.scale))
        }
    }

    fun destroy() {
        stop()
        game.onEvent = null
        window.detach()
        firstPicture?.let { engine.destroyFence(it) }
        models.destroy()
        track.destroy()
        city?.destroy()
        signs?.destroy()
        light.indirectLight?.let { engine.destroyIndirectLight(it) }
        light.cubemap?.let { engine.destroyTexture(it) }
        sky.skybox?.let { engine.destroySkybox(it) }
        sky.cubemap?.let { engine.destroyTexture(it) }
        engine.destroyEntity(sun)
        engine.destroyRenderer(renderer)
        engine.destroyView(view)
        mirror.destroy()
        engine.destroyScene(scene)
        engine.destroyColorGrading(colours)
        engine.destroyCameraComponent(cameraEntity)
        EntityManager.get().destroy(sun)
        EntityManager.get().destroy(cameraEntity)
        engine.destroy()
    }

    private inner class WindowCallback : UiHelper.RendererCallback {
        override fun onNativeWindowChanged(surface: Surface) {
            swapChain?.let { engine.destroySwapChain(it) }
            swapChain = engine.createSwapChain(surface, window.swapChainFlags)
            surfaceView.display?.let { display.attach(renderer, it) }
        }

        override fun onDetachedFromSurface() {
            display.detach()
            swapChain?.let {
                engine.destroySwapChain(it)
                // The surface must not disappear while the GPU still draws into it.
                engine.flushAndWait()
            }
            swapChain = null
        }

        override fun onResized(width: Int, height: Int) {
            view.viewport = Viewport(0, 0, width, height)
            chase.aspect = width.toDouble() / height
            val fence = engine.createFence()
            fence.wait(Fence.Mode.FLUSH, Fence.WAIT_FOR_EVER)
            engine.destroyFence(fence)
        }
    }

    private companion object {
        const val PUFFS = 64
        const val DROPS = 48
        const val POINTER_SIZE = 2.6f
        const val POINTER_HEIGHT = 10f
        const val BLOCKS_AT_ONCE = 8

        /** Nanoseconds of loading on each screen refresh. */
        const val LOAD_FOR = 12_000_000L

        /** So many pictures are drawn, one after the other, before the race may start. */
        const val FIRST_PICTURES = 3
        val MIRROR_SCENERY = setOf(PropKind.HILL, PropKind.DONUT_ARCH)
        val WARM_UP_MIRROR = ScreenArea(0, 0, 64, 16)
    }
}
