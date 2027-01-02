package com.racinggame.app.render

import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.IndexBuffer
import com.google.android.filament.Material
import com.google.android.filament.MaterialInstance
import com.google.android.filament.RenderableManager
import com.google.android.filament.Scene
import com.google.android.filament.Texture
import com.google.android.filament.TextureSampler
import com.google.android.filament.VertexBuffer
import com.google.android.filament.VertexBuffer.AttributeType
import com.google.android.filament.VertexBuffer.VertexAttribute
import com.google.android.filament.android.TextureHelper
import racing.core.Board
import racing.core.BoardKind
import racing.core.PlaceKind
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/** Signs with real words: street names, shops and house numbers. Many of them share one picture, which is painted here. */
internal class SignMesh(private val engine: Engine, private val scene: Scene, files: AssetManager, font: Typeface) {
    /** Signs that fit on one picture, and where each of them is on it. */
    class Page {
        val boards = mutableListOf<Board>()
        val cells = HashMap<String, Cell>()
        var x = 0
        var y = 0
        var rowHeight = 0

        /** Only as high as needed. Its smaller copies need an even number of them. */
        val height get() = ((y + rowHeight + 31) / 32 * 32).coerceAtMost(SIZE)
    }

    class Cell(val x: Int, val y: Int, val width: Int, val height: Int)

    private val material: Material
    private val font = Typeface.create(font, Typeface.BOLD)
    private val looks = mutableListOf<MaterialInstance>()
    private val textures = mutableListOf<Texture>()
    private val vertices = mutableListOf<VertexBuffer>()
    private val indices = mutableListOf<IndexBuffer>()
    private val entities = mutableListOf<Int>()

    init {
        val code = files.readBuffer("materials/sign.filamat")
        material = Material.Builder().payload(code, code.remaining()).build(engine)
    }

    /** Divides the signs over as few pictures as possible. Equal signs are painted once. */
    fun pages(boards: List<Board>): List<Page> {
        val pages = mutableListOf(Page())
        for (board in boards.sortedBy { -heightOf(it) }) {
            val name = nameOf(board)
            val known = pages.firstOrNull { name in it.cells }
            if (known != null) {
                known.boards += board
                continue
            }
            val height = heightOf(board)
            val width = (height * board.width / board.height).roundToInt().coerceAtMost(SIZE)
            var page = pages.last()
            if (page.x + width > SIZE) {
                page.x = 0
                page.y += page.rowHeight
                page.rowHeight = 0
            }
            if (page.y + height > SIZE) page = Page().also { pages += it }
            page.cells[name] = Cell(page.x, page.y, width, height)
            page.boards += board
            page.x += width
            page.rowHeight = maxOf(page.rowHeight, height)
        }
        return pages.filter { it.boards.isNotEmpty() }
    }

    private fun nameOf(board: Board) = "${board.kind} ${board.place} ${board.text}"

    private fun heightOf(board: Board) = when (board.kind) {
        BoardKind.STREET, BoardKind.NAME -> 104
        BoardKind.PICTURE -> 128
        BoardKind.HOUSE_NUMBER -> 64
    }

    fun add(page: Page) {
        val bitmap = Bitmap.createBitmap(SIZE, page.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.rgb(250, 244, 230))
        for (board in page.boards.distinctBy(::nameOf)) paint(canvas, board, page.cells.getValue(nameOf(board)))
        val texture = Texture.Builder()
            .width(SIZE).height(page.height)
            .levels(LEVELS)
            .sampler(Texture.Sampler.SAMPLER_2D)
            .format(Texture.InternalFormat.SRGB8_A8)
            .usage(Texture.Usage.DEFAULT or Texture.Usage.GEN_MIPMAPPABLE)
            .build(engine)
        // Filament lets go of the picture by itself when it is on the GPU.
        TextureHelper.setBitmap(engine, texture, 0, bitmap)
        texture.generateMipmaps(engine)
        textures += texture
        val look = material.createInstance()
        look.setParameter("words", texture, TextureSampler(TextureSampler.MinFilter.LINEAR_MIPMAP_LINEAR, TextureSampler.MagFilter.LINEAR, TextureSampler.WrapMode.CLAMP_TO_EDGE).apply { anisotropy = 4f })
        looks += look
        shape(page, look)
    }

    private val brush = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pen = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply { textAlign = Paint.Align.CENTER }

    private fun paint(canvas: Canvas, board: Board, cell: Cell) {
        val left = cell.x.toFloat()
        val top = cell.y.toFloat()
        val right = left + cell.width
        val bottom = top + cell.height
        val colour = colourOf(board)
        val isPicture = board.kind == BoardKind.PICTURE
        canvas.save()
        canvas.clipRect(left, top, right, bottom)
        brush.color = if (isPicture) colour else Color.rgb(250, 244, 230)
        canvas.drawRect(left, top, right, bottom, brush)
        brush.color = if (isPicture) Color.rgb(255, 248, 228) else colour
        val edge = cell.height * 0.06f
        canvas.drawRoundRect(left + edge, top + edge, right - edge, bottom - edge, edge * 2, edge * 2, brush)
        pen.typeface = if (isPicture) Typeface.DEFAULT else font
        pen.color = if (isPicture) Color.BLACK else Color.WHITE
        pen.textSize = cell.height * if (isPicture) 0.68f else 0.56f
        val room = cell.width - cell.height * 0.3f
        val wide = pen.measureText(board.text)
        // Long names get smaller letters, and very long ones are cut off.
        val isNumber = board.kind == BoardKind.HOUSE_NUMBER
        if (wide > room) pen.textSize *= if (isNumber) room / wide else maxOf(room / wide, 0.5f)
        val text = if (isNumber) board.text else TextUtils.ellipsize(board.text, pen, room, TextUtils.TruncateAt.END).toString()
        canvas.drawText(text, (left + right) / 2, (top + bottom) / 2 - (pen.ascent() + pen.descent()) / 2, pen)
        canvas.restore()
    }

    private fun colourOf(board: Board): Int = when (board.kind) {
        BoardKind.STREET, BoardKind.HOUSE_NUMBER -> Color.rgb(24, 86, 200)
        else -> when (board.place) {
            PlaceKind.FOOD -> Color.rgb(232, 66, 54)
            PlaceKind.SHOP -> Color.rgb(124, 77, 232)
            PlaceKind.HEALTH -> Color.rgb(20, 150, 98)
            PlaceKind.MONEY -> Color.rgb(20, 120, 88)
            PlaceKind.SCHOOL -> Color.rgb(214, 120, 0)
            PlaceKind.WORSHIP -> Color.rgb(38, 96, 210)
            PlaceKind.CIVIC -> Color.rgb(38, 118, 196)
            PlaceKind.TRAIN -> Color.rgb(218, 88, 16)
            PlaceKind.SIGHT -> Color.rgb(200, 62, 140)
            PlaceKind.PARK, null -> Color.rgb(48, 136, 44)
        }
    }

    private fun shape(page: Page, look: MaterialInstance) {
        val faces = page.boards.sumOf { if (it.twoSided) 2L else 1L }.toInt()
        val corners = ByteBuffer.allocateDirect(faces * 4 * STRIDE).order(ByteOrder.nativeOrder())
        val order = ByteBuffer.allocateDirect(faces * 6 * 4).order(ByteOrder.nativeOrder())
        val positions = FloatArray(faces * 12)
        val frame = FloatArray(4)
        var count = 0
        for (board in page.boards) {
            val cell = page.cells.getValue(nameOf(board))
            for (side in if (board.twoSided) floatArrayOf(1f, -1f) else floatArrayOf(1f)) {
                val fx = board.faceX * side
                val fz = board.faceZ * side
                // From left to right for someone who looks at this side.
                val rx = fz * board.width / 2
                val rz = -fx * board.width / 2
                for (k in 0 until 4) {
                    val right = if (k == 1 || k == 2) 1f else -1f
                    val up = if (k >= 2) 1f else -1f
                    val x = board.x + rx * right + fx * THICK
                    val y = board.y + board.height / 2 * up
                    val z = board.z + rz * right + fz * THICK
                    corners.putFloat(x).putFloat(y).putFloat(z)
                    corners.putNormal(fx, 0f, fz, frame)
                    corners.putFloat((cell.x + if (right > 0f) cell.width - 0.5f else 0.5f) / SIZE)
                    corners.putFloat((cell.y + if (up > 0f) 0.5f else cell.height - 0.5f) / page.height)
                    positions[(count + k) * 3] = x; positions[(count + k) * 3 + 1] = y; positions[(count + k) * 3 + 2] = z
                }
                for (k in intArrayOf(0, 1, 2, 0, 2, 3)) order.putInt(count + k)
                count += 4
            }
        }
        corners.flip()
        order.flip()
        val buffer = VertexBuffer.Builder()
            .vertexCount(count)
            .bufferCount(1)
            .attribute(VertexAttribute.POSITION, 0, AttributeType.FLOAT3, 0, STRIDE)
            .attribute(VertexAttribute.TANGENTS, 0, AttributeType.SHORT4, 12, STRIDE)
            .normalized(VertexAttribute.TANGENTS)
            .attribute(VertexAttribute.UV0, 0, AttributeType.FLOAT2, 20, STRIDE)
            .build(engine)
        buffer.setBufferAt(engine, 0, corners)
        vertices += buffer
        val triangles = IndexBuffer.Builder().indexCount(faces * 6).bufferType(IndexBuffer.Builder.IndexType.UINT).build(engine)
        triangles.setBuffer(engine, order)
        indices += triangles
        val entity = EntityManager.get().create()
        RenderableManager.Builder(1)
            .geometry(0, RenderableManager.PrimitiveType.TRIANGLES, buffer, triangles)
            .material(0, look)
            .boundingBox(boxAround(positions))
            .castShadows(false)
            .receiveShadows(true)
            .build(engine, entity)
        // Nobody can read them in the small mirror.
        engine.renderableManager.let { it.setLayerMask(it.getInstance(entity), 0xff, Models.NOT_IN_MIRROR) }
        scene.addEntity(entity)
        entities += entity
    }

    fun destroy() {
        for (entity in entities) {
            scene.remove(entity)
            engine.destroyEntity(entity)
            EntityManager.get().destroy(entity)
        }
        for (buffer in vertices) engine.destroyVertexBuffer(buffer)
        for (buffer in indices) engine.destroyIndexBuffer(buffer)
        for (look in looks) engine.destroyMaterialInstance(look)
        for (texture in textures) engine.destroyTexture(texture)
        engine.destroyMaterial(material)
    }

    private companion object {
        const val SIZE = 2048

        /** Smaller copies for far away, down to where the words of neighbours would mix. */
        const val LEVELS = 5
        const val STRIDE = 28

        /** Half of the thickness of a sign, so its two sides are apart. */
        const val THICK = 0.06f
    }
}
