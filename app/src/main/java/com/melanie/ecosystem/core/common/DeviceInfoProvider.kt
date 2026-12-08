package com.melanie.ecosystem.core.common

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.os.BatteryManager
import android.os.Build
import com.melanie.ecosystem.BuildConfig
import java.net.Inet4Address
import java.net.NetworkInterface

data class HardwareInfo(
    val manufacturer: String,
    val model: String,
    val androidVersion: String,
    val sdkInt: Int,
    val appVersion: String,
    val defaultDeviceName: String
)

data class BatteryTelemetry(
    val percentage: Int,
    val isCharging: Boolean,
    val powerSourceLabel: String
)

data class LocalNetworkInfo(
    val primaryIpv4: String?,
    val isConnected: Boolean,
    val transportLabel: String
)

class DeviceInfoProvider(private val context: Context) {

    fun getHardwareInfo(): HardwareInfo {
        val manufacturer = Build.MANUFACTURER.replaceFirstChar { it.uppercase() }
        val model = Build.MODEL
        val defaultName = if (model.startsWith(manufacturer, ignoreCase = true)) {
            model
        } else {
            "$manufacturer $model"
        }
        return HardwareInfo(
            manufacturer = manufacturer,
            model = model,
            androidVersion = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            sdkInt = Build.VERSION.SDK_INT,
            appVersion = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
            defaultDeviceName = defaultName
        )
    }

    fun getBatteryTelemetry(intentOverride: Intent? = null): BatteryTelemetry {
        val batteryIntent = intentOverride ?: context.registerReceiver(
            null,
            IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        )
        val batteryManager = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        val pctFromManager = batteryManager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            ?.takeIf { it in 0..100 }

        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val pctFromIntent = if (level >= 0 && scale > 0) ((level * 100f) / scale).toInt().coerceIn(0, 100) else 0

        val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL

        val plugged = batteryIntent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        val source = when {
            plugged == BatteryManager.BATTERY_PLUGGED_AC -> "AC Charger"
            plugged == BatteryManager.BATTERY_PLUGGED_USB -> "USB"
            plugged == BatteryManager.BATTERY_PLUGGED_WIRELESS -> "Wireless"
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                plugged == BatteryManager.BATTERY_PLUGGED_DOCK -> "Dock"
            isCharging -> "External Power"
            else -> "Battery"
        }

        return BatteryTelemetry(
            percentage = pctFromManager ?: pctFromIntent,
            isCharging = isCharging,
            powerSourceLabel = source
        )
    }

    fun getLocalNetworkInfo(): LocalNetworkInfo {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val activeNetwork = cm?.activeNetwork
        val caps = activeNetwork?.let { cm.getNetworkCapabilities(it) }
        val linkProps: LinkProperties? = activeNetwork?.let { cm.getLinkProperties(it) }

        val linkIpv4 = linkProps?.linkAddresses
            ?.map { it.address }
            ?.filterIsInstance<Inet4Address>()
            ?.firstOrNull { !it.isLoopbackAddress && it.isSiteLocalAddress }
            ?.hostAddress

        val interfaceIpv4 = linkIpv4 ?: findLocalSiteIpv4FromInterfaces()
        val transport = when {
            caps?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) == true -> "Wi-Fi"
            caps?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET) == true -> "Ethernet"
            interfaceIpv4 != null -> "Local Hotspot / LAN"
            else -> "Disconnected"
        }

        return LocalNetworkInfo(
            primaryIpv4 = interfaceIpv4,
            isConnected = interfaceIpv4 != null,
            transportLabel = transport
        )
    }

    private fun findLocalSiteIpv4FromInterfaces(): String? {
        return try {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return null
            val candidates = mutableListOf<String>()
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                        val host = addr.hostAddress ?: continue
                        if (iface.name.startsWith("wlan") || iface.name.startsWith("ap")) {
                            return host
                        }
                        candidates.add(host)
                    }
                }
            }
            candidates.firstOrNull()
        } catch (_: Exception) {
            null
        }
    }
}
