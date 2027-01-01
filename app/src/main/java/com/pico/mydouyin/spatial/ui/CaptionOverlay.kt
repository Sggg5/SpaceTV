package com.pico.mydouyin.spatial.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.pico.spatial.core.ecs.*
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MeshModel
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.TextureResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Vector2
import com.pico.spatial.core.math.Vector3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

// What the caption layer currently needs to draw, derived from the same sources as CaptionLine.
internal data class CaptionSnapshot(
    val text: String = "",
    val bitmaps: List<Bitmap> = emptyList(),
    val size: Int = 1,
    val background: Int = 2,
    val position: Int = 2
) {
    val empty: Boolean get() = text.isBlank() && bitmaps.isEmpty()
}

// For flat / curved / cinema screens the subtitles are no longer a floating attachment window:
// they are a transparent textured quad that follows the video mesh and sits a hair in front of it,
// so the text reads as part of the picture. VR180 / 360 keep the spatial caption panel.
internal class CaptionOverlay {
    val entity = Entity()
    // toGlobal(): the material outlives the composition call that created it, exactly like the
    // stage's VideoMaterial/SurfaceRenderTexture. Local resources are reclaimed automatically.
    // MASKED renders in the opaque/alpha-test pass and writes exact hardware Z ONLY on text pixels,
    // making it 100% impossible for the transparent video screen to ever occlude subtitles from any angle!
    private val material = UnlitMaterial.create(BlendingMode.MASKED).apply {
        setOpacityThreshold(0.35f)
        setCullingMode(MaterialCullingMode.NONE)
        setDepthTest(true)
        setDepthWrite(true)
        setApplyToneMapping(false)
        setBaseColor(Color4(1f, 1f, 1f, 0f))
        toGlobal()
    }
    private var meshKey = ""
    private var visible = false
    private var active: TextureResource? = null
    private var replaced: TextureResource? = null

    fun setMesh(spec: ViewSpec, aspect: Float, frame: CinemaFrame?) {
        val key = "${spec.hashCode()}|$aspect|${frame?.width}x${frame?.height}"
        if (key == meshKey) return
        val model = captionOverlayModel(spec, aspect, frame)
        val mesh = MeshResource.createWithMeshModel(
            model,
            BoundingBox(center = Vector3(0f, 0f, 0f), halfExtent = Vector3(spec.radius * 2f)),
            "CaptionOverlay-$key"
        )
        val component = entity.components[ModelComponent::class.java]
        if (component == null) {
            entity.components.set(ModelComponent(mesh, material))
            entity.components.set(TransformComponent())
        } else component.mesh = mesh
        meshKey = key
        android.util.Log.i("Projection","Caption overlay mesh $key")
    }

    fun show(state: CaptionSnapshot, aspect: Float) {
        val bitmap = renderCaptionBitmap(state, aspect)
        if (bitmap == null) {
            hide()
            return
        }
        val texture = TextureResource.create(bitmap)
        texture.toGlobal()
        material.setBaseColorTexture(texture)
        // Close the texture replaced one update earlier: it has been out of the material for a
        // whole subtitle interval, and every update releases the one before it, so a long movie
        // never accumulates caption textures.
        replaced?.let { old -> runCatching { old.close() } }
        replaced = active
        active = texture
        android.util.Log.d("Projection","Caption overlay burn ${bitmap.width}x${bitmap.height} chars=${state.text.length}")
        // The entity stays enabled for its whole life; visibility is only the quad's alpha so
        // subtitle gaps never toggle scene nodes on and off.
        if (!visible) {
            visible = true
            material.setBaseColor(Color4(1f, 1f, 1f, 1f))
        }
    }

    fun hide() {
        if (!visible) return
        visible = false
        material.setBaseColor(Color4(1f, 1f, 1f, 0f))
    }

    // Stage teardown: the root entity already destroyed the quad; drop the GPU resources it held.
    fun release() {
        visible = false
        runCatching { replaced?.close() }
        runCatching { active?.close() }
        runCatching { material.close() }
        replaced = null
        active = null
    }
}

// 0.996 pulls the quad 0.4% toward the viewer along the view ray: far deeper than the depth
// buffer step, far smaller than a pixel of visible shrink.
private const val CAPTION_OVERLAY_PULL = 0.996f

private fun captionOverlayModel(spec: ViewSpec, aspect: Float, frame: CinemaFrame?): MeshModel {
    val k = CAPTION_OVERLAY_PULL
    if (frame == null) {
        val base = projectionModel(spec, aspect, null)
        return MeshModel(
            positions = base.positions.map { Vector3(it.x * k, it.y * k, it.z * k) },
            triangleIndices = base.triangleIndices,
            normals = base.normals,
            uv0 = base.uv0
        )
    }
    // Cinema: curved equal-arc-length cylinder matching cinemaModel (no ambient dome),
    // pulled forward along the normal so subtitles never tuck behind a curved screen!
    val half = cinemaHalfSize(spec.zoom)
    val angle = spec.yaw * PI.toFloat() / 180f
    val c = cos(angle)
    val s = sin(angle)
    val distance = cinemaDistance
    val halfWidth = frame.x * half
    val halfAngle = (spec.curveDeg.coerceIn(0, 160) * 0.5f) * PI.toFloat() / 180f
    val segments = if (halfAngle > 0.001f) 64 else 1
    // Float subtitles cleanly 65cm in front of the 5m cinema screen so transparent sorting
    // always places them in front of the video mesh with unmistakable spatial depth.
    val normalOffset = 0.65f
    val points = ArrayList<Vector3>(2 * (segments + 1))
    val normals = ArrayList<Vector3>(2 * (segments + 1))
    val uv = ArrayList<Vector2>(2 * (segments + 1))
    val indices = ArrayList<Int>(segments * 6)
    for (j in 0..1) {
        val localY = (if (j == 0) -frame.y else frame.y) * half
        val t = j.toFloat()
        for (i in 0..segments) {
            val fracU = i.toFloat() / segments
            val localX: Float
            val localZ: Float
            val nx: Float
            val nz: Float
            if (halfAngle > 0.001f) {
                val radius = halfWidth / halfAngle
                val a = (fracU * 2f - 1f) * halfAngle
                localX = radius * sin(a)
                localZ = radius * (1f - cos(a))
                nx = -sin(a)
                nz = cos(a)
            } else {
                localX = (fracU * 2f - 1f) * halfWidth
                localZ = 0f
                nx = 0f
                nz = 1f
            }
            val px = localX + nx * normalOffset
            val pz = localZ - distance + nz * normalOffset
            points.add(Vector3(px * c - pz * s, localY, px * s + pz * c))
            normals.add(Vector3(nx * c - nz * s, 0f, nx * s + nz * c))
            uv.add(Vector2(fracU, t))
        }
    }
    val stride = segments + 1
    for (i in 0 until segments) {
        val a = i
        val b = a + stride
        indices.addAll(listOf(a, a + 1, b, b, a + 1, b + 1))
    }
    return MeshModel(positions = points, triangleIndices = indices, normals = normals, uv0 = uv)
}

private val CAPTION_TEXT_SIZES = floatArrayOf(.046f, .056f, .069f, .084f)
private val CAPTION_IMAGE_FRACTIONS = floatArrayOf(.45f, .60f, .75f, .90f)
private val CAPTION_BACKGROUND_ALPHA = floatArrayOf(0f, .32f, .65f, 1f)

internal fun renderCaptionBitmap(state: CaptionSnapshot, aspect: Float): Bitmap? {
    if (state.empty) return null
    val ratio = aspect.coerceIn(.25f, 4f)
    val longSide = 1600
    val w = if (ratio >= 1f) longSide else (longSide * ratio).roundToInt().coerceAtLeast(64)
    val h = if (ratio >= 1f) (longSide / ratio).roundToInt().coerceAtLeast(64) else longSide
    val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val centerY = when (state.position.coerceIn(0, 2)) {
        0 -> .16f
        1 -> .50f
        else -> .885f
    } * h
    if (state.bitmaps.isNotEmpty()) drawCaptionImages(canvas, w, h, centerY, state)
    else drawCaptionText(canvas, w, h, centerY, state)
    return bitmap
}

private fun drawCaptionText(canvas: Canvas, w: Int, h: Int, centerY: Float, state: CaptionSnapshot) {
    val unit = min(h.toFloat(), w * .9f)
    val px = unit * CAPTION_TEXT_SIZES[state.size.coerceIn(0, 3)]
    val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFEAEAEA.toInt()
        textSize = px
        typeface = Typeface.DEFAULT_BOLD
    }
    val maxWidth = (w * .88f).toInt().coerceAtLeast(1)
    val layout = StaticLayout.Builder.obtain(state.text, 0, state.text.length, paint, maxWidth)
        .setAlignment(Layout.Alignment.ALIGN_CENTER)
        .setIncludePad(false)
        .setLineSpacing(0f, 1.22f)
        .build()
    var textWidth = 0f
    for (line in 0 until layout.lineCount) textWidth = maxOf(textWidth, layout.getLineWidth(line))
    val padH = px * .6f
    val padV = px * .22f
    val plateW = (textWidth + padH * 2).coerceAtMost(w * .98f)
    val plateH = layout.height + padV * 2
    val top = (centerY - plateH / 2).coerceIn(h * .02f, (h * .98f - plateH).coerceAtLeast(h * .02f))
    val left = (w - plateW) / 2f
    val alpha = CAPTION_BACKGROUND_ALPHA[state.background.coerceIn(0, 3)]
    if (alpha > 0f) {
        val plate = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb((alpha * 255).toInt(), 0, 0, 0) }
        val radius = px * .46f
        canvas.drawRoundRect(RectF(left, top, left + plateW, top + plateH), radius, radius, plate)
    }
    canvas.save()
    canvas.translate((w - maxWidth) / 2f, top + padV)
    layout.draw(canvas)
    canvas.restore()
}

private fun drawCaptionImages(canvas: Canvas, w: Int, h: Int, centerY: Float, state: CaptionSnapshot) {
    val fraction = CAPTION_IMAGE_FRACTIONS[state.size.coerceIn(0, 3)] * w
    val maxHeight = h * .30f
    val items = state.bitmaps.map { bmp ->
        var dw = fraction
        var dh = dw * bmp.height / bmp.width.toFloat()
        if (dh > maxHeight) {
            dh = maxHeight
            dw = dh * bmp.width / bmp.height.toFloat()
        }
        Triple(bmp, dw, dh)
    }
    val gap = h * .01f
    val total = items.sumOf { it.third.toDouble() }.toFloat() + gap * (items.size - 1)
    var y = (centerY - total / 2).coerceIn(h * .02f, (h * .98f - total).coerceAtLeast(h * .02f))
    val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    for ((bmp, dw, dh) in items) {
        val left = (w - dw) / 2f
        canvas.drawBitmap(bmp, null, RectF(left, y, left + dw, y + dh), paint)
        y += dh + gap
    }
}
