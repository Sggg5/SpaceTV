package com.pico.mydouyin.spatial.platform

import android.os.SystemClock
import android.os.Bundle
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import java.lang.ref.WeakReference
import com.pico.mydouyin.spatial.ui.LibraryPicker
import com.pico.mydouyin.spatial.state.SpatialAppStore
import com.pico.mydouyin.spatial.ui.ProjectionStage
import com.pico.spatial.ui.platform.stub.SpatialLaunchActivity

class LaunchActivity : SpatialLaunchActivity() {
    companion object {
        private var current:WeakReference<LaunchActivity>?=null
        fun requestLocalMedia():Boolean {
            val activity=current?.get() ?: return false
            val permissions=if(Build.VERSION.SDK_INT>=34) arrayOf(android.Manifest.permission.READ_MEDIA_VIDEO,
                android.Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
                else if(Build.VERSION.SDK_INT>=33) arrayOf(android.Manifest.permission.READ_MEDIA_VIDEO)
                else arrayOf(android.Manifest.permission.READ_EXTERNAL_STORAGE)
            activity.requestPermissions(permissions,4202)
            return true
        }
        fun chooseLocalFolder():Boolean {
            val activity=current?.get() ?: return false
            activity.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION),4201)
            return true
        }
        fun chooseLocalVideo():Boolean {
            val activity=current?.get() ?: return false
            val intent=Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("video/*")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
            activity.startActivityForResult(intent,4203)
            return true
        }
        fun requestRecordAudio():Boolean {
            val activity=current?.get() ?: return false
            activity.requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO),4204)
            return true
        }
        val handEyePermissionResult = androidx.compose.runtime.mutableIntStateOf(0)
        fun requestHandEye(permissions:Array<String>):Boolean {
            val activity=current?.get() ?: return false
            if(permissions.isEmpty()) return true
            activity.requestPermissions(permissions,4205)
            return true
        }
    }
    private var screenOffReceiver: BroadcastReceiver? = null

    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        current=WeakReference(this)
        // Auto-pause active playback when the headset enters sleep / is taken off.
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action == Intent.ACTION_SCREEN_OFF) {
                    SpatialAppStore.playbackEngine.pause()
                }
            }
        }
        screenOffReceiver = receiver
        runCatching { registerReceiver(receiver, IntentFilter(Intent.ACTION_SCREEN_OFF)) }
    }
    override fun onDestroy() {
        screenOffReceiver?.let { runCatching { unregisterReceiver(it) } }
        screenOffReceiver = null
        if(current?.get()===this) current=null
        super.onDestroy()
    }
    override fun onRequestPermissionsResult(requestCode:Int,permissions:Array<out String>,grantResults:IntArray) {
        super.onRequestPermissionsResult(requestCode,permissions,grantResults)
        if(requestCode==4202) LibraryPicker.permissionResult.value++
        if(requestCode==4205) handEyePermissionResult.intValue++
    }
    @Deprecated("Deprecated in Android")
    override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?) {
        super.onActivityResult(requestCode,resultCode,data)
        if(requestCode==4201 && resultCode==RESULT_OK) data?.data?.let { uri ->
            runCatching { contentResolver.takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            LibraryPicker.result.value=uri.toString()
        } else if(requestCode==4203 && resultCode==RESULT_OK) data?.data?.let { uri ->
            runCatching { contentResolver.takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            LibraryPicker.videoResult.value=uri
        }
    }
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
