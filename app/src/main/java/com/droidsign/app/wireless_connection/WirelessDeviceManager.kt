package com.droidsign.app.wireless_connection

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class DiscoveredWirelessHost(
    val name: String,
    val hostAddress: String,
    val port: Int,
    val source: String
)

class WirelessDeviceManager(context: Context) {

    private val nsdManager: NsdManager? =
        context.getSystemService(Context.NSD_SERVICE) as? NsdManager

    private val _hosts = MutableStateFlow<List<DiscoveredWirelessHost>>(emptyList())
    val hosts: StateFlow<List<DiscoveredWirelessHost>> = _hosts.asStateFlow()

    private var discoveryListener: NsdManager.DiscoveryListener? = null

    // NsdManager only allows one resolve at a time, so queue them.
    private val lock = Any()
    private val pending = ArrayDeque<NsdServiceInfo>()
    private var resolving = false

    private fun enqueueResolve(info: NsdServiceInfo) {
        synchronized(lock) { pending.addLast(info) }
        resolveNext()
    }

    private fun resolveNext() {
        val manager = nsdManager ?: return
        val next: NsdServiceInfo = synchronized(lock) {
            if (resolving) return
            val item = pending.removeFirstOrNull() ?: return
            resolving = true
            item
        }
        try {
            manager.resolveService(next, object : NsdManager.ResolveListener {
                override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                    finishResolve()
                }

                override fun onServiceResolved(info: NsdServiceInfo) {
                    val ip = info.host?.hostAddress
                    if (ip != null) {
                        val entry = DiscoveredWirelessHost(
                            name = info.serviceName ?: "iPhone over Wi-Fi",
                            hostAddress = ip,
                            port = if (info.port > 0) info.port else 62078,
                            source = "mDNS"
                        )
                        _hosts.value = _hosts.value.filterNot { it.hostAddress == ip } + entry
                    }
                    finishResolve()
                }
            })
        } catch (_: Exception) {
            finishResolve()
        }
    }

    private fun finishResolve() {
        synchronized(lock) { resolving = false }
        resolveNext()
    }

    fun startDiscovery(serviceType: String = "_apple-mobdev2._tcp.") {
        val manager = nsdManager ?: return
        if (discoveryListener != null) return

        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {}

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                enqueueResolve(serviceInfo)
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                val lostName = serviceInfo.serviceName
                _hosts.value = _hosts.value.filterNot { it.name == lostName }
            }

            override fun onDiscoveryStopped(serviceType: String) {}

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                discoveryListener = null
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
        }

        discoveryListener = listener
        try {
            manager.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (_: Exception) {
            discoveryListener = null
        }
    }

    fun addManualHost(ipAddress: String, port: Int = 62078): Boolean {
        val trimmed = ipAddress.trim()
        if (trimmed.isEmpty() || port !in 1..65535) return false
        val entry = DiscoveredWirelessHost(
            name = "Manual iPhone ($trimmed)",
            hostAddress = trimmed,
            port = port,
            source = "Manual IP"
        )
        _hosts.value = _hosts.value.filterNot { it.hostAddress == trimmed } + entry
        return true
    }

    fun stopDiscovery() {
        discoveryListener?.let {
            try {
                nsdManager?.stopServiceDiscovery(it)
            } catch (_: IllegalArgumentException) {
                // Already stopped
            }
        }
        discoveryListener = null
    }
}
