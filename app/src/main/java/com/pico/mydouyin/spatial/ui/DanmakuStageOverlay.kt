package com.pico.mydouyin.spatial.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import com.pico.mydouyin.spatial.player.ActiveDanmaku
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
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector2
import com.pico.spatial.core.math.Vector3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

// Balanced staggered 3D floating depths (meters in front of the 5m screen normal):
// unmistakable binocular parallax while keeping danmaku cleanly above/along the top band.
private val DANMAKU_DEPTH_LAYERS = floatArrayOf(0.95f, 0.58f, 0.25f)
private const val DANMAKU_MAX_ACTIVE = 28
private const val DANMAKU_FONT_PX = 128f

private class DanmakuNode(
    val entity: Entity,
    val material: UnlitMaterial,
    val texture: TextureResource,
    val aspect: Float, // width / height of tight text bitmap
    val customMesh: MeshResource? = null,
    val extrudeMaterials: List<UnlitMaterial> = emptyList(),
) {
    fun release(parent: Entity) {
        runCatching { entity.enabled = false }
        runCatching { parent.removeChild(entity) }
        runCatching { customMesh?.close() }
        for (m in extrudeMaterials) runCatching { m.close() }
        runCatching { texture.close() }
        runCatching { material.close() }
    }
}

/**
 * Ultimate zero-redraw immersive danmaku renderer:
 * - Renders each danmaku string ONCE at crisp native 64px bold outlined resolution into a tight
 *   transparent GPU texture.
 * - Updates ONLY TransformComponent (position + tangent quaternion + scale) every frame at full
 *   90fps VSync along the flat or curved cinema cylinder -> ZERO per-frame Canvas draws, ZERO
 *   per-frame Bitmap allocations, ZERO per-frame GPU texture uploads, and razor-sharp text!
 */
internal class DanmakuStageOverlay {
    val entity = Entity()
    private val nodes = HashMap<String, DanmakuNode>()
    private var sharedQuad: MeshResource? = null

    private var spec: ViewSpec = ViewSpec(projection = Projection.CINEMA)
    private var frame: CinemaFrame? = null
    private var lastCurveKey: String = ""
    private var lastAlphaInt: Int = 255
    private var drawOrderGroup: com.pico.spatial.core.ecs.DrawOrderGroup? = null
    private var drawOrderBase: Int = 10

    fun setDrawOrderGroup(group: com.pico.spatial.core.ecs.DrawOrderGroup, baseOrder: Int = 10) {
        drawOrderGroup = group
        drawOrderBase = baseOrder
        runCatching { entity.components.set(com.pico.spatial.core.ecs.DrawOrderGroupComponent(group, baseOrder)) }
    }

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.argb(255, 0, 0, 0)
        strokeWidth = 10f
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
        textSize = DANMAKU_FONT_PX
        isSubpixelText = true
        isLinearText = true
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        textSize = DANMAKU_FONT_PX
        isSubpixelText = true
        isLinearText = true
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    fun setMesh(spec: ViewSpec, frame: CinemaFrame?, areaFraction: Float = 1f) {
        this.spec = spec
        this.frame = frame
        if (sharedQuad == null) {
            val model = MeshModel(
                positions = listOf(
                    Vector3(-0.5f, -0.5f, 0f),
                    Vector3(0.5f, -0.5f, 0f),
                    Vector3(-0.5f, 0.5f, 0f),
                    Vector3(0.5f, 0.5f, 0f),
                ),
                triangleIndices = listOf(0, 1, 2, 2, 1, 3),
                normals = List(4) { Vector3(0f, 0f, 1f) },
                uv0 = listOf(
                    Vector2(0f, 0f),
                    Vector2(1f, 0f),
                    Vector2(0f, 1f),
                    Vector2(1f, 1f),
                ),
            )
            sharedQuad = MeshResource.createWithMeshModel(
                model,
                BoundingBox(center = Vector3(0f, 0f, 0f), halfExtent = Vector3(0.55f, 0.55f, 0.05f)),
                "DanmakuUnitQuad",
            )
        }
    }

    fun update(
        items: List<ActiveDanmaku>,
        clockSec: Double,
        durationSec: Double,
        settings: DanmakuSettings,
        aspect: Float,
    ) {
        val f = frame ?: return
        val quad = sharedQuad ?: return
        if (items.isEmpty()) {
            hide()
            return
        }

        val v = spec
        val angle = v.yaw * PI.toFloat() / 180f
        val c = cos(angle)
        val s = sin(angle)
        val distance = cinemaDistance
        val half = cinemaHalfSize(v.zoom)
        val halfWidth = f.x * half
        val halfHeight = f.y * half
        val fullWidth = halfWidth * 2f
        val fullHeight = halfHeight * 2f
        val halfAngle = (v.curveDeg.coerceIn(0, 160) * 0.5f) * PI.toFloat() / 180f
        val radius = if (halfAngle > 0.001f) halfWidth / halfAngle else 0f

        val area = settings.area.coerceIn(0.25f, 1f)
        val fontNorm = (0.052f * (settings.fontPercent / 100f)).coerceIn(0.036f, 0.082f)
        val itemWorldH = fullHeight * fontNorm
        val rowCount = settings.rows(1080f, 1080f * fontNorm).coerceAtLeast(4)
        val rowH = (fullHeight * area / rowCount).coerceAtLeast(itemWorldH * 1.16f)
        val travelSec = durationSec.coerceAtLeast(2.0)
        val alphaF = if (settings.transparency <= 10) 1f else settings.alpha(255).coerceIn(60, 255) / 255f
        val alphaInt = (alphaF * 255f).roundToInt()

        val curveKey = "${v.curveDeg}|${v.zoom}|${f.x}|${f.y}"
        if (curveKey != lastCurveKey && lastCurveKey.isNotEmpty()) {
            // Curvature/size changed: recreate nodes so every danmaku bends to match the new arc.
            hide()
        }
        lastCurveKey = curveKey

        // Track which IDs remain alive this frame.
        val activeIds = HashSet<String>(minOf(items.size, DANMAKU_MAX_ACTIVE))
        val limit = minOf(items.size, DANMAKU_MAX_ACTIVE)
        for (idx in 0 until limit) {
            val item = items[idx]
            val progress = ((clockSec - item.startSec) / travelSec).toFloat()
            if (progress < -0.05f || progress > 1.25f) continue
            val row = item.lane
            if (row < 0 || row >= rowCount) continue

            val rowDepth = DANMAKU_DEPTH_LAYERS[row % DANMAKU_DEPTH_LAYERS.size]
            val depthScale = ((distance - rowDepth) / distance).coerceIn(0.62f, 1.0f)
            val rEff = if (halfAngle > 0.001f) (radius - rowDepth).coerceAtLeast(1.2f) else 0f

            val id = item.id
            activeIds.add(id)
            val node = nodes[id] ?: createNode(
                item = item,
                quad = quad,
                alphaF = alphaF,
                itemWorldH = itemWorldH * depthScale,
                rEff = rEff,
            )?.also { nodes[id] = it } ?: continue

            if (alphaInt != lastAlphaInt) {
                node.material.setBaseColor(Color4(1f, 1f, 1f, alphaF))
            }

            val itemWorldW = itemWorldH * node.aspect
            val widthNorm = (itemWorldW / fullWidth).coerceAtLeast(0.01f)
            // Center moves smoothly from just outside right edge (1 + w/2) to just past left edge (-w/2).
            val u = 1f + widthNorm * 0.5f - progress * (1f + widthNorm)
            val localY = halfHeight - (row + 0.5f) * rowH

            val localX: Float
            val localZ: Float
            val nx: Float
            val nz: Float
            val curveA: Float
            if (halfAngle > 0.001f) {
                curveA = (u * 2f - 1f) * halfAngle
                localX = radius * sin(curveA)
                localZ = radius * (1f - cos(curveA))
                nx = -sin(curveA)
                nz = cos(curveA)
            } else {
                curveA = 0f
                localX = (u * 2f - 1f) * halfWidth
                localZ = 0f
                nx = 0f
                nz = 1f
            }

            val layerIdx = row % DANMAKU_DEPTH_LAYERS.size // 0 = front, 1 = mid, 2 = back
            drawOrderGroup?.let { g ->
                // Smaller order draws in front: front=18, mid=19, back=20 (all in front of video=30).
                val targetOrder = drawOrderBase + layerIdx
                val comp = node.entity.components[com.pico.spatial.core.ecs.DrawOrderGroupComponent::class.java]
                if (comp == null || comp.order != targetOrder) {
                    runCatching { node.entity.components.set(com.pico.spatial.core.ecs.DrawOrderGroupComponent(g, targetOrder)) }
                }
            }
            val px = localX + nx * rowDepth
            val pz = localZ - distance + nz * rowDepth
            val wx = px * c - pz * s
            val wz = px * s + pz * c

            // Normal (-sin(a), 0, cos(a)) rotated by screen yaw.
            val rotY = -curveA - angle
            val t = node.entity.components[TransformComponent::class.java]
                ?: TransformComponent().also { node.entity.components.set(it) }
            t.position = Vector3(wx, localY, wz)
            t.quaternion = Quat(0f, sin(rotY * 0.5f), 0f, cos(rotY * 0.5f))
            // Pre-bent curved ribbon meshes are already baked in world meters (scale = 1,1,1).
            t.scaleVector = if (node.customMesh != null) Vector3(1f, 1f, 1f)
                else Vector3(itemWorldW * depthScale, itemWorldH * depthScale, 1f)
            if (!node.entity.enabled) node.entity.enabled = true
        }
        lastAlphaInt = alphaInt

        // Release any nodes that scrolled off or left the visible window.
        val iter = nodes.entries.iterator()
        while (iter.hasNext()) {
            val entry = iter.next()
            if (entry.key !in activeIds) {
                entry.value.release(entity)
                iter.remove()
            }
        }
    }

    private fun createNode(
        item: ActiveDanmaku,
        quad: MeshResource,
        alphaF: Float,
        itemWorldH: Float,
        rEff: Float,
    ): DanmakuNode? {
        val text = item.text.trim()
        if (text.isEmpty()) return null
        val fm = fillPaint.fontMetrics
        val textW = fillPaint.measureText(text).coerceAtLeast(16f)
        val pad = 16f
        val bmpW = (textW + pad * 2f).roundToInt().coerceIn(64, 4096)
        val bmpH = ((fm.descent - fm.ascent) + pad * 2f).roundToInt().coerceIn(64, 280)
        val bmp = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val baseline = pad - fm.ascent
        val rgb = item.colorArgb or (0xFF shl 24)
        fillPaint.color = rgb
        canvas.drawText(text, pad, baseline, strokePaint)
        canvas.drawText(text, pad, baseline, fillPaint)

        val tex = TextureResource.create(bmp)
        tex.toGlobal()

        val aspectRatio = bmpW.toFloat() / bmpH.toFloat()
        val worldW = itemWorldH * aspectRatio
        val customMesh = if (rEff > 0.5f) buildCurvedDanmakuArc(worldW, itemWorldH, rEff) else null
        val targetMesh = customMesh ?: quad

        // MASKED renders in the opaque/alpha-test pass and writes exact hardware Z ONLY on text pixels,
        // making it 100% impossible for the transparent video screen to ever occlude danmaku from any angle!
        val mat = UnlitMaterial.create(BlendingMode.MASKED).apply {
            setOpacityThreshold(0.35f)
            setCullingMode(MaterialCullingMode.NONE)
            setDepthTest(true)
            setDepthWrite(true)
            setApplyToneMapping(false)
            setBaseColorTexture(tex)
            setBaseColor(Color4(1f, 1f, 1f, 1f))
            toGlobal()
        }
        val child = Entity().apply {
            components.set(ModelComponent(targetMesh, mat))
            components.set(TransformComponent())
            enabled = false
        }
        // Zero-redraw 3D extruded stereoscopic thickness: reuse the EXACT same curved mesh and
        // 128px texture on two recessed backing layers tinted darker along -Z so binocular view
        // sees genuine ~4.4cm floating relief depth with zero extra Canvas/Bitmap overhead!
        val extrudeSpecs = listOf(
            -0.022f to Color4(0.32f, 0.42f, 0.56f, 1f),
            -0.044f to Color4(0.10f, 0.14f, 0.22f, 1f),
        )
        val extrudeMats = ArrayList<UnlitMaterial>(extrudeSpecs.size)
        for ((zOffset, tint) in extrudeSpecs) {
            val eMat = UnlitMaterial.create(BlendingMode.MASKED).apply {
                setOpacityThreshold(0.35f)
                setCullingMode(MaterialCullingMode.NONE)
                setDepthTest(true)
                setDepthWrite(true)
                setApplyToneMapping(false)
                setBaseColorTexture(tex)
                setBaseColor(tint)
                toGlobal()
            }
            extrudeMats.add(eMat)
            val eChild = Entity().apply {
                components.set(ModelComponent(targetMesh, eMat))
                components.set(TransformComponent().apply {
                    position = Vector3(0f, 0f, zOffset)
                })
            }
            child.addChild(eChild)
        }
        entity.addChild(child)
        return DanmakuNode(
            entity = child,
            material = mat,
            texture = tex,
            aspect = aspectRatio,
            customMesh = customMesh,
            extrudeMaterials = extrudeMats,
        )
    }

    private fun buildCurvedDanmakuArc(worldW: Float, worldH: Float, rEff: Float): MeshResource {
        val segments = (worldW / 0.30f).roundToInt().coerceIn(4, 16)
        val halfArc = (worldW * 0.5f) / rEff
        val halfH = worldH * 0.5f
        val pts = ArrayList<Vector3>(2 * (segments + 1))
        val norms = ArrayList<Vector3>(2 * (segments + 1))
        val uvs = ArrayList<Vector2>(2 * (segments + 1))
        val idx = ArrayList<Int>(segments * 6)
        for (j in 0..1) {
            val y = if (j == 0) -halfH else halfH
            val v = j.toFloat()
            for (i in 0..segments) {
                val frac = i.toFloat() / segments
                val b = (frac * 2f - 1f) * halfArc
                val x = rEff * sin(b)
                val z = rEff * (1f - cos(b))
                pts.add(Vector3(x, y, z))
                norms.add(Vector3(-sin(b), 0f, cos(b)))
                uvs.add(Vector2(frac, v))
            }
        }
        val stride = segments + 1
        for (i in 0 until segments) {
            val a = i
            val b = a + stride
            idx.addAll(listOf(a, a + 1, b, b, a + 1, b + 1))
        }
        val maxX = rEff * sin(halfArc) + 0.05f
        val maxZ = rEff * (1f - cos(halfArc)) + 0.05f
        return MeshResource.createWithMeshModel(
            MeshModel(positions = pts, triangleIndices = idx, normals = norms, uv0 = uvs),
            BoundingBox(center = Vector3(0f, 0f, maxZ * 0.5f), halfExtent = Vector3(maxX, halfH + 0.05f, maxZ * 0.5f + 0.05f)),
            "DanmakuArc",
        )
    }

    fun hide() {
        if (nodes.isEmpty()) return
        for (node in nodes.values) {
            node.release(entity)
        }
        nodes.clear()
    }

    fun release() {
        hide()
        sharedQuad = null
    }
}
