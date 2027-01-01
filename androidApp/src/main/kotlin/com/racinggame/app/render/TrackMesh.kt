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
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Puts the shared road shape on the GPU. */
internal class TrackMesh(private val engine: Engine, private val scene: Scene, files: AssetManager, shape: TrackGeometry) {
    private val material: Material
    private val vertices: VertexBuffer

    /** For grass hills, which should not shine like toys. */
    val hills: MaterialInstance
    private val indices: IndexBuffer
    private val entity = EntityManager.get().create()

    init {
        val code = files.readBuffer("materials/toy.filamat")
        material = Material.Builder().payload(code, code.remaining()).build(engine)
        material.defaultInstance.setParameter("roughness", 0.8f)
        hills = material.createInstance("hills")
        hills.setParameter("roughness", 1f)

        val count = shape.positions.size / 3
        check(count <= 65536) { "The track needs 32-bit indices" }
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

        val order = ByteBuffer.allocateDirect(shape.indices.size * 2).order(ByteOrder.nativeOrder())
        for (i in shape.indices) order.putShort(i.toShort())
        order.flip()
        indices = IndexBuffer.Builder().indexCount(shape.indices.size).bufferType(IndexBuffer.Builder.IndexType.USHORT).build(engine)
        indices.setBuffer(engine, order)

        RenderableManager.Builder(1)
            .geometry(0, RenderableManager.PrimitiveType.TRIANGLES, vertices, indices)
            .material(0, material.defaultInstance)
            .boundingBox(Box(-58f, 0f, 22f, 430f, 1f, 430f))
            .culling(false)
            .castShadows(false)
            .receiveShadows(true)
            .build(engine, entity)
        scene.addEntity(entity)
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
            val size = sqrt(nx * nx + ny * ny)
            val tx = ny / size
            val ty = -nx / size
            MathUtils.packTangentFrame(tx, ty, 0f, -nz * ty, nz * tx, nx * ty - ny * tx, nx, ny, nz, frame)
            for (value in frame) out.putShort((value * 32767f).roundToInt().toShort())
            for (k in 0..3) out.put((shape.colours[i * 4 + k] * 255f).roundToInt().toByte())
        }
        out.flip()
        return out
    }

    /** Call this after the hills are gone. */
    fun destroy() {
        scene.remove(entity)
        engine.destroyEntity(entity)
        EntityManager.get().destroy(entity)
        engine.destroyVertexBuffer(vertices)
        engine.destroyIndexBuffer(indices)
        engine.destroyMaterialInstance(hills)
        engine.destroyMaterial(material)
    }

    private companion object {
        const val STRIDE = 24
    }
}
