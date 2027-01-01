package com.racinggame.app.render

import android.content.res.AssetManager
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.MaterialInstance
import com.google.android.filament.Scene
import com.google.android.filament.gltfio.AssetLoader
import com.google.android.filament.gltfio.FilamentAsset
import com.google.android.filament.gltfio.FilamentInstance
import com.google.android.filament.gltfio.ResourceLoader
import com.google.android.filament.gltfio.UbershaderProvider
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal fun AssetManager.readBuffer(path: String): ByteBuffer {
    val bytes = open(path).use { it.readBytes() }
    return ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder()).put(bytes).apply { rewind() }
}

/** Loads the .glb models and owns their memory on the GPU. */
internal class Models(private val engine: Engine, private val scene: Scene, private val files: AssetManager, private val toys: MaterialInstance) {
    private val materials = UbershaderProvider(engine)
    private val loader = AssetLoader(engine, materials, EntityManager.get())
    private val resources = ResourceLoader(engine)
    private val loaded = mutableListOf<FilamentAsset>()

    fun load(name: String, shadows: Boolean = true): FilamentAsset {
        val asset = checkNotNull(loader.createAsset(files.readBuffer("models/$name.glb"))) { "Cannot read $name" }
        finish(asset, shadows)
        return asset
    }

    fun loadMany(name: String, count: Int, shadows: Boolean, look: MaterialInstance? = null, inMirror: Boolean = true): List<FilamentInstance> {
        val copies = arrayOfNulls<FilamentInstance>(count)
        val asset = checkNotNull(loader.createInstancedAsset(files.readBuffer("models/$name.glb"), copies)) { "Cannot read $name" }
        finish(asset, shadows, look, inMirror)
        return copies.map { checkNotNull(it) }
    }

    private fun finish(asset: FilamentAsset, shadows: Boolean, look: MaterialInstance? = null, inMirror: Boolean = true) {
        resources.loadResources(asset)
        asset.releaseSourceData()
        val renderables = engine.renderableManager
        // Not asset.renderableEntities: that lists only the first copy of a model loaded many times.
        for (entity in asset.entities) {
            if (!renderables.hasComponent(entity)) continue
            val renderable = renderables.getInstance(entity)
            for (part in 0 until renderables.getPrimitiveCount(renderable)) {
                // One simple material for every model saves a lot of GPU work.
                renderables.setMaterialInstanceAt(renderable, part, look ?: toys)
            }
            renderables.setCastShadows(renderable, shadows)
            if (!inMirror) renderables.setLayerMask(renderable, 0xff, NOT_IN_MIRROR)
        }
        scene.addEntities(asset.entities)
        loaded += asset
    }

    fun destroy() {
        for (asset in loaded) scene.removeEntities(asset.entities)
        for (asset in loaded) loader.destroyAsset(asset)
        resources.destroy()
        loader.destroy()
        materials.destroyMaterials()
        materials.destroy()
    }

    companion object {
        /** Layer for small scenery that nobody would notice in the small mirror. */
        const val NOT_IN_MIRROR = 2
    }
}
