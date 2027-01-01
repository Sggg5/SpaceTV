package com.pico.mydouyin.spatial.ui

import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.pico.mydouyin.spatial.state.SpatialAppStore as Store
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.tracking.controller.ControllerTrackingProvider
import com.pico.spatial.tracking.eye.EyeTrackingProvider
import com.pico.spatial.tracking.hand.HandJoint
import com.pico.spatial.tracking.hand.HandPinch
import com.pico.spatial.tracking.hand.HandPose
import com.pico.spatial.tracking.hand.HandTrackingProvider
import com.pico.spatial.ui.design.Text
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.sqrt

internal const val PERM_HAND_TRACKING = "com.picovr.permission.HAND_TRACKING"
internal const val PERM_EYE_TRACKING = "com.picovr.permission.EYE_TRACKING"

private const val PREFS_NAME = "projection"
private const val KEY_HAND_ENABLED = "handGestureEnabled"
private const val KEY_EYE_ENABLED = "eyeGazeEnabled"

@Stable
internal class HandEyeState(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var handEnabled by mutableStateOf(prefs.getBoolean(KEY_HAND_ENABLED, true))
        private set
    var eyeEnabled by mutableStateOf(prefs.getBoolean(KEY_EYE_ENABLED, true))
        private set

    var handGranted by mutableStateOf(hasPermission(context, PERM_HAND_TRACKING))
        private set
    var eyeGranted by mutableStateOf(hasPermission(context, PERM_EYE_TRACKING))
        private set

    var gazingAtHud by mutableStateOf(false)
        internal set

    var gestureHint by mutableStateOf("")
        internal set
    var gestureProgress by mutableStateOf<Float?>(null)
        internal set
    internal var gestureHintSeq by mutableStateOf(0)
    internal fun showHint(text: String) {
        gestureHint = text
        gestureHintSeq++
    }

    var requestPermissionsAction: (() -> Unit)? = null

    fun refreshPermissions(context: Context) {
        handGranted = hasPermission(context, PERM_HAND_TRACKING)
        eyeGranted = hasPermission(context, PERM_EYE_TRACKING)
    }

    fun setHand(enabled: Boolean, context: Context) {
        handEnabled = enabled
        prefs.edit().putBoolean(KEY_HAND_ENABLED, enabled).apply()
        if (enabled && !hasPermission(context, PERM_HAND_TRACKING)) {
            requestPermissionsAction?.invoke()
        }
    }

    fun setEye(enabled: Boolean, context: Context) {
        eyeEnabled = enabled
        prefs.edit().putBoolean(KEY_EYE_ENABLED, enabled).apply()
        if (enabled && !hasPermission(context, PERM_EYE_TRACKING)) {
            requestPermissionsAction?.invoke()
        }
    }

    fun requestPermissions() {
        requestPermissionsAction?.invoke()
    }

    private fun hasPermission(context: Context, permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
}

private enum class PinchDragAxis { NONE, SEEK_X, VOL_Y }

private class HandPinchTracker {
    var active = false
    var downTimeMs = 0L
    var startPos = Vector3.ZERO
    var axis = PinchDragAxis.NONE
    var startSeekMs = 0L
    var pendingSeekMs = -1L
    var lastVolumeStep = 0
    var startVolume = 0
    var lastToastMs = 0L

    fun reset() {
        active = false
        axis = PinchDragAxis.NONE
        pendingSeekMs = -1L
        lastVolumeStep = 0
    }
}

private fun rotateForward(q: Quat): Vector3 {
    // Rotate (0, 0, -1) by quaternion q = (x, y, z, w)
    val x = q.x
    val y = q.y
    val z = q.z
    val w = q.w
    val fx = -2f * (x * z + w * y)
    val fy = -2f * (y * z - w * x)
    val fz = -(1f - 2f * (x * x + y * y))
    val len = sqrt((fx * fx + fy * fy + fz * fz).toDouble()).toFloat().coerceAtLeast(1e-5f)
    return Vector3(fx / len, fy / len, fz / len)
}

private fun dist3(a: Vector3, b: Vector3): Float {
    val dx = a.x - b.x
    val dy = a.y - b.y
    val dz = a.z - b.z
    return sqrt((dx * dx + dy * dy + dz * dz).toDouble()).toFloat()
}

private fun isOpenPalm(hand: HandPose): Boolean {
    val wrist = runCatching { hand[HandJoint.Index.WRIST].position }.getOrNull() ?: return false
    fun extended(tip: HandJoint.Index, mid: HandJoint.Index): Boolean {
        val tipPos = runCatching { hand[tip].position }.getOrNull() ?: return false
        val midPos = runCatching { hand[mid].position }.getOrNull() ?: return false
        return dist3(wrist, tipPos) > dist3(wrist, midPos) * 1.18f
    }
    return extended(HandJoint.Index.INDEX_TIP, HandJoint.Index.INDEX_INTERMEDIATE) &&
        extended(HandJoint.Index.MIDDLE_TIP, HandJoint.Index.MIDDLE_INTERMEDIATE) &&
        extended(HandJoint.Index.RING_TIP, HandJoint.Index.RING_INTERMEDIATE) &&
        extended(HandJoint.Index.LITTLE_TIP, HandJoint.Index.LITTLE_INTERMEDIATE)
}

/**
 * Full-space Hand Gesture + Eye-Tracking controller for [ProjectionScreen].
 *
 * - **Eye Tracking (`EyeTrackingProvider`)**:
 *   - Looking down toward the bottom HUD zone for ~350ms gently wakes the hidden control bar.
 *   - While gazing toward the HUD zone, auto-hide is paused so controls never vanish mid-read.
 * - **Hand Tracking (`HandTrackingProvider`)**:
 *   - Quick pinch tap while HUD is hidden: toggle Play / Pause.
 *   - Pinch + drag horizontally while HUD is hidden: seek backward / forward (commits on release).
 *   - Pinch + drag vertically while HUD is hidden: adjust media volume (`STREAM_MUSIC`).
 *   - Hold open palm briefly (~500ms): toggle HUD visibility (`true <-> false`).
 *
 * Note: While `hudVisible == true`, native PICO OS gaze-pinch and hand-ray clicks handle all UI
 * buttons, so pinch-tap/drag actions are suppressed to avoid double-triggering.
 */
@Composable
internal fun HandEyeController(
    state: HandEyeState,
    hudVisible: Boolean,
    cinema: Boolean,
    dragLocked: Boolean,
    onShowHud: (Boolean) -> Unit,
    placement: CinemaPlacement? = null,
    onLivePlacement: ((yaw: Float, pitch: Float, roll: Float, zoom: Float, distDm: Float, swayCm: Float) -> Unit)? = null,
    onPlace: ((CinemaPlacement) -> Unit)? = null,
) {
    val context = LocalContext.current
    val audio = remember(context) { context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager }
    val engine = Store.playbackEngine

    val permTick = com.pico.mydouyin.spatial.platform.LaunchActivity.handEyePermissionResult.intValue
    LaunchedEffect(state, permTick) {
        val prevHand = state.handGranted
        val prevEye = state.eyeGranted
        state.refreshPermissions(context)
        if (permTick > 0 && ((state.handGranted && !prevHand) || (state.eyeGranted && !prevEye))) {
            Store.showToast(
                buildString {
                    append("已开启")
                    if (state.handGranted) append(" · 手势")
                    if (state.eyeGranted) append(" · 眼动")
                },
            )
        }
    }

    LaunchedEffect(state) {
        state.requestPermissionsAction = {
            val missing = buildList<String> {
                if (!state.handGranted) add(PERM_HAND_TRACKING)
                if (!state.eyeGranted) add(PERM_EYE_TRACKING)
            }
            if (missing.isNotEmpty()) {
                val ok = com.pico.mydouyin.spatial.platform.LaunchActivity.requestHandEye(missing.toTypedArray())
                if (!ok) Store.showToast("请在系统设置中授权手势/眼动权限")
            }
        }
    }

    // Eye tracking: wake control bar on downward gaze & prevent auto-hide while reading HUD.
    val eyeActive = state.eyeEnabled && state.eyeGranted
    if (eyeActive) {
        val eyeProvider = remember(eyeActive) { runCatching { EyeTrackingProvider() }.getOrNull() }
        DisposableEffect(eyeProvider) {
            if (eyeProvider != null) {
                runCatching { eyeProvider.start() }
            }
            onDispose {
                state.gazingAtHud = false
                if (eyeProvider != null) runCatching { eyeProvider.stop() }
            }
        }
        LaunchedEffect(eyeProvider, hudVisible, cinema) {
            if (eyeProvider == null) return@LaunchedEffect
            var gazeDownStartMs = 0L
            var lastWakeMs = 0L
            var lastSampleMs = 0L
            eyeProvider.dataFlow.collectLatest { data ->
                val now = System.currentTimeMillis()
                if (now - lastSampleMs < 60L) return@collectLatest
                lastSampleMs = now

                val fwd = rotateForward(data.eyePose.rotation)
                val pitchDeg = Math.toDegrees(asin(fwd.y.coerceIn(-1f, 1f).toDouble())).toFloat()
                val wakeThreshold = if (cinema) -15f else -19f
                val holdThreshold = if (cinema) -11f else -14f

                val inHudZone = pitchDeg <= holdThreshold
                state.gazingAtHud = inHudZone

                if (!hudVisible && pitchDeg <= wakeThreshold) {
                    if (gazeDownStartMs == 0L) gazeDownStartMs = now
                    else if (now - gazeDownStartMs >= 380L && now - lastWakeMs >= 1500L) {
                        lastWakeMs = now
                        gazeDownStartMs = 0L
                        onShowHud(true)
                    }
                } else {
                    gazeDownStartMs = 0L
                }
            }
        }
    }

    // Hand tracking: pinch tap (play/pause), pinch drag X (seek), pinch drag Y (volume), open palm (HUD toggle).
    val handActive = state.handEnabled && state.handGranted
    if (handActive) {
        val handProvider = remember(handActive) { runCatching { HandTrackingProvider() }.getOrNull() }
        DisposableEffect(handProvider) {
            if (handProvider != null) {
                runCatching { handProvider.start() }
            }
            onDispose {
                state.gestureHint = ""
                if (handProvider != null) runCatching { handProvider.stop() }
            }
        }
        val latestPlacement by androidx.compose.runtime.rememberUpdatedState(placement)
        val latestLivePlacement by androidx.compose.runtime.rememberUpdatedState(onLivePlacement)
        val latestOnPlace by androidx.compose.runtime.rememberUpdatedState(onPlace)
        val latestHudVisible by androidx.compose.runtime.rememberUpdatedState(hudVisible)
        val latestDragLocked by androidx.compose.runtime.rememberUpdatedState(dragLocked)
        val latestCinema by androidx.compose.runtime.rememberUpdatedState(cinema)
        LaunchedEffect(handProvider) {
            if (handProvider == null) return@LaunchedEffect
            val tracker = HandPinchTracker()
            var palmStartMs = 0L
            var palmReleaseStartMs = 0L
            var palmArmed = true
            var lastPalmToggleMs = 0L
            var lastSampleMs = 0L
            var lastQuickTapMs = 0L

            var dualActive = false
            var dualCandidateStartMs = 0L
            var dualReleaseStartMs = 0L
            var dualCooldownUntilMs = 0L
            var dualLastHintMs = 0L
            var dualLastHintText = ""
            var dualStartMid = Vector3(0f, 0f, 0f)
            var dualStartSpread = 0.25f
            var dualStartRollDeg = 0f
            var dualStartYawDeg = 0f
            var dualStartPlacement = CinemaPlacement()
            var dualLivePlacement = CinemaPlacement()
            var smoothYaw = 0f
            var smoothPitch = 0f
            var smoothRoll = 0f
            var smoothZoom = 100f
            var smoothDist = 7.5f

            fun angleDeg(dy: Float, dx: Float): Float =
                (kotlin.math.atan2(dy.toDouble(), dx.toDouble()) * 180.0 / kotlin.math.PI).toFloat()

            fun wrapAngleDelta(delta: Float): Float {
                var d = delta
                while (d > 180f) d -= 360f
                while (d < -180f) d += 360f
                return d
            }

            handProvider.dataFlow.collectLatest { data ->
                val now = System.currentTimeMillis()
                if (now - lastSampleMs < 16L) return@collectLatest
                lastSampleMs = now

                val hudOpen = latestHudVisible
                val locked = latestDragLocked
                val inCinema = latestCinema
                val curPlacement = latestPlacement

                val leftPinch = data.leftPinch?.takeIf { it.isReady && it.pinchValue > 0.80f }
                val rightPinch = data.rightPinch?.takeIf { it.isReady && it.pinchValue > 0.80f }
                val bothPinch = leftPinch != null && rightPinch != null
                val palmHand = data.right?.takeIf { isOpenPalm(it) } ?: data.left?.takeIf { isOpenPalm(it) }
                val activePinch: HandPinch? =
                    data.rightPinch?.takeIf { it.isReady && it.pinchValue > 0.72f }
                        ?: data.leftPinch?.takeIf { it.isReady && it.pinchValue > 0.72f }

                // 1) Two-hand pinch screen placement (optical pinch is far more reliable than fist!).
                //    Pull apart/together -> zoom; push forward/back -> distance;
                //    twist (L/R differential Z) or pan X -> yaw; tilt (L/R Y) -> roll; pan Y -> pitch.
                if (inCinema && !locked && curPlacement != null && latestOnPlace != null) {
                    if (bothPinch) {
                        dualReleaseStartMs = 0L
                        val lp = leftPinch!!.pinchPose.position
                        val rp = rightPinch!!.pinchPose.position
                        val mid = Vector3((lp.x + rp.x) * 0.5f, (lp.y + rp.y) * 0.5f, (lp.z + rp.z) * 0.5f)
                        val spread = dist3(lp, rp)
                        val curRollDeg = angleDeg(rp.y - lp.y, rp.x - lp.x)
                        // In cinemaQuaternion, +yaw moves screen center right (+X) and brings right edge closer (+Z).
                        val curYawDeg = angleDeg(rp.z - lp.z, rp.x - lp.x)
                        if (!dualActive) {
                            if (dualCandidateStartMs == 0L) dualCandidateStartMs = now
                            else if (now - dualCandidateStartMs >= 100L) {
                                // Promote cleanly to two-hand pinch and cancel any single-hand tap/drag.
                                dualActive = true
                                tracker.reset()
                                palmStartMs = 0L
                                dualStartPlacement = curPlacement
                                dualLivePlacement = curPlacement
                                dualStartMid = mid
                                dualStartSpread = spread.coerceAtLeast(0.08f)
                                dualStartRollDeg = curRollDeg
                                dualStartYawDeg = curYawDeg
                                smoothYaw = curPlacement.yaw.toFloat()
                                smoothPitch = curPlacement.pitch.toFloat()
                                smoothRoll = curPlacement.roll.toFloat()
                                smoothZoom = curPlacement.zoom.toFloat()
                                smoothDist = curPlacement.distance
                                dualLastHintMs = 0L
                                dualLastHintText = ""
                            }
                        } else {
                            val dRollRaw = wrapAngleDelta(curRollDeg - dualStartRollDeg)
                            // Gentle deadzone + slower sensitivity so horizon stays easy to control.
                            val dRoll = when {
                                dRollRaw > 1.5f -> dRollRaw - 1.5f
                                dRollRaw < -1.5f -> dRollRaw + 1.5f
                                else -> 0f
                            }
                            val dYawZ = wrapAngleDelta(curYawDeg - dualStartYawDeg)
                            val tgtZoom = (dualStartPlacement.zoom + (spread - dualStartSpread) * 340f).coerceIn(50f, 350f)
                            val tgtDm = (dualStartPlacement.decimeters - (mid.z - dualStartMid.z) * 180f).coerceIn(25f, 300f)
                            val tgtYaw = (dualStartPlacement.yaw + (mid.x - dualStartMid.x) * 150f + dYawZ * 1.15f).coerceIn(-90f, 90f)
                            val tgtPitch = (dualStartPlacement.pitch + (mid.y - dualStartMid.y) * 165f).coerceIn(-60f, 75f)
                            val tgtRoll = (dualStartPlacement.roll + dRoll * 0.42f).coerceIn(-45f, 45f)

                            // Smooth exponential LERP to eliminate optical jitter & keep 60–90fps silky.
                            val alpha = 0.34f
                            smoothZoom += (tgtZoom - smoothZoom) * alpha
                            smoothDist += (tgtDm / 10f - smoothDist) * alpha
                            smoothYaw += (tgtYaw - smoothYaw) * alpha
                            smoothPitch += (tgtPitch - smoothPitch) * alpha
                            smoothRoll += (tgtRoll - smoothRoll) * alpha

                            dualLivePlacement = dualStartPlacement.copy(
                                zoom = tgtZoom.toInt(),
                                decimeters = tgtDm.toInt(),
                                yaw = tgtYaw.toInt(),
                                pitch = tgtPitch.toInt(),
                                roll = tgtRoll.toInt(),
                            ).bounded()
                            latestLivePlacement?.invoke(
                                smoothYaw,
                                smoothPitch,
                                smoothRoll,
                                smoothZoom,
                                smoothDist,
                                dualStartPlacement.sway,
                            )

                            // Throttle Compose hint texture updates (~12Hz) so HUD recomposition never drops frames!
                            if (now - dualLastHintMs >= 80L) {
                                val ys = if (dualLivePlacement.yaw >= 0) "+" else ""
                                val rs = if (dualLivePlacement.roll >= 0) "+" else ""
                                val hintText = "大小 ${dualLivePlacement.zoom}% · ${String.format("%.1f", dualLivePlacement.distance)}m · 转向 $ys${dualLivePlacement.yaw}° · 倾斜 $rs${dualLivePlacement.roll}°"
                                if (hintText != dualLastHintText) {
                                    dualLastHintText = hintText
                                    dualLastHintMs = now
                                    state.gestureProgress = ((smoothZoom - 50f) / 300f).coerceIn(0f, 1f)
                                    state.gestureHint = hintText
                                }
                            }
                            return@collectLatest
                        }
                    } else {
                        dualCandidateStartMs = 0L
                        if (dualActive) {
                            if (dualReleaseStartMs == 0L) dualReleaseStartMs = now
                            else if (now - dualReleaseStartMs >= 140L) {
                                val committed = dualLivePlacement.bounded()
                                latestOnPlace?.invoke(committed)
                                state.gestureProgress = null
                                state.showHint("已调整 · 大小 ${committed.zoom}% · ${String.format("%.1f", committed.distance)}m")
                                dualActive = false
                                dualReleaseStartMs = 0L
                                dualCooldownUntilMs = now + 260L
                            }
                            return@collectLatest
                        }
                    }
                } else if (dualActive) {
                    dualActive = false
                    dualCandidateStartMs = 0L
                    dualReleaseStartMs = 0L
                    state.gestureProgress = null
                }

                // 2) Open palm hold (~520ms) toggles control bar with edge-triggering (must lower/close palm
                //    before toggling again so looking at your open palm never accidentally hides the bar!).
                if (palmHand != null && activePinch == null && !tracker.active && !dualActive) {
                    palmReleaseStartMs = 0L
                    if (palmArmed) {
                        if (palmStartMs == 0L) palmStartMs = now
                        else if (now - palmStartMs >= 520L && now - lastPalmToggleMs >= 2200L) {
                            lastPalmToggleMs = now
                            palmStartMs = 0L
                            palmArmed = false
                            val nextHud = !hudOpen
                            onShowHud(nextHud)
                            state.showHint(if (nextHud) "手势 · 显示控制栏" else "手势 · 隐藏控制栏")
                        }
                    }
                } else {
                    palmStartMs = 0L
                    if (!palmArmed) {
                        if (palmReleaseStartMs == 0L) palmReleaseStartMs = now
                        else if (now - palmReleaseStartMs >= 260L) palmArmed = true
                    }
                }

                // 3) Only run single-hand pinch tap / drag when HUD is hidden so native UI gaze-pinch clicks never conflict.
                if (hudOpen || locked || dualActive || now < dualCooldownUntilMs) {
                    if (tracker.active) {
                        tracker.reset()
                        if (!dualActive) state.gestureHint = ""
                    }
                    return@collectLatest
                }

                val pinch = activePinch
                if (pinch != null) {
                    val pos = pinch.pinchPose.position
                    if (!tracker.active) {
                        tracker.active = true
                        tracker.downTimeMs = now
                        tracker.startPos = pos
                        tracker.axis = PinchDragAxis.NONE
                        tracker.startSeekMs = engine.positionMs
                        tracker.pendingSeekMs = -1L
                        tracker.startVolume = audio?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 0
                        tracker.lastVolumeStep = 0
                        android.util.Log.i("HandEye", "Single pinch start val=${pinch.pinchValue} pos=$pos")
                    } else {
                        val dx = pos.x - tracker.startPos.x
                        val dy = pos.y - tracker.startPos.y
                        if (tracker.axis == PinchDragAxis.NONE) {
                            if (abs(dx) > 0.055f && abs(dx) > abs(dy) * 1.25f && engine.durationMs > 0 && Store.currentSession?.isLive != true) {
                                tracker.axis = PinchDragAxis.SEEK_X
                            } else if (abs(dy) > 0.055f && abs(dy) > abs(dx) * 1.25f && audio != null) {
                                tracker.axis = PinchDragAxis.VOL_Y
                            }
                        }

                        when (tracker.axis) {
                            PinchDragAxis.SEEK_X -> {
                                val deltaMs = (dx / 0.10f * 12_000f).toLong()
                                val target = (tracker.startSeekMs + deltaMs).coerceIn(0L, engine.durationMs)
                                tracker.pendingSeekMs = target
                                val sign = if (deltaMs >= 0) "+" else ""
                                val hint = "手势快进 $sign${deltaMs / 1000}s · ${formatDurationMs(target)}"
                                state.gestureHint = hint
                                state.gestureProgress = if (engine.durationMs > 0) (target.toFloat() / engine.durationMs).coerceIn(0f, 1f) else null
                            }
                            PinchDragAxis.VOL_Y -> {
                                val am = audio ?: return@collectLatest
                                val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                                val steps = (dy / 0.032f).toInt()
                                if (steps != tracker.lastVolumeStep) {
                                    tracker.lastVolumeStep = steps
                                    val targetVol = (tracker.startVolume + steps).coerceIn(0, maxVol)
                                    runCatching { am.setStreamVolume(AudioManager.STREAM_MUSIC, targetVol, 0) }
                                    val pct = (targetVol * 100 / maxVol)
                                    val hint = "手势音量 $pct%"
                                    state.gestureHint = hint
                                }
                            }
                            PinchDragAxis.NONE -> Unit
                        }
                    }
                } else if (tracker.active) {
                    val heldMs = now - tracker.downTimeMs
                    when (tracker.axis) {
                        PinchDragAxis.SEEK_X -> {
                            lastQuickTapMs = 0L
                            val target = tracker.pendingSeekMs
                            if (target >= 0L) {
                                engine.seekTo(target)
                                state.gestureProgress = if (engine.durationMs > 0) (target.toFloat() / engine.durationMs).coerceIn(0f, 1f) else null
                                state.showHint("已跳转到 ${formatDurationMs(target)}")
                            } else {
                                state.gestureHint = ""
                                state.gestureProgress = null
                            }
                        }
                        PinchDragAxis.VOL_Y -> {
                            lastQuickTapMs = 0L
                            state.gestureProgress = null
                            state.showHint(state.gestureHint.ifBlank { "音量已调整" })
                        }
                        PinchDragAxis.NONE -> {
                            state.gestureProgress = null
                            if (heldMs <= 360L) {
                                if (lastQuickTapMs > 0L && (now - lastQuickTapMs) in 110L..480L) {
                                    lastQuickTapMs = 0L
                                    val wasPlaying = engine.isPlaying
                                    engine.togglePlayPause()
                                    state.showHint(if (wasPlaying) "双击捏合 · 暂停" else "双击捏合 · 播放")
                                } else {
                                    lastQuickTapMs = now
                                }
                            } else {
                                lastQuickTapMs = 0L
                            }
                        }
                    }
                    tracker.reset()
                }
            }
        }
    }
}

@Composable
internal fun HandEyeMenu(state: HandEyeState, onDone: () -> Unit) {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("手眼交互", color = GlassInk)
            SourceChoice(
                label = if (state.handEnabled) "手势 · 开" else "手势 · 关",
                active = state.handEnabled && state.handGranted,
            ) { state.setHand(!state.handEnabled, context) }
            SourceChoice(
                label = if (state.eyeEnabled) "眼动唤醒 · 开" else "眼动唤醒 · 关",
                active = state.eyeEnabled && state.eyeGranted,
            ) { state.setEye(!state.eyeEnabled, context) }
            if (!state.handGranted || !state.eyeGranted) {
                SourceChoice("授权权限", true) { state.requestPermissions() }
            }
            SourceChoice("完成", true, onDone)
        }
        Text(
            text = "隐藏控制栏时：双击捏合播放/暂停 · 捏住横/竖拖调进度/音量 · 张开手掌开关控制栏（放下后可再次切换）\n双手同时捏合：拉开调大小 · 前后推拉调远近 · 拧转/倾斜旋转 · 眼动看底部自动唤醒",
            color = GlassSecondary,
            fontSize = 18.sp,
            lineHeight = 26.sp,
        )
    }
}

/**
 * Controller thumbstick Left / Right seek (-10s / +10s) when the controller ray points at the
 * video screen and no Trigger / Grip / A modifier is held (zero conflict with screen drag/zoom).
 */
@Composable
internal fun ControllerStickSeek(
    handEye: HandEyeState,
    dragLocked: Boolean,
    isDome: Boolean,
) {
    val engine = Store.playbackEngine
    val locked by androidx.compose.runtime.rememberUpdatedState(dragLocked)
    val dome by androidx.compose.runtime.rememberUpdatedState(isDome)
    val stickX = remember { java.util.concurrent.atomic.AtomicReference(0f to 0L) }
    val pointingAtScreen = remember { java.util.concurrent.atomic.AtomicBoolean(true) }
    val provider = remember { runCatching { ControllerTrackingProvider() }.getOrNull() }

    DisposableEffect(provider) {
        val listener = ControllerTrackingProvider.ControllerActionListener { a ->
            val modifierHeld = a.left.triggerPressed || a.right.triggerPressed ||
                a.left.gripPressed || a.right.gripPressed || a.right.aButtonPressed
            if (modifierHeld) {
                stickX.set(0f to System.currentTimeMillis())
                return@ControllerActionListener
            }
            val lx = a.left.thumbstickValue.x
            val rx = a.right.thumbstickValue.x
            val useRight = abs(rx) >= abs(lx)
            val chosen = if (useRight) rx else lx
            stickX.set(chosen to System.currentTimeMillis())

            // Check whether the active controller ray is aimed toward the screen (-Z forward cone).
            val pose = if (useRight) provider?.latestData?.right else provider?.latestData?.left
            if (dome) {
                pointingAtScreen.set(true)
            } else if (pose != null) {
                val fwd = rotateForward(pose.rotation)
                // Forward dot product with -Z (0, 0, -1) = -fwd.z; >= 0.72 (~44 deg cone around screen)
                pointingAtScreen.set(-fwd.z >= 0.72f)
            } else {
                pointingAtScreen.set(true)
            }
        }
        runCatching { provider?.addControllerActionListener(listener); provider?.start() }
        onDispose { runCatching { provider?.removeControllerActionListener(listener); provider?.stop() } }
    }

    LaunchedEffect(provider) {
        var lastDir = 0
        var lastSeekMs = 0L
        while (true) {
            kotlinx.coroutines.delay(50L)
            if (locked || engine.durationMs <= 0L || Store.currentSession?.isLive == true) {
                lastDir = 0
                continue
            }
            val (x, ts) = stickX.get()
            val now = System.currentTimeMillis()
            if (now - ts > 250L || !pointingAtScreen.get()) {
                lastDir = 0
                continue
            }
            val dir = when {
                x > 0.55f -> 1
                x < -0.55f -> -1
                else -> 0
            }
            if (dir == 0) {
                lastDir = 0
                continue
            }
            val repeatDelay = if (dir != lastDir) 0L else 380L
            if (now - lastSeekMs >= repeatDelay) {
                lastDir = dir
                lastSeekMs = now
                val stepMs = dir * 10_000L
                val target = (engine.positionMs + stepMs).coerceIn(0L, engine.durationMs)
                engine.seekTo(target)
                handEye.gestureProgress = (target.toFloat() / engine.durationMs).coerceIn(0f, 1f)
                val label = if (dir > 0) "快进 +10s" else "快退 -10s"
                handEye.showHint("$label · ${formatDurationMs(target)}")
            }
        }
    }
}
