package com.pico.mydouyin.spatial.ui

import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MeshModel
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.TextureResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Vector2
import com.pico.spatial.core.math.Vector3
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.*

/**
 * True 3D Starry Observatory Terrace inspired by PICO Home & Apple Vision Pro:
 * - Circular architectural deck with real-photographed 2K seamless dark basalt texture (tiled)
 * - Subtle midnight-blue glowing edge rim for crisp spatial grounding
 * - Two layered 360° sculpted 3D mountain silhouettes for real head-parallax depth
 */
internal class StarryDeckEnvironment {
    val root = Entity()
    private val deckEntity = Entity()
    private val rimEntity = Entity()
    private val nearRidgeEntity = Entity()
    private val farRidgeEntity = Entity()

    private val deckMaterial = UnlitMaterial.create(BlendingMode.OPAQUE).apply {
        setCullingMode(MaterialCullingMode.NONE)
        setDepthTest(true)
        setDepthWrite(true)
        setApplyToneMapping(false)
        setBaseColor(Color4(0.28f, 0.31f, 0.38f, 1f))
        toGlobal()
    }
    private val rimMaterial = UnlitMaterial.create(BlendingMode.OPAQUE).apply {
        setCullingMode(MaterialCullingMode.NONE)
        setDepthTest(true)
        setDepthWrite(true)
        setApplyToneMapping(false)
        setBaseColor(Color4(0.22f, 0.36f, 0.58f, 1f))
        toGlobal()
    }
    private val nearRidgeMaterial = UnlitMaterial.create(BlendingMode.OPAQUE).apply {
        setCullingMode(MaterialCullingMode.NONE)
        setDepthTest(true)
        setDepthWrite(true)
        setApplyToneMapping(false)
        setBaseColor(Color4(0.03f, 0.045f, 0.085f, 1f))
        toGlobal()
    }
    private val farRidgeMaterial = UnlitMaterial.create(BlendingMode.OPAQUE).apply {
        setCullingMode(MaterialCullingMode.NONE)
        setDepthTest(true)
        setDepthWrite(true)
        setApplyToneMapping(false)
        setBaseColor(Color4(0.055f, 0.08f, 0.145f, 1f))
        toGlobal()
    }

    private var deckTexture: TextureResource? = null
    private var textureLoaded = false
    private var built = false

    fun attachTo(parent: Entity, enabled: Boolean) {
        if (!built) {
            built = true
            runCatching {
                val deckMesh = buildDeckMesh(radius = 11.5f, y = -1.65f, segments = 64, tiles = 6f)
                deckEntity.components.set(ModelComponent(deckMesh, deckMaterial))
                root.addChild(deckEntity)

                val rimMesh = buildRimMesh(innerR = 11.36f, outerR = 11.52f, y = -1.62f, segments = 96)
                rimEntity.components.set(ModelComponent(rimMesh, rimMaterial))
                root.addChild(rimEntity)

                val nearMesh = buildMountainRidgeMesh(
                    radius = 19.5f,
                    baseY = -2.4f,
                    amp = 4.6f,
                    seed = 1.3f,
                    segments = 160,
                    valleyAzimuth = 0f,
                )
                nearRidgeEntity.components.set(ModelComponent(nearMesh, nearRidgeMaterial))
                root.addChild(nearRidgeEntity)

                val farMesh = buildMountainRidgeMesh(
                    radius = 27.0f,
                    baseY = -2.8f,
                    amp = 6.8f,
                    seed = 4.7f,
                    segments = 160,
                    valleyAzimuth = 0f,
                )
                farRidgeEntity.components.set(ModelComponent(farMesh, farRidgeMaterial))
                root.addChild(farRidgeEntity)
            }.onFailure {
                android.util.Log.w("Projection", "3D starry deck build failed", it)
            }
            parent.addChild(root)
        }
        root.enabled = enabled
    }

    fun setEnabled(enabled: Boolean) {
        root.enabled = enabled
    }

    suspend fun loadTextureIfNeeded(assets: AssetManager) {
        if (textureLoaded) return
        val bmp = withContext(Dispatchers.IO) {
            runCatching {
                assets.open("env/dark_rock_2k.jpg").use { stream ->
                    BitmapFactory.decodeStream(
                        stream,
                        null,
                        BitmapFactory.Options().apply {
                            inPreferredConfig = Bitmap.Config.ARGB_8888
                        },
                    )
                }
            }.getOrNull()
        } ?: return
        runCatching {
            val tex = TextureResource.create(bmp)
            tex.toGlobal()
            deckMaterial.setBaseColorTexture(tex)
            deckMaterial.setBaseColor(Color4(0.45f, 0.48f, 0.56f, 1f))
            deckTexture?.let { old -> runCatching { old.close() } }
            deckTexture = tex
            textureLoaded = true
            android.util.Log.i("Projection", "Loaded 3D deck texture ${bmp.width}x${bmp.height}")
        }.onFailure {
            android.util.Log.w("Projection", "Deck texture upload failed", it)
        }
        runCatching { bmp.recycle() }
    }

    fun release() {
        runCatching { deckTexture?.close() }
        deckTexture = null
        runCatching { deckMaterial.close() }
        runCatching { rimMaterial.close() }
        runCatching { nearRidgeMaterial.close() }
        runCatching { farRidgeMaterial.close() }
    }

    private fun buildDeckMesh(radius: Float, y: Float, segments: Int, tiles: Float): MeshResource {
        val pts = ArrayList<Vector3>(segments + 2)
        val norms = ArrayList<Vector3>(segments + 2)
        val uvs = ArrayList<Vector2>(segments + 2)
        val idx = ArrayList<Int>(segments * 3)
        pts.add(Vector3(0f, y, 0f))
        norms.add(Vector3(0f, 1f, 0f))
        uvs.add(Vector2(tiles * 0.5f, tiles * 0.5f))
        for (i in 0..segments) {
            val a = i * 2f * PI.toFloat() / segments
            val cx = cos(a)
            val cz = sin(a)
            pts.add(Vector3(cx * radius, y, cz * radius))
            norms.add(Vector3(0f, 1f, 0f))
            uvs.add(Vector2((cx * 0.5f + 0.5f) * tiles, (cz * 0.5f + 0.5f) * tiles))
        }
        for (i in 1..segments) {
            idx.addAll(listOf(0, i + 1, i))
        }
        return MeshResource.createWithMeshModel(
            MeshModel(positions = pts, triangleIndices = idx, normals = norms, uv0 = uvs),
            BoundingBox(center = Vector3(0f, y, 0f), halfExtent = Vector3(radius, 0.2f, radius)),
            "StarryDeckFloor",
        )
    }

    private fun buildRimMesh(innerR: Float, outerR: Float, y: Float, segments: Int): MeshResource {
        val pts = ArrayList<Vector3>((segments + 1) * 2)
        val norms = ArrayList<Vector3>((segments + 1) * 2)
        val uvs = ArrayList<Vector2>((segments + 1) * 2)
        val idx = ArrayList<Int>(segments * 6)
        for (i in 0..segments) {
            val a = i * 2f * PI.toFloat() / segments
            val cx = cos(a)
            val cz = sin(a)
            pts.add(Vector3(cx * innerR, y, cz * innerR))
            pts.add(Vector3(cx * outerR, y, cz * outerR))
            norms.add(Vector3(0f, 1f, 0f))
            norms.add(Vector3(0f, 1f, 0f))
            uvs.add(Vector2(i.toFloat() / segments, 0f))
            uvs.add(Vector2(i.toFloat() / segments, 1f))
        }
        for (i in 0 until segments) {
            val b = i * 2
            idx.addAll(listOf(b, b + 2, b + 1, b + 1, b + 2, b + 3))
        }
        return MeshResource.createWithMeshModel(
            MeshModel(positions = pts, triangleIndices = idx, normals = norms, uv0 = uvs),
            BoundingBox(center = Vector3(0f, y, 0f), halfExtent = Vector3(outerR, 0.2f, outerR)),
            "StarryDeckRim",
        )
    }

    private fun buildMountainRidgeMesh(
        radius: Float,
        baseY: Float,
        amp: Float,
        seed: Float,
        segments: Int,
        valleyAzimuth: Float,
    ): MeshResource {
        val pts = ArrayList<Vector3>((segments + 1) * 2)
        val norms = ArrayList<Vector3>((segments + 1) * 2)
        val uvs = ArrayList<Vector2>((segments + 1) * 2)
        val idx = ArrayList<Int>(segments * 6)
        for (i in 0..segments) {
            val frac = i.toFloat() / segments
            val az = frac * 2f * PI.toFloat()
            val dx = sin(az)
            val dz = -cos(az)
            // Keep a gentle valley right behind the screen (-Z, az ~ 0) so the movie floats cleanly above the ridge
            val dAz = atan2(sin(az - valleyAzimuth), cos(az - valleyAzimuth))
            val valleyFactor = (0.38f + 0.62f * (1f - exp(-(dAz * dAz) / 0.55f)))
            val n = (
                0.50f * sin(az * 3f + seed) +
                    0.28f * sin(az * 7f + seed * 2.1f) +
                    0.15f * sin(az * 13f + seed * 3.7f) +
                    0.07f * cos(az * 23f + seed * 1.4f)
                ) * 0.5f + 0.5f
            val peakY = baseY + (0.6f + n * amp) * valleyFactor
            pts.add(Vector3(dx * radius, baseY - 2.0f, dz * radius))
            pts.add(Vector3(dx * radius, peakY, dz * radius))
            norms.add(Vector3(-dx, 0f, -dz))
            norms.add(Vector3(-dx, 0f, -dz))
            uvs.add(Vector2(frac, 0f))
            uvs.add(Vector2(frac, 1f))
        }
        for (i in 0 until segments) {
            val b = i * 2
            idx.addAll(listOf(b, b + 1, b + 2, b + 2, b + 1, b + 3))
        }
        return MeshResource.createWithMeshModel(
            MeshModel(positions = pts, triangleIndices = idx, normals = norms, uv0 = uvs),
            BoundingBox(center = Vector3(0f, baseY + amp * 0.5f, 0f), halfExtent = Vector3(radius + 1f, amp + 4f, radius + 1f)),
            "StarryMountainRidge_$radius",
        )
    }
}
