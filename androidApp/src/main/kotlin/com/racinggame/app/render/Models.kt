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
internal class Models(private val engine: Engine, private val scene: Scene, private val files: AssetManager) {
    private val materials = UbershaderProvider(engine)
    private val loader = AssetLoader(engine, materials, EntityManager.get())
    private val resources = ResourceLoader(engine)
    private val loaded = mutableListOf<FilamentAsset>()

    // Every model uses the same toy material. Sharing one copy saves work between draws.
    private var toy: MaterialInstance? = null

    fun load(name: String, shadows: Boolean = true): FilamentAsset {
        val asset = checkNotNull(loader.createAsset(files.readBuffer("models/$name.glb"))) { "Cannot read $name" }
        finish(asset, shadows)
        return asset
    }

    fun loadMany(name: String, count: Int, shadows: Boolean, look: MaterialInstance? = null): List<FilamentInstance> {
        val copies = arrayOfNulls<FilamentInstance>(count)
        val asset = checkNotNull(loader.createInstancedAsset(files.readBuffer("models/$name.glb"), copies)) { "Cannot read $name" }
        finish(asset, shadows, look)
        return copies.map { checkNotNull(it) }
    }

    private fun finish(asset: FilamentAsset, shadows: Boolean, look: MaterialInstance? = null) {
        resources.loadResources(asset)
        asset.releaseSourceData()
        val renderables = engine.renderableManager
        // Not asset.renderableEntities: that lists only the first copy of a model loaded many times.
        for (entity in asset.entities) {
            if (!renderables.hasComponent(entity)) continue
            val renderable = renderables.getInstance(entity)
            for (part in 0 until renderables.getPrimitiveCount(renderable)) {
                val shared = look ?: toy ?: renderables.getMaterialInstanceAt(renderable, part).also { toy = it }
                renderables.setMaterialInstanceAt(renderable, part, shared)
            }
            renderables.setCastShadows(renderable, shadows)
        }
        scene.addEntities(asset.entities)
        loaded += asset
    }

    fun destroy() {
        for (asset in loaded) scene.removeEntities(asset.entities)
        // The model that owns the shared material came early, so the newest go first.
        for (asset in loaded.asReversed()) loader.destroyAsset(asset)
        resources.destroy()
        loader.destroy()
        materials.destroyMaterials()
        materials.destroy()
    }
}
