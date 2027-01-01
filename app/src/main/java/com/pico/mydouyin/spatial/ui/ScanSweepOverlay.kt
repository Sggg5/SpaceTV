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
        val w = 512
        val h = 64
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        // Beam sweeps from -0.18..1.18 so both entry and exit fade cleanly outside the screen
        val center = (-0.18f + progress * 1.36f) * w
        val trailW = w * 0.28f
        val headW = w * 0.045f

        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        // Soft deep-blue/cyan glass veil behind the leading edge (masks the brief hardware swap)
        paint.shader = LinearGradient(
            center - trailW, 0f, center + headW, 0f,
            intArrayOf(
                0x00162848,
                0x552255A8,
                0xAA38BDF8.toInt(),
                0xEEFFFFFF.toInt(),
                0x667DD3FC,
                0x00000000,
            ),
            floatArrayOf(0f, 0.42f, 0.78f, 0.88f, 0.94f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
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
