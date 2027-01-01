package com.racinggame.app.render

import android.content.res.AssetManager
import com.google.android.filament.Box
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.IndexBuffer
import com.google.android.filament.Material
import com.google.android.filament.MaterialInstance
import com.google.android.filament.MathUtils
import com.google.android.filament.RenderableManager
import com.google.android.filament.Scene
import com.google.android.filament.VertexBuffer
import com.google.android.filament.VertexBuffer.AttributeType
import com.google.android.filament.VertexBuffer.VertexAttribute
import racing.core.TrackGeometry
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Puts the shared road shape on the GPU. */
internal class TrackMesh(private val engine: Engine, private val scene: Scene, files: AssetManager, shape: TrackGeometry) {
    private val material: Material
    private val vertices: VertexBuffer

    /** For grass hills, which should not shine like toys. */
    val hills: MaterialInstance

    /** Shiny plastic, for all models. */
    val toys: MaterialInstance
    private val indices: IndexBuffer
    private val entity = EntityManager.get().create()

    init {
        val code = files.readBuffer("materials/toy.filamat")
        material = Material.Builder().payload(code, code.remaining()).build(engine)
        material.defaultInstance.setParameter("roughness", 0.8f)
        material.defaultInstance.setParameter("reflectance", 0.2f)
        hills = material.createInstance("hills")
        hills.setParameter("roughness", 1f)
        hills.setParameter("reflectance", 0.2f)
        toys = material.createInstance("toys")
        toys.setParameter("roughness", TOY_ROUGHNESS)
        toys.setParameter("reflectance", 0.5f)

        val count = shape.positions.size / 3
        vertices = VertexBuffer.Builder()
            .vertexCount(count)
            .bufferCount(1)
            .attribute(VertexAttribute.POSITION, 0, AttributeType.FLOAT3, 0, STRIDE)
            .attribute(VertexAttribute.TANGENTS, 0, AttributeType.SHORT4, 12, STRIDE)
            .normalized(VertexAttribute.TANGENTS)
            .attribute(VertexAttribute.COLOR, 0, AttributeType.UBYTE4, 20, STRIDE)
            .normalized(VertexAttribute.COLOR)
            .build(engine)
        vertices.setBufferAt(engine, 0, pack(shape, count))

        val order = ByteBuffer.allocateDirect(shape.indices.size * 4).order(ByteOrder.nativeOrder())
        for (i in shape.indices) order.putInt(i)
        order.flip()
        indices = IndexBuffer.Builder().indexCount(shape.indices.size).bufferType(IndexBuffer.Builder.IndexType.UINT).build(engine)
        indices.setBuffer(engine, order)

        RenderableManager.Builder(1)
            .geometry(0, RenderableManager.PrimitiveType.TRIANGLES, vertices, indices)
            .material(0, material.defaultInstance)
            .boundingBox(shape.box())
            .culling(false)
            .castShadows(false)
            .receiveShadows(true)
            .build(engine, entity)
        scene.addEntity(entity)
    }

    private fun TrackGeometry.box(): Box {
        val low = FloatArray(3) { axis -> (axis until positions.size step 3).minOf { positions[it] } }
        val high = FloatArray(3) { axis -> (axis until positions.size step 3).maxOf { positions[it] } }
        return Box(
            (low[0] + high[0]) / 2, (low[1] + high[1]) / 2, (low[2] + high[2]) / 2,
            (high[0] - low[0]) / 2, (high[1] - low[1]) / 2, (high[2] - low[2]) / 2,
        )
    }

    private fun pack(shape: TrackGeometry, count: Int): ByteBuffer {
        val out = ByteBuffer.allocateDirect(count * STRIDE).order(ByteOrder.nativeOrder())
        val frame = FloatArray(4)
        for (i in 0 until count) {
            for (k in 0..2) out.putFloat(shape.positions[i * 3 + k])
            val nx = shape.normals[i * 3]
            val ny = shape.normals[i * 3 + 1]
            val nz = shape.normals[i * 3 + 2]
            // Any direction along the surface works, because there are no textures.
            val flat = abs(nz) > 0.9f
            val size = if (flat) sqrt(nz * nz + ny * ny) else sqrt(nx * nx + ny * ny)
            val tx = if (flat) 0f else ny / size
            val ty = if (flat) nz / size else -nx / size
            val tz = if (flat) -ny / size else 0f
            MathUtils.packTangentFrame(tx, ty, tz, ny * tz - nz * ty, nz * tx - nx * tz, nx * ty - ny * tx, nx, ny, nz, frame)
            for (value in frame) out.putShort((value * 32767f).roundToInt().toShort())
            for (k in 0..3) out.put((shape.colours[i * 4 + k] * 255f).roundToInt().toByte())
        }
        out.flip()
        return out
    }

    /** Call this after all models are gone. */
    fun destroy() {
        scene.remove(entity)
        engine.destroyEntity(entity)
        EntityManager.get().destroy(entity)
        engine.destroyVertexBuffer(vertices)
        engine.destroyIndexBuffer(indices)
        engine.destroyMaterialInstance(hills)
        engine.destroyMaterialInstance(toys)
        engine.destroyMaterial(material)
    }

    private companion object {
        const val STRIDE = 24
        const val TOY_ROUGHNESS = 0.38f
    }
}
