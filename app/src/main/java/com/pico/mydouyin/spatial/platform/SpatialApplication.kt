package com.pico.mydouyin.spatial.platform

import android.app.Application
import com.pico.mydouyin.spatial.mainApp
import com.pico.mydouyin.spatial.state.SpatialAppStore
import com.pico.spatial.ui.foundation.dsl.launch

class SpatialApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        SpatialAppStore.init(this)
        com.pico.mydouyin.spatial.ui.QuarkDrive.init(this)
        launch(::mainApp)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        SpatialAppStore.trimMemory(level)
    }
}
