package com.pico.mydouyin.spatial.ui

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import java.net.Inet4Address
import kotlinx.coroutines.isActive
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow

internal fun smbDevices(context:Context)=callbackFlow<Map<String,String>> {
    val nsd=checkNotNull(context.getSystemService(NsdManager::class.java))
    val callbacks=mutableMapOf<String,NsdManager.ServiceInfoCallback>()
    val devices=mutableMapOf<String,String>()
    fun remove(name:String) {
        callbacks.remove(name)?.let { runCatching { nsd.unregisterServiceInfoCallback(it) } }
        devices.remove(name)
        trySend(devices.toMap())
    }
    val listener=object:NsdManager.DiscoveryListener {
        override fun onDiscoveryStarted(type:String) {}
        override fun onDiscoveryStopped(type:String) {}
        override fun onStartDiscoveryFailed(type:String,code:Int) { close(IllegalStateException()) }
        override fun onStopDiscoveryFailed(type:String,code:Int) {}
        override fun onServiceLost(info:NsdServiceInfo) { remove(info.serviceName) }
        override fun onServiceFound(info:NsdServiceInfo) {
            val name=info.serviceName
            if(!isActive || callbacks.containsKey(name)) return
            val cb=object:NsdManager.ServiceInfoCallback {
                override fun onServiceInfoCallbackRegistrationFailed(code:Int) { callbacks.remove(name) }
                override fun onServiceInfoCallbackUnregistered() {}
                override fun onServiceLost() { remove(name) }
                override fun onServiceUpdated(service:NsdServiceInfo) {
                    if(callbacks[name]!==this) return
                    val ip=service.hostAddresses.filterIsInstance<Inet4Address>().firstOrNull()?.hostAddress ?: return
                    if(service.port !in 1..65535) return
                    devices[name]=if(service.port==445) ip else ip+":"+service.port
                    trySend(devices.toMap())
                }
            }
            callbacks[name]=cb
            runCatching { nsd.registerServiceInfoCallback(info,context.mainExecutor,cb) }
                .onFailure { callbacks.remove(name) }
        }
    }
    nsd.discoverServices("_smb._tcp",NsdManager.PROTOCOL_DNS_SD,null as android.net.Network?,context.mainExecutor,listener)
    awaitClose {
        runCatching { nsd.stopServiceDiscovery(listener) }
        callbacks.keys.toList().forEach(::remove)
    }
}

