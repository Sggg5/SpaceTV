package com.pico.mydouyin.spatial.platform

import android.os.SystemClock
import com.pico.mydouyin.spatial.state.SpatialAppStore
import com.pico.mydouyin.spatial.ui.ProjectionStage
import com.pico.spatial.ui.platform.stub.SpatialLaunchActivity

class LaunchActivity : SpatialLaunchActivity() {
    private var lastBackMs = 0L

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        val exitStage = ProjectionStage.requestExit
        if (ProjectionStage.active && exitStage != null) {
            exitStage()
            return
        }
        val now = SystemClock.elapsedRealtime()
        if (now - lastBackMs <= 2000L) {
            @Suppress("DEPRECATION")
            super.onBackPressed()
        } else {
            lastBackMs = now
            SpatialAppStore.showToast("再按一次 B 键退出空间TV")
        }
    }
}
