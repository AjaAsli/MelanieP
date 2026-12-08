package com.melanie.ecosystem.core.network

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import com.melanie.ecosystem.core.common.DeviceInfoProvider
import com.melanie.ecosystem.core.common.ProtocolConstants
import com.melanie.ecosystem.core.database.PairedDeviceDao
import com.melanie.ecosystem.core.security.CryptoManager
import com.melanie.ecosystem.domain.DiscoveredDevice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.nio.charset.StandardCharsets
import kotlin.coroutines.resume

class NsdDiscoveryManager(
    private val context: Context,
    private val deviceInfoProvider: DeviceInfoProvider,
    private val cryptoManager: CryptoManager,
    private val pairedDeviceDao: PairedDeviceDao
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val nsdManager: NsdManager? =
        context.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val wifiManager: WifiManager? =
        context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager

    private val resolveMutex = Mutex()
    private var multicastLock: WifiManager.MulticastLock? = null
    private var registrationListener: NsdManager.RegistrationListener? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private var discoveryTimeoutJob: Job? = null

    private val discoveredMap = LinkedHashMap<String, DiscoveredDevice>()

    private val _discoveredDevices = MutableStateFlow<List<DiscoveredDevice>>(emptyList())
    val discoveredDevices: StateFlow<List<DiscoveredDevice>> = _discoveredDevices.asStateFlow()

    private val _isDiscovering = MutableStateFlow(false)
    val isDiscovering: StateFlow<Boolean> = _isDiscovering.asStateFlow()

    private val _statusMessage = MutableStateFlow("Ready to scan local Wi-Fi")
    val statusMessage: StateFlow<String> = _statusMessage.asStateFlow()

    fun registerService(deviceName: String, port: Int) {
        val manager = nsdManager ?: return
        unregisterService()
        val hw = deviceInfoProvider.getHardwareInfo()
        val localId = cryptoManager.getLocalDeviceId()
        val serviceInfo = NsdServiceInfo().apply {
            serviceName = "Melanie-${localId.take(6)}"
            serviceType = ProtocolConstants.NSD_SERVICE_TYPE
            setPort(port)
            setAttribute("id", localId)
            setAttribute("name", deviceName.take(32))
            setAttribute("mfg", hw.manufacturer.take(24))
            setAttribute("model", hw.model.take(24))
        }

        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) {}
            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
            override fun onServiceUnregistered(arg0: NsdServiceInfo) {}
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
        }
        registrationListener = listener
        runCatching {
            manager.registerService(serviceInfo, NsdManager.PROTOCOL_DNS_SD, listener)
        }
    }

    fun unregisterService() {
        val manager = nsdManager ?: return
        registrationListener?.let { listener ->
            runCatching { manager.unregisterService(listener) }
        }
        registrationListener = null
    }

    fun startDiscovery() {
        val manager = nsdManager ?: run {
            _statusMessage.value = "NSD service unavailable on this device"
            return
        }
        if (_isDiscovering.value) return

        discoveredMap.clear()
        _discoveredDevices.value = emptyList()
        _isDiscovering.value = true
        _statusMessage.value = "Scanning local network (15s)..."

        acquireMulticastLock()

        val localId = cryptoManager.getLocalDeviceId()
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {
                _statusMessage.value = "Listening for _melanie._tcp. services..."
            }

            override fun onServiceFound(service: NsdServiceInfo) {
                if (!service.serviceType.contains("_melanie._tcp")) return
                scope.launch {
                    resolveMutex.withLock {
                        val resolved = resolveServiceSafe(manager, service) ?: return@withLock
                        val attrs = resolved.attributes
                        val remoteId = attrs["id"]?.toString(StandardCharsets.UTF_8)
                        if (remoteId == localId) return@withLock
                        val host = resolved.host?.hostAddress ?: return@withLock
                        val port = resolved.port
                        if (port <= 0) return@withLock

                        val key = remoteId ?: "${resolved.serviceName}@$host"
                        val isPaired = remoteId != null && pairedDeviceDao.getById(remoteId) != null
                        val item = DiscoveredDevice(
                            serviceName = resolved.serviceName,
                            deviceId = remoteId,
                            deviceName = attrs["name"]?.toString(StandardCharsets.UTF_8)
                                ?: resolved.serviceName,
                            manufacturer = attrs["mfg"]?.toString(StandardCharsets.UTF_8) ?: "Android",
                            model = attrs["model"]?.toString(StandardCharsets.UTF_8) ?: "Device",
                            host = host,
                            port = port,
                            isAlreadyPaired = isPaired
                        )
                        synchronized(discoveredMap) {
                            discoveredMap[key] = item
                            _discoveredDevices.value = discoveredMap.values.toList()
                        }
                    }
                }
            }

            override fun onServiceLost(service: NsdServiceInfo) {
                synchronized(discoveredMap) {
                    discoveredMap.entries.removeIf { it.value.serviceName == service.serviceName }
                    _discoveredDevices.value = discoveredMap.values.toList()
                }
            }

            override fun onDiscoveryStopped(serviceType: String) {
                _isDiscovering.value = false
                releaseMulticastLock()
            }

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                _isDiscovering.value = false
                releaseMulticastLock()
                _statusMessage.value = "Discovery failed (code $errorCode). Use QR or manual pairing if Wi-Fi blocks multicast."
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                _isDiscovering.value = false
                releaseMulticastLock()
            }
        }

        discoveryListener = listener
        runCatching {
            manager.discoverServices(ProtocolConstants.NSD_SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        }.onFailure {
            _isDiscovering.value = false
            releaseMulticastLock()
            _statusMessage.value = "Failed to start NSD scan: ${it.message}"
            return
        }

        discoveryTimeoutJob?.cancel()
        discoveryTimeoutJob = scope.launch {
            delay(ProtocolConstants.NSD_DISCOVERY_TIMEOUT_MS)
            stopDiscovery()
            val count = _discoveredDevices.value.size
            _statusMessage.value = if (count == 0) {
                "Scan complete (0 devices). Use QR code if router blocks mDNS."
            } else {
                "Scan complete ($count device(s) found)"
            }
        }
    }

    fun stopDiscovery() {
        discoveryTimeoutJob?.cancel()
        discoveryTimeoutJob = null
        val manager = nsdManager
        val listener = discoveryListener
        discoveryListener = null
        if (manager != null && listener != null) {
            runCatching { manager.stopServiceDiscovery(listener) }
        }
        _isDiscovering.value = false
        releaseMulticastLock()
    }

    @Suppress("DEPRECATION")
    private suspend fun resolveServiceSafe(
        manager: NsdManager,
        serviceInfo: NsdServiceInfo
    ): NsdServiceInfo? = suspendCancellableCoroutine { cont ->
        val listener = object : NsdManager.ResolveListener {
            override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                if (cont.isActive) cont.resume(null)
            }

            override fun onServiceResolved(info: NsdServiceInfo) {
                if (cont.isActive) cont.resume(info)
            }
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                manager.resolveService(serviceInfo, { runnable -> runnable.run() }, listener)
            } else {
                manager.resolveService(serviceInfo, listener)
            }
        }.onFailure {
            if (cont.isActive) cont.resume(null)
        }
    }

    private fun acquireMulticastLock() {
        runCatching {
            if (multicastLock == null) {
                multicastLock = wifiManager?.createMulticastLock("MelanieNsdLock")?.apply {
                    setReferenceCounted(false)
                }
            }
            if (multicastLock?.isHeld == false) {
                multicastLock?.acquire()
            }
        }
    }

    private fun releaseMulticastLock() {
        runCatching {
            if (multicastLock?.isHeld == true) {
                multicastLock?.release()
            }
        }
    }
}
