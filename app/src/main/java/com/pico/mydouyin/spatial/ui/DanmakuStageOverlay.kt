package com.pico.mydouyin.spatial.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.Typeface
import com.pico.mydouyin.spatial.player.ActiveDanmaku
import com.pico.mydouyin.spatial.player.DanmakuLanes
import com.pico.mydouyin.spatial.player.DanmakuSettings
import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.TransformComponent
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
import kotlin.math.roundToInt
import kotlin.math.sin

// Pulls the transparent danmaku mesh 0.5% closer to the viewer than the movie screen
// (right between video and subtitles) so it hugs curved & flat cinema screens with zero z-fighting
// and ZERO opaque AttachmentPanel backing quad.
private const val DANMAKU_OVERLAY_PULL = 0.995f

internal class DanmakuStageOverlay {
    val entity = Entity()
    private val material = UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {
        setCullingMode(MaterialCullingMode.NONE)
        setDepthTest(true)
        setDepthWrite(false)
        setApplyToneMapping(false)
        setBaseColor(Color4(1f, 1f, 1f, 0f))
        toGlobal()
    }
    private var meshKey = ""
    private var visible = false
    private var activeTex: TextureResource? = null
    private var prevTex: TextureResource? = null
    private var reusableBitmap: Bitmap? = null
    private var bitmapW = 0
    private var bitmapH = 0

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.argb(210, 0, 0, 0)
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    fun setMesh(spec: ViewSpec, frame: CinemaFrame?, areaFraction: Float = 1f) {
        val f = frame ?: return
        val area = areaFraction.coerceIn(0.25f, 1f)
        val key = "${spec.curveDeg}|${spec.zoom}|${spec.yaw}|${f.x}|${f.y}|${(area * 100).roundToInt()}"
        if (key == meshKey) return
        val model = buildDanmakuCurvedQuad(spec, f, area)
        val mesh = MeshResource.createWithMeshModel(
            model,
            BoundingBox(center = Vector3(0f, 0f, 0f), halfExtent = Vector3(spec.radius * 2f)),
            "DanmakuOverlay-$key",
        )
        val comp = entity.components[ModelComponent::class.java]
        if (comp == null) {
            entity.components.set(ModelComponent(mesh, material))
            entity.components.set(TransformComponent())
        } else {
            comp.mesh = mesh
        }
        meshKey = key
    }

    fun update(
        items: List<ActiveDanmaku>,
        clockSec: Double,
        durationSec: Double,
        settings: DanmakuSettings,
        aspect: Float,
    ) {
        if (items.isEmpty()) {
            hide()
            return
        }
        val ratio = aspect.coerceIn(0.45f, 3.0f)
        // Render only the active top band (settings.area) at full 1920px width:
        // razor-sharp Full HD text while keeping pixel count smaller than full 1440x810!
        val longSide = 1920
        val fullW = if (ratio >= 1f) longSide else (longSide * ratio).roundToInt().coerceAtLeast(640)
        val fullH = if (ratio >= 1f) (longSide / ratio).roundToInt().coerceAtLeast(480) else longSide
        val area = settings.area.coerceIn(0.25f, 1f)
        val targetW = fullW
        val targetH = (fullH * area).roundToInt().coerceAtLeast(240)
        val bmp = if (reusableBitmap != null && bitmapW == targetW && bitmapH == targetH && !reusableBitmap!!.isRecycled) {
            reusableBitmap!!
        } else {
            reusableBitmap?.let { if (!it.isRecycled) runCatching { it.recycle() } }
            Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888).also {
                reusableBitmap = it
                bitmapW = targetW
                bitmapH = targetH
            }
        }
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)

        val textPx = (fullH * 0.044f * (settings.fontPercent / 100f)).coerceIn(28f, 68f)
        strokePaint.textSize = textPx
        strokePaint.strokeWidth = (textPx * 0.11f).coerceAtLeast(3.0f)
        fillPaint.textSize = textPx
        val alphaInt = settings.alpha(255).coerceIn(40, 255)
        val maxAreaH = targetH.toFloat()
        val rowCount = settings.rows(fullH.toFloat(), textPx).coerceAtLeast(4)
        val rowH = (maxAreaH / rowCount).coerceAtLeast(textPx * 1.18f)
        val travelSec = durationSec.coerceAtLeast(2.0)

        for (item in items) {
            val row = item.lane
            if (row < 0 || row >= rowCount) continue
            val y = textPx * 1.05f + row * rowH
            if (y > maxAreaH + textPx * 0.2f) continue
            val textWidth = fillPaint.measureText(item.text)
            val progress = ((clockSec - item.startSec) / travelSec).toFloat()
            if (progress < -0.05f || progress > 1.25f) continue
            val x = targetW - progress * (targetW + textWidth)
            val rgb = item.colorArgb or (0xFF shl 24)
            strokePaint.alpha = (alphaInt * 0.85f).roundToInt()
            fillPaint.color = (rgb and 0x00FFFFFF) or (alphaInt shl 24)
            canvas.drawText(item.text, x, y, strokePaint)
            canvas.drawText(item.text, x, y, fillPaint)
        }

        val tex = TextureResource.create(bmp)
        tex.toGlobal()
        material.setBaseColorTexture(tex)
        prevTex?.let { runCatching { it.close() } }
        prevTex = activeTex
        activeTex = tex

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

    fun release() {
        visible = false
        runCatching { prevTex?.close() }
        runCatching { activeTex?.close() }
        runCatching { material.close() }
        reusableBitmap?.let { if (!it.isRecycled) runCatching { it.recycle() } }
        prevTex = null
        activeTex = null
        reusableBitmap = null
    }
}

private fun buildDanmakuCurvedQuad(v: ViewSpec, f: CinemaFrame, areaFraction: Float = 1f): MeshModel {
    val k = DANMAKU_OVERLAY_PULL
    val area = areaFraction.coerceIn(0.25f, 1f)
    val angle = v.yaw * PI.toFloat() / 180f
    val c = cos(angle)
    val s = sin(angle)
    val distance = cinemaDistance
    val half = cinemaHalfSize(v.zoom)
    val halfWidth = f.x * half
    val halfAngle = (v.curveDeg.coerceIn(0, 160) * 0.5f) * PI.toFloat() / 180f
    val segments = if (halfAngle > 0.001f) 64 else 1

    val topY = f.y * half
    val bottomY = topY - (2f * f.y * half * area)

    val points = ArrayList<Vector3>(2 * (segments + 1))
    val normals = ArrayList<Vector3>(2 * (segments + 1))
    val textures = ArrayList<Vector2>(2 * (segments + 1))
    val indices = ArrayList<Int>(segments * 6)

    for (j in 0..1) {
        val localY = if (j == 0) bottomY else topY
        val t = if (j == 0) 0f else 1f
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
            val wz = localZ - distance
            points.add(Vector3((localX * c - wz * s) * k, localY * k, (localX * s + wz * c) * k))
            normals.add(Vector3(nx * c - nz * s, 0f, nx * s + nz * c))
            textures.add(Vector2(fracU, t))
        }
    }
    val stride = segments + 1
    for (i in 0 until segments) {
        val a = i
        val b = a + stride
        indices.addAll(listOf(a, a + 1, b, b, a + 1, b + 1))
    }
    return MeshModel(positions = points, triangleIndices = indices, normals = normals, uv0 = textures)
}
