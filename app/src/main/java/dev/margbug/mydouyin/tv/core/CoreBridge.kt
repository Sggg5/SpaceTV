package dev.margbug.mydouyin.tv.core

import java.io.File

/**
 * JNI entry points of libmydouyin_core.so.
 * Must stay in package `dev.margbug.mydouyin.tv.core` to match exported C symbols:
 * `Java_dev_margbug_mydouyin_tv_core_CoreBridge_*`.
 */
object CoreBridge {
    private var tried = false
    private var loadError: Throwable? = null

    @Volatile
    var isLoaded = false
        private set

    @Synchronized
    fun load(dataDir: File): Throwable? {
        if (!tried) {
            tried = true
            NativeCrash.redirectStderr(dataDir)
            loadError = try {
                System.loadLibrary("mydouyin_core")
                null
            } catch (e: UnsatisfiedLinkError) {
                e
            } catch (e: SecurityException) {
                e
            }
            isLoaded = loadError == null
        }
        return loadError
    }

    external fun startCore(dataDir: String, cacheDir: String, configJson: String): String
    external fun stopCore()
    external fun trimMemory(level: Int)
}
