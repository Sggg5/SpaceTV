package com.pico.mydouyin.spatial.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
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
import kotlin.math.*

/**
 * Vision Pro–style luminous spatial-scan light sweep rendered on a transparent curved mesh
 * hugging the cinema screen during 2D <-> 3D transitions.
 */
internal class ScanSweepOverlay {
    val entity = Entity()

    private val material = UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {
        setCullingMode(MaterialCullingMode.NONE)
        setDepthTest(true)
        setDepthWrite(false)
        setApplyToneMapping(false)
        setBaseColor(Color4(1f, 1f, 1f, 0f))
        toGlobal()
    }

    private var activeTex: TextureResource? = null
    private var prevTex: TextureResource? = null
    private var freezeFrame: Bitmap? = null
    private var meshKey = ""
    private var visible = false

    fun setFreezeFrame(bmp: Bitmap?) {
        val old = freezeFrame
        freezeFrame = bmp
        if (old != null && old !== bmp && !old.isRecycled) runCatching { old.recycle() }
    }

    fun setMesh(spec: ViewSpec, aspect: Float, frame: CinemaFrame?) {
        val f = frame ?: return
        val key = "${spec.curveDeg}|${spec.zoom}|${spec.yaw}|${f.x}|${f.y}"
        if (key == meshKey) return
        val model = buildCurvedQuad(spec, f)
        val mesh = MeshResource.createWithMeshModel(
            model,
            BoundingBox(center = Vector3(0f, 0f, 0f), halfExtent = Vector3(spec.radius * 2f)),
            "ScanSweep-$key",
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

    /** Renders one radial prism ripple frame at [progress] in 0..1.
     *  [expandTo3D] = true: center -> outward (2D -> 3D).
     *  [expandTo3D] = false: outward -> center (3D -> 2D).
     */
    fun update(progress: Float, expandTo3D: Boolean) {
        val p = progress.coerceIn(0f, 1f)
        val bmp = renderRadialBitmap(p, expandTo3D)
        val tex = TextureResource.create(bmp)
        tex.toGlobal()
        material.setBaseColorTexture(tex)
        prevTex?.let { runCatching { it.close() } }
        prevTex = activeTex
        activeTex = tex
        bmp.recycle()
        // When we have the real frozen last video frame, hold full opacity while the new 3D/2D
        // surface initializes, then smoothly dissolve directly onto the live frame!
        val alpha = if (freezeFrame != null) {
            when {
                p < 0.80f -> 1f
                else -> ((1f - p) / 0.20f).coerceIn(0f, 1f).pow(1.2f)
            }
        } else {
            sin(p * PI.toFloat()).coerceIn(0f, 1f).pow(0.45f)
        }
        material.setBaseColor(Color4(1f, 1f, 1f, alpha))
        visible = true
    }

    fun hide() {
        if (!visible) return
        visible = false
        material.setBaseColor(Color4(1f, 1f, 1f, 0f))
        setFreezeFrame(null)
    }

    fun release() {
        visible = false
        setFreezeFrame(null)
        runCatching { prevTex?.close() }
        runCatching { activeTex?.close() }
        runCatching { material.close() }
        prevTex = null
        activeTex = null
    }

    /** Renders two delicate, ultra-soft, translucent organic white water-wave lines sweeping
     *  across the real frozen video frame:
     *  [expandTo3D] = true: left -> right (2D -> 3D).
     *  [expandTo3D] = false: right -> left (3D -> 2D).
     */
    private fun renderRadialBitmap(progress: Float, expandTo3D: Boolean): Bitmap {
        val w = 768
        val h = 432
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val wf = w.toFloat()
        val hf = h.toFloat()

        // 0. Draw frozen real last video frame underneath so ZERO black flash appears!
        freezeFrame?.takeIf { !it.isRecycled }?.let { snap ->
            canvas.drawBitmap(snap, null, android.graphics.RectF(0f, 0f, wf, hf), Paint(Paint.FILTER_BITMAP_FLAG))
        }

        // Direction: 2D->3D sweeps left->right; 3D->2D sweeps right->left
        val lp = if (expandTo3D) progress else (1f - progress)
        val env = sin(progress * PI.toFloat()).coerceIn(0f, 1f).pow(0.55f)

        // Two delicate, ultra-soft, translucent organic white water-wave lines (BlurMaskFilter)
        val waves = listOf(
            Triple(lp, 1.0f, wf * 0.022f),
            Triple((lp - if (expandTo3D) 0.09f else -0.09f).coerceIn(-0.2f, 1.2f), 0.45f, wf * 0.015f),
        )
        val segs = 96
        for ((wp, strength, band) in waves) {
            if (wp <= -0.10f || wp >= 1.10f) continue
            val baseX = wp * wf
            val path = android.graphics.Path()
            for (i in 0..segs) {
                val fy = i.toFloat() / segs
                val py = fy * hf
                val wave = (
                    sin(fy * PI.toFloat() * 3.5f + progress * 4.5f) * 0.55f +
                        sin(fy * PI.toFloat() * 7.0f - progress * 3.2f) * 0.30f +
                        cos(fy * PI.toFloat() * 11.0f + progress * 5.0f) * 0.15f
                    ) * (band * 0.85f)
                val px = baseX + wave
                if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
            }
            // Soft diffused outer halo
            val glowAlpha = (env * strength * 42f).toInt().coerceIn(0, 255)
            val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = band * 1.15f
                maskFilter = android.graphics.BlurMaskFilter((band * 0.65f).coerceAtLeast(1f), android.graphics.BlurMaskFilter.Blur.NORMAL)
                color = (glowAlpha shl 24) or 0xF5F8FF
            }
            canvas.drawPath(path, glowPaint)
            // Airy translucent white water band
            val midAlpha = (env * strength * 62f).toInt().coerceIn(0, 255)
            val midPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = band * 0.46f
                maskFilter = android.graphics.BlurMaskFilter((band * 0.28f).coerceAtLeast(1f), android.graphics.BlurMaskFilter.Blur.NORMAL)
                color = (midAlpha shl 24) or 0xFFFFFF
            }
            canvas.drawPath(path, midPaint)
            // Whisper-thin crest highlight
            val crestAlpha = (env * strength * 92f).toInt().coerceIn(0, 255)
            val crestPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = band * 0.14f
                color = (crestAlpha shl 24) or 0xFFFFFF
            }
            canvas.drawPath(path, crestPaint)
        }
        return bmp
    }

    private fun buildCurvedQuad(v: ViewSpec, f: CinemaFrame): MeshModel {
        val k = 0.992f
        val points = mutableListOf<Vector3>()
        val normals = mutableListOf<Vector3>()
        val textures = mutableListOf<Vector2>()
        val indices = mutableListOf<Int>()
        val angle = v.yaw * PI.toFloat() / 180f
        val c = cos(angle)
        val s = sin(angle)
        val distance = cinemaDistance
        val half = cinemaHalfSize(v.zoom)
        val halfWidth = f.x * half
        val halfAngle = (v.curveDeg.coerceIn(0, 160) * 0.5f) * PI.toFloat() / 180f
        val segments = if (halfAngle > 0.001f) 48 else 1
        for (j in 0..1) {
            val localY = (if (j == 0) -f.y else f.y) * half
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
}
