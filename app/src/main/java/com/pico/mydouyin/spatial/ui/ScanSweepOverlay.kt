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
        // Hold full opacity immediately at p=0 (ZERO black flash!), dissolve smoothly only at end.
        val alpha = when {
            p < 0.78f -> 1f
            else -> ((1f - p) / 0.22f).coerceIn(0f, 1f).pow(1.2f)
        }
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

    private fun renderRadialBitmap(progress: Float, expandTo3D: Boolean): Bitmap {
        val w = 768
        val h = 432
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val wf = w.toFloat()
        val hf = h.toFloat()
        val cx = wf * 0.5f
        val cy = hf * 0.5f
        val maxR = hypot(cx, cy) * 1.18f

        // Direction: 2D->3D expands from inner core -> outward; 3D->2D implodes from outer -> center
        val rp = if (expandTo3D) progress else (1f - progress)
        val ringR = (rp * maxR).coerceAtLeast(18f)
        val ringBand = maxR * 0.26f

        // 1. Opaque deep cosmic indigo gradient base so underlying Surface swap is 100% invisible (ZERO black blink)
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = android.graphics.RadialGradient(
                cx, cy, maxR,
                intArrayOf(
                    if (expandTo3D) 0xFF142447.toInt() else 0xFF1E1338.toInt(),
                    0xFF0C1730.toInt(),
                    0xFF070D1F.toInt(),
                ),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, wf, hf, bgPaint)

        // 2. Concentric holographic depth grid rings & radial spokes
        val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.6f
        }
        for (i in 1..6) {
            val gr = maxR * (i / 6f)
            val d = abs(gr - ringR)
            if (d < maxR * 0.36f) {
                val glow = (1f - d / (maxR * 0.36f)).pow(1.5f)
                val ga = (glow * 145f).toInt().coerceIn(0, 255)
                gridPaint.color = (ga shl 24) or (if (expandTo3D) 0x5CE1FF else 0xC084FC)
                canvas.drawCircle(cx, cy, gr, gridPaint)
            }
        }
        val spokes = 16
        for (i in 0 until spokes) {
            val a = i * 2f * PI.toFloat() / spokes
            val rIn = (ringR - ringBand * 0.9f).coerceAtLeast(0f)
            val rOut = (ringR + ringBand * 0.35f).coerceAtMost(maxR)
            if (rOut > rIn) {
                val sa = 85
                gridPaint.color = (sa shl 24) or (if (expandTo3D) 0x7DD3FC else 0xE879F9)
                canvas.drawLine(
                    cx + cos(a) * rIn, cy + sin(a) * rIn,
                    cx + cos(a) * rOut, cy + sin(a) * rOut,
                    gridPaint,
                )
            }
        }

        // 3. Expanding / Imploding iridescent prism shockwave ring
        val innerEdge = (ringR - ringBand).coerceAtLeast(0f)
        val outerEdge = (ringR + ringBand * 0.32f).coerceAtLeast(innerEdge + 12f)
        val stopInner = (innerEdge / outerEdge).coerceIn(0f, 0.85f)
        val span = (1f - stopInner).coerceAtLeast(0.05f)
        val beamPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = android.graphics.RadialGradient(
                cx, cy, outerEdge,
                intArrayOf(
                    0x000EA5E9,
                    0x442563EB,
                    0x998B5CF6.toInt(),
                    0xCCE879F9.toInt(),
                    0xEE38BDF8.toInt(),
                    0xFFFFFFFF.toInt(),
                    0x887DD3FC.toInt(),
                    0x00000000,
                ),
                floatArrayOf(
                    stopInner,
                    stopInner + span * 0.25f,
                    stopInner + span * 0.48f,
                    stopInner + span * 0.66f,
                    stopInner + span * 0.78f,
                    stopInner + span * 0.87f,
                    stopInner + span * 0.94f,
                    1f,
                ),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawCircle(cx, cy, outerEdge, beamPaint)

        // 4. Razor-sharp glowing white shockwave ring edge
        val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3.6f
            color = 0xFFFFFFFF.toInt()
            alpha = 235
        }
        canvas.drawCircle(cx, cy, ringR, corePaint)

        // 5. Shimmering sparkle flares riding along the radial ring
        val rng = java.util.Random(77L)
        val sparkPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        for (i in 0 until 28) {
            val baseA = i * 2f * PI.toFloat() / 28f + progress * (if (expandTo3D) 0.8f else -0.8f)
            val jitterR = (rng.nextFloat() - 0.5f) * ringBand * 0.55f
            val sr = (ringR + jitterR).coerceAtLeast(4f)
            val sx = cx + cos(baseA) * sr
            val sy = cy + sin(baseA) * sr
            val rad = 2.8f + rng.nextFloat() * 6.5f
            val col = when (i % 3) { 0 -> 0xFFFFFF; 1 -> 0x7DD3FC; else -> 0xE879F9 }
            val sAlpha = (140f + rng.nextFloat() * 115f).toInt().coerceIn(0, 255)
            sparkPaint.color = (sAlpha shl 24) or col
            canvas.drawCircle(sx, sy, rad, sparkPaint)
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
