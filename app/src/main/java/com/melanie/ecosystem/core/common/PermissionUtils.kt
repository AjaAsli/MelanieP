package com.melanie.ecosystem.core.common

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

data class PermissionStatusItem(
    val title: String,
    val permission: String,
    val isGranted: Boolean,
    val description: String
)

object PermissionUtils {

    fun requiredDiscoveryPermissions(): List<String> {
        val list = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            list.add(Manifest.permission.NEARBY_WIFI_DEVICES)
            list.add(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            list.add(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
            list.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
        return list
    }

    fun requiredBluetoothPermissions(): List<String> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            listOf(
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_SCAN
            )
        } else {
            listOf(
                Manifest.permission.BLUETOOTH,
                Manifest.permission.BLUETOOTH_ADMIN
            )
        }
    }

    fun hasBluetoothConnectPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            hasPermission(context, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            hasPermission(context, Manifest.permission.BLUETOOTH)
        }
    }

    fun hasCameraPermission(context: Context): Boolean =
        hasPermission(context, Manifest.permission.CAMERA)

    fun hasPermission(context: Context, permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    fun inspectAllRelevantPermissions(context: Context): List<PermissionStatusItem> {
        val items = mutableListOf<PermissionStatusItem>()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            items.add(
                PermissionStatusItem(
                    title = "Nearby Wi-Fi Devices",
                    permission = Manifest.permission.NEARBY_WIFI_DEVICES,
                    isGranted = hasPermission(context, Manifest.permission.NEARBY_WIFI_DEVICES),
                    description = "Used for local NSD discovery without requiring Location."
                )
            )
            items.add(
                PermissionStatusItem(
                    title = "Notifications",
                    permission = Manifest.permission.POST_NOTIFICATIONS,
                    isGranted = hasPermission(context, Manifest.permission.POST_NOTIFICATIONS),
                    description = "Shows active file transfer progress and Device Finder alerts."
                )
            )
        } else {
            items.add(
                PermissionStatusItem(
                    title = "Fine Location (Legacy Wi-Fi)",
                    permission = Manifest.permission.ACCESS_FINE_LOCATION,
                    isGranted = hasPermission(context, Manifest.permission.ACCESS_FINE_LOCATION),
                    description = "Required by Android 8–12 for local Wi-Fi network state queries."
                )
            )
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            items.add(
                PermissionStatusItem(
                    title = "Bluetooth Connect",
                    permission = Manifest.permission.BLUETOOTH_CONNECT,
                    isGranted = hasPermission(context, Manifest.permission.BLUETOOTH_CONNECT),
                    description = "Reads paired earbuds, headphones, and smartwatch status."
                )
            )
        }

        items.add(
            PermissionStatusItem(
                title = "Camera (QR Scanner)",
                permission = Manifest.permission.CAMERA,
                isGranted = hasPermission(context, Manifest.permission.CAMERA),
                description = "Scans offline pairing QR codes via CameraX and ZXing."
            )
        )

        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
            items.add(
                PermissionStatusItem(
                    title = "Legacy Downloads Storage",
                    permission = Manifest.permission.WRITE_EXTERNAL_STORAGE,
                    isGranted = hasPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE),
                    description = "Saves received files into Downloads/MelanieEcosystem on Android 8–9."
                )
            )
        }

        return items
    }
}
