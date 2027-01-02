package com.racinggame.app.render

import android.content.res.AssetManager
import com.google.android.filament.Box
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.IndexBuffer
import com.google.android.filament.Material
import com.google.android.filament.RenderableManager
import com.google.android.filament.Scene
import com.google.android.filament.VertexBuffer
import com.google.android.filament.VertexBuffer.AttributeType
import com.google.android.filament.VertexBuffer.VertexAttribute
import racing.core.CityBlock
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/** The buildings of a race through real streets. Each block is its own object, so blocks out of view cost nothing. */
internal class CityMesh(private val engine: Engine, private val scene: Scene, files: AssetManager) {
    private val material: Material
    private val vertices = mutableListOf<VertexBuffer>()
    private val indices = mutableListOf<IndexBuffer>()
    private val entities = mutableListOf<Int>()

    init {
        val code = files.readBuffer("materials/building.filamat")
        material = Material.Builder().payload(code, code.remaining()).build(engine)
    }

    fun add(block: CityBlock) {
        val count = block.positions.size / 3
        val corners = VertexBuffer.Builder()
            .vertexCount(count)
            .bufferCount(1)
            .attribute(VertexAttribute.POSITION, 0, AttributeType.FLOAT3, 0, STRIDE)
            .attribute(VertexAttribute.TANGENTS, 0, AttributeType.SHORT4, 12, STRIDE)
            .normalized(VertexAttribute.TANGENTS)
            .attribute(VertexAttribute.COLOR, 0, AttributeType.UBYTE4, 20, STRIDE)
            .normalized(VertexAttribute.COLOR)
            .attribute(VertexAttribute.UV0, 0, AttributeType.FLOAT2, 24, STRIDE)
            .build(engine)
        corners.setBufferAt(engine, 0, pack(block, count))
        vertices += corners

        val order = ByteBuffer.allocateDirect(block.indices.size * 4).order(ByteOrder.nativeOrder())
        for (i in block.indices) order.putInt(i)
        order.flip()
        val triangles = IndexBuffer.Builder().indexCount(block.indices.size).bufferType(IndexBuffer.Builder.IndexType.UINT).build(engine)
        triangles.setBuffer(engine, order)
        indices += triangles

        val entity = EntityManager.get().create()
        RenderableManager.Builder(1)
            .geometry(0, RenderableManager.PrimitiveType.TRIANGLES, corners, triangles)
            .material(0, material.defaultInstance)
            .boundingBox(boxAround(block.positions))
            .castShadows(true)
            .receiveShadows(true)
            .build(engine, entity)
        scene.addEntity(entity)
        entities += entity
    }

    private fun pack(block: CityBlock, count: Int): ByteBuffer {
        val out = ByteBuffer.allocateDirect(count * STRIDE).order(ByteOrder.nativeOrder())
        val frame = FloatArray(4)
        for (i in 0 until count) {
            for (k in 0..2) out.putFloat(block.positions[i * 3 + k])
            out.putNormal(block.normals[i * 3], block.normals[i * 3 + 1], block.normals[i * 3 + 2], frame)
            for (k in 0..2) out.put((block.colours[i * 3 + k] * 255f).roundToInt().toByte())
            out.put(255.toByte())
            out.putFloat(block.windows[i * 2])
            out.putFloat(block.windows[i * 2 + 1])
        }
        out.flip()
        return out
    }

    fun destroy() {
        for (entity in entities) {
            scene.remove(entity)
            engine.destroyEntity(entity)
            EntityManager.get().destroy(entity)
        }
        for (buffer in vertices) engine.destroyVertexBuffer(buffer)
        for (buffer in indices) engine.destroyIndexBuffer(buffer)
        engine.destroyMaterial(material)
    }

    private companion object {
        const val STRIDE = 32
    }
}

internal fun boxAround(positions: FloatArray): Box {
    val low = FloatArray(3) { axis -> (axis until positions.size step 3).minOf { positions[it] } }
    val high = FloatArray(3) { axis -> (axis until positions.size step 3).maxOf { positions[it] } }
    return Box(
        (low[0] + high[0]) / 2, (low[1] + high[1]) / 2, (low[2] + high[2]) / 2,
        (high[0] - low[0]) / 2, (high[1] - low[1]) / 2, (high[2] - low[2]) / 2,
    )
}
