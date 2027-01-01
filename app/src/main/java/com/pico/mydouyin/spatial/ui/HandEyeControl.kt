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

private fun isFist(hand: HandPose): Boolean {
    val wrist = runCatching { hand[HandJoint.Index.WRIST].position }.getOrNull() ?: return false
    fun curled(tip: HandJoint.Index, mid: HandJoint.Index, prox: HandJoint.Index): Boolean {
        val tipPos = runCatching { hand[tip].position }.getOrNull() ?: return false
        val midPos = runCatching { hand[mid].position }.getOrNull() ?: return false
        val proxPos = runCatching { hand[prox].position }.getOrNull() ?: return false
        val dTip = dist3(wrist, tipPos)
        val dMid = dist3(wrist, midPos)
        val dProx = dist3(wrist, proxPos)
        // Strict closed fist: fingertip tucked closer to wrist than middle knuckle AND near proximal knuckle.
        return dTip < dMid * 0.96f && dTip < dProx * 1.30f
    }
    return curled(HandJoint.Index.INDEX_TIP, HandJoint.Index.INDEX_INTERMEDIATE, HandJoint.Index.INDEX_PROXIMAL) &&
        curled(HandJoint.Index.MIDDLE_TIP, HandJoint.Index.MIDDLE_INTERMEDIATE, HandJoint.Index.MIDDLE_PROXIMAL) &&
        curled(HandJoint.Index.RING_TIP, HandJoint.Index.RING_INTERMEDIATE, HandJoint.Index.RING_PROXIMAL) &&
        curled(HandJoint.Index.LITTLE_TIP, HandJoint.Index.LITTLE_INTERMEDIATE, HandJoint.Index.LITTLE_PROXIMAL)
}

private enum class FistMode { NONE, ONE_HAND, TWO_HAND }

private fun fistCenter(hand: HandPose): Vector3? =
    runCatching { hand[HandJoint.Index.WRIST].position }.getOrNull()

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

            var fistCandidateStartMs = 0L
            var fistReleaseStartMs = 0L
            var fistMode = FistMode.NONE
            var fistUseRight = true
            var fistStartPos = Vector3(0f, 0f, 0f)
            var fistStartSpread = 0.25f
            var fistStartPlacement = CinemaPlacement()
            var fistLivePlacement = CinemaPlacement()

            handProvider.dataFlow.collectLatest { data ->
                val now = System.currentTimeMillis()
                if (now - lastSampleMs < 33L) return@collectLatest
                lastSampleMs = now

                val hudOpen = latestHudVisible
                val locked = latestDragLocked
                val inCinema = latestCinema
                val curPlacement = latestPlacement

                val leftFist = data.left?.takeIf { isFist(it) }
                val rightFist = data.right?.takeIf { isFist(it) }
                val palmHand = data.right?.takeIf { isOpenPalm(it) } ?: data.left?.takeIf { isOpenPalm(it) }
                val activePinch: HandPinch? =
                    data.rightPinch?.takeIf { it.isReady && it.pinchValue > 0.72f }
                        ?: data.leftPinch?.takeIf { it.isReady && it.pinchValue > 0.72f }

                // 1) Fist screen placement (single hand: yaw/pitch/distance; two hands: zoom/distance).
                if (inCinema && !locked && curPlacement != null && latestOnPlace != null && !tracker.active) {
                    val detectedMode = when {
                        leftFist != null && rightFist != null -> FistMode.TWO_HAND
                        leftFist != null || rightFist != null -> FistMode.ONE_HAND
                        else -> FistMode.NONE
                    }
                    if (detectedMode != FistMode.NONE && (fistMode != FistMode.NONE || activePinch == null)) {
                        fistReleaseStartMs = 0L
                        if (fistMode == FistMode.NONE) {
                            if (fistCandidateStartMs == 0L) fistCandidateStartMs = now
                            else if (now - fistCandidateStartMs >= 320L) {
                                fistMode = detectedMode
                                fistStartPlacement = curPlacement
                                fistLivePlacement = curPlacement
                                palmStartMs = 0L
                                if (detectedMode == FistMode.TWO_HAND) {
                                    val lp = fistCenter(leftFist!!)
                                    val rp = fistCenter(rightFist!!)
                                    if (lp != null && rp != null) {
                                        fistStartSpread = dist3(lp, rp).coerceAtLeast(0.08f)
                                        fistStartPos = Vector3((lp.x + rp.x) * 0.5f, (lp.y + rp.y) * 0.5f, (lp.z + rp.z) * 0.5f)
                                    } else fistMode = FistMode.NONE
                                } else {
                                    val chosen = rightFist ?: leftFist!!
                                    fistUseRight = rightFist != null
                                    val cp = fistCenter(chosen)
                                    if (cp != null) fistStartPos = cp else fistMode = FistMode.NONE
                                }
                            }
                        } else if (detectedMode == FistMode.TWO_HAND && fistMode == FistMode.ONE_HAND) {
                            // Smoothly promote single-hand grab to two-hand zoom/distance.
                            val lp = fistCenter(leftFist!!)
                            val rp = fistCenter(rightFist!!)
                            if (lp != null && rp != null) {
                                fistMode = FistMode.TWO_HAND
                                fistStartPlacement = fistLivePlacement
                                fistStartSpread = dist3(lp, rp).coerceAtLeast(0.08f)
                                fistStartPos = Vector3((lp.x + rp.x) * 0.5f, (lp.y + rp.y) * 0.5f, (lp.z + rp.z) * 0.5f)
                            }
                        } else if (fistMode == FistMode.TWO_HAND && detectedMode == FistMode.TWO_HAND) {
                            val lp = fistCenter(leftFist!!)
                            val rp = fistCenter(rightFist!!)
                            if (lp != null && rp != null) {
                                val spread = dist3(lp, rp)
                                val avgZ = (lp.z + rp.z) * 0.5f
                                val zoom = (fistStartPlacement.zoom + (spread - fistStartSpread) * 340f).toInt().coerceIn(50, 350)
                                val dm = (fistStartPlacement.decimeters - (avgZ - fistStartPos.z) * 180f).toInt().coerceIn(25, 300)
                                fistLivePlacement = fistStartPlacement.copy(zoom = zoom, decimeters = dm).bounded()
                                latestLivePlacement?.invoke(
                                    fistLivePlacement.yaw.toFloat(),
                                    fistLivePlacement.pitch.toFloat(),
                                    fistLivePlacement.roll.toFloat(),
                                    fistLivePlacement.zoom.toFloat(),
                                    fistLivePlacement.distance,
                                    fistLivePlacement.sway,
                                )
                                state.gestureProgress = ((zoom - 50f) / 300f).coerceIn(0f, 1f)
                                state.gestureHint = "握拳缩放 $zoom% · 远近 ${String.format("%.1f", fistLivePlacement.distance)}m"
                            }
                        } else if (fistMode == FistMode.ONE_HAND) {
                            val chosen = if (fistUseRight) (rightFist ?: leftFist) else (leftFist ?: rightFist)
                            val cp = chosen?.let { fistCenter(it) }
                            if (cp != null) {
                                val dx = cp.x - fistStartPos.x
                                val dy = cp.y - fistStartPos.y
                                val dz = cp.z - fistStartPos.z
                                val yaw = (fistStartPlacement.yaw + dx * 190f).toInt().coerceIn(-90, 90)
                                val pitch = (fistStartPlacement.pitch + dy * 170f).toInt().coerceIn(-60, 75)
                                val dm = (fistStartPlacement.decimeters - dz * 180f).toInt().coerceIn(25, 300)
                                fistLivePlacement = fistStartPlacement.copy(yaw = yaw, pitch = pitch, decimeters = dm).bounded()
                                latestLivePlacement?.invoke(
                                    fistLivePlacement.yaw.toFloat(),
                                    fistLivePlacement.pitch.toFloat(),
                                    fistLivePlacement.roll.toFloat(),
                                    fistLivePlacement.zoom.toFloat(),
                                    fistLivePlacement.distance,
                                    fistLivePlacement.sway,
                                )
                                val ys = if (yaw >= 0) "+" else ""
                                val ps = if (pitch >= 0) "+" else ""
                                state.gestureProgress = null
                                state.gestureHint = "握拳方向 $ys${yaw}° · 仰角 $ps${pitch}° · ${String.format("%.1f", fistLivePlacement.distance)}m"
                            }
                        }
                        if (fistMode != FistMode.NONE) return@collectLatest
                    } else {
                        fistCandidateStartMs = 0L
                        if (fistMode != FistMode.NONE) {
                            if (fistReleaseStartMs == 0L) fistReleaseStartMs = now
                            else if (now - fistReleaseStartMs >= 130L) {
                                val committed = fistLivePlacement.bounded()
                                latestOnPlace?.invoke(committed)
                                state.gestureProgress = null
                                state.showHint("已调整 · 大小 ${committed.zoom}% · ${String.format("%.1f", committed.distance)}m")
                                fistMode = FistMode.NONE
                                fistReleaseStartMs = 0L
                            }
                            return@collectLatest
                        }
                    }
                } else if (fistMode != FistMode.NONE) {
                    fistMode = FistMode.NONE
                    fistCandidateStartMs = 0L
                    fistReleaseStartMs = 0L
                    state.gestureProgress = null
                }

                // 2) Open palm hold (~520ms) toggles control bar with edge-triggering (must lower/close palm
                //    before toggling again so looking at your open palm never accidentally hides the bar!).
                if (palmHand != null && activePinch == null && !tracker.active) {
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

                // 3) Only run pinch tap / drag when HUD is hidden so native UI gaze-pinch clicks never conflict.
                if (hudOpen || locked) {
                    tracker.reset()
                    if (fistMode == FistMode.NONE) state.gestureHint = ""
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
                            state.gestureProgress = null
                            state.showHint(state.gestureHint.ifBlank { "音量已调整" })
                        }
                        PinchDragAxis.NONE -> {
                            state.gestureProgress = null
                            if (heldMs <= 360L) {
                                val wasPlaying = engine.isPlaying
                                engine.togglePlayPause()
                                state.showHint(if (wasPlaying) "手势 · 暂停" else "手势 · 播放")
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
            text = "隐藏控制栏时：轻捏播放/暂停 · 捏住横/竖拖调进度/音量 · 张开手掌开关控制栏（放下后可再次切换）\n握拳调节：单手握拳拖动调方向/远近 · 双手握拳拉开调大小/远近 · 眼动看底部自动唤醒",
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
