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
    private var meshKey = ""
    private var visible = false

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

    /** Renders one sweep frame at [progress] in 0..1 (sweeping left -> right with aurora trail). */
    fun update(progress: Float) {
        val p = progress.coerceIn(0f, 1f)
        val bmp = renderSweepBitmap(p)
        val tex = TextureResource.create(bmp)
        tex.toGlobal()
        material.setBaseColorTexture(tex)
        prevTex?.let { runCatching { it.close() } }
        prevTex = activeTex
        activeTex = tex
        bmp.recycle()
        val envelope = sin(p * PI.toFloat()).coerceIn(0f, 1f)
        val alpha = (0.95f * envelope.pow(0.45f)).coerceIn(0f, 1f)
        material.setBaseColor(Color4(1f, 1f, 1f, alpha))
        visible = true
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
        prevTex = null
        activeTex = null
    }

    private fun renderSweepBitmap(progress: Float): Bitmap {
        val w = 768
        val h = 432
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val wf = w.toFloat()
        val hf = h.toFloat()
        val env = sin(progress * PI.toFloat()).coerceIn(0f, 1f).pow(0.42f)

        // 1. Subtle frosted midnight-aurora veil so hardware 3D init never blinks harsh black
        val veilAlpha = (env * 0xA8).toInt().coerceIn(0, 255)
        canvas.drawColor((veilAlpha shl 24) or 0x091326)

        // 2. Holographic spatial depth grid illuminated behind the sweeping prism edge
        val sweepX = (-0.22f + progress * 1.44f) * wf
        val tilt = -0.22f // diagonal dynamic tilt
        val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            strokeWidth = 1.6f
            style = Paint.Style.STROKE
        }
        val gridStep = 44f
        val maxDist = wf * 0.34f
        var gx = 0f
        while (gx <= wf) {
            val dist = abs(gx - sweepX)
            if (dist < maxDist) {
                val glow = (1f - dist / maxDist).pow(1.6f) * env
                val alpha = (glow * 140f).toInt().coerceIn(0, 255)
                gridPaint.color = (alpha shl 24) or 0x5CE1FF
                canvas.drawLine(gx, 0f, gx + hf * tilt, hf, gridPaint)
            }
            gx += gridStep
        }
        var gy = 0f
        while (gy <= hf) {
            val rowX = sweepX + gy * tilt
            val startX = (rowX - maxDist * 0.85f).coerceIn(0f, wf)
            val endX = (rowX + maxDist * 0.20f).coerceIn(0f, wf)
            if (endX > startX) {
                val alpha = (env * 105f).toInt().coerceIn(0, 255)
                gridPaint.shader = LinearGradient(
                    startX, gy, endX, gy,
                    intArrayOf(
                        0x005CE1FF,
                        (alpha shl 24) or 0xA78BFA,
                        (alpha shl 24) or 0x38BDF8,
                        0x00FFFFFF,
                    ),
                    floatArrayOf(0f, 0.45f, 0.85f, 1f),
                    Shader.TileMode.CLAMP,
                )
                canvas.drawLine(startX, gy, endX, gy, gridPaint)
            }
            gy += gridStep
        }
        gridPaint.shader = null

        // 3. Diagonal iridescent prism beam (cyan -> electric blue -> violet -> magenta -> white core)
        canvas.save()
        canvas.translate(sweepX, hf * 0.5f)
        canvas.rotate(-12.5f)
        val trailW = wf * 0.34f
        val headW = wf * 0.06f
        val beamPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                -trailW, 0f, headW, 0f,
                intArrayOf(
                    0x000EA5E9,
                    0x552563EB,
                    0x998B5CF6.toInt(),
                    0xCCE879F9.toInt(),
                    0xEE38BDF8.toInt(),
                    0xFFFFFFFF.toInt(),
                    0x997DD3FC.toInt(),
                    0x00000000,
                ),
                floatArrayOf(0f, 0.28f, 0.52f, 0.68f, 0.80f, 0.89f, 0.95f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(-trailW, -hf, headW, hf, beamPaint)

        // 4. Razor-sharp glowing white leading core
        val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            alpha = (env * 235f).toInt().coerceIn(0, 255)
        }
        canvas.drawRect(-2.8f, -hf, 2.8f, hf, corePaint)

        // 5. Shimmering sparkle flares along the prism edge
        val rng = java.util.Random(42L)
        val sparkPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        for (i in 0 until 26) {
            val sy = (rng.nextFloat() * 1.4f - 0.7f) * hf
            val jitter = sin(progress * 18f + i * 2.1f) * 14f
            val sx = (rng.nextFloat() - 0.72f) * wf * 0.14f + jitter
            val radius = (2.5f + rng.nextFloat() * 6.5f) * (0.65f + 0.35f * sin(progress * 14f + i))
            val sparkAlpha = (env * (120f + rng.nextFloat() * 135f)).toInt().coerceIn(0, 255)
            val col = when (i % 3) {
                0 -> 0xFFFFFF
                1 -> 0x7DD3FC
                else -> 0xE879F9
            }
            sparkPaint.color = (sparkAlpha shl 24) or col
            canvas.drawCircle(sx, sy, radius, sparkPaint)
        }
        canvas.restore()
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
