package com.haven.assistant.tools.device

import android.Manifest
import android.bluetooth.BluetoothManager
import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Environment
import android.os.StatFs
import android.provider.Settings
import android.text.format.DateUtils
import com.haven.assistant.core.permissions.PermissionUtils
import java.util.Locale

/** Read-only information about the phone. */
object SystemInfoTools {

    fun getStatusSummary(context: Context): String {
        val wifiOn = try {
            context.applicationContext.getSystemService(WifiManager::class.java)?.isWifiEnabled == true
        } catch (_: Exception) {
            false
        }
        val bluetooth = try {
            val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
            if (adapter?.isEnabled == true) "on" else "off"
        } catch (_: Exception) {
            "unknown"
        }
        val airplaneOn =
            Settings.Global.getInt(context.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) != 0
        val airplane = if (airplaneOn) ", airplane mode is on" else ""

        return "Wi-Fi is ${if (wifiOn) "on" else "off"}, Bluetooth is $bluetooth$airplane, " +
            "and ${internetStatus(context)}."
    }

    fun getBatteryAndStorage(context: Context): String {
        val battery = context.getSystemService(BatteryManager::class.java)
        val level = battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val charging = if (battery.isCharging) "charging" else "not charging"
        val storage = StatFs(Environment.getDataDirectory().path)

        return String.format(
            Locale.US,
            "Battery is at %d%% (%s). Internal storage has %.1f GB free out of %.1f GB.",
            level,
            charging,
            storage.availableBytes / 1_000_000_000.0,
            storage.totalBytes / 1_000_000_000.0,
        )
    }

    fun getLastLocation(context: Context): Pair<Boolean, String> {
        val hasFine = PermissionUtils.isGranted(context, Manifest.permission.ACCESS_FINE_LOCATION)
        val hasCoarse = PermissionUtils.isGranted(context, Manifest.permission.ACCESS_COARSE_LOCATION)
        if (!hasFine && !hasCoarse) {
            return false to "Location permission is not granted yet. Enable it in Settings → Tools."
        }

        val manager = context.getSystemService(LocationManager::class.java)
        val providers = listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER,
        )
        var best: Location? = null
        for (provider in providers) {
            // A missing or forbidden provider must not stop the others.
            val location = try {
                manager.getLastKnownLocation(provider)
            } catch (_: Exception) {
                null
            } ?: continue
            val current = best
            if (current == null || location.time > current.time) best = location
        }

        val found = best
            ?: return false to "No saved location found yet. Turn on Location and open Maps once."
        val latitude = String.format(Locale.US, "%.5f", found.latitude)
        val longitude = String.format(Locale.US, "%.5f", found.longitude)
        val age = DateUtils.getRelativeTimeSpanString(
            found.time,
            System.currentTimeMillis(),
            DateUtils.MINUTE_IN_MILLIS,
        )
        return true to "Last known location ($age): $latitude, $longitude\n" +
            "https://maps.google.com/?q=$latitude,$longitude"
    }

    private fun internetStatus(context: Context): String {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        val capabilities = manager?.activeNetwork?.let { manager.getNetworkCapabilities(it) }
            ?: return "internet is offline"

        // VALIDATED means the internet really works, not just that a network is joined.
        if (!capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
            return "internet is offline"
        }
        val transport = when {
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "mobile data"
            else -> "other"
        }
        val speed = capabilities.linkDownstreamBandwidthKbps / 1000
        val speedText = if (speed > 0) " (~$speed Mbps link)" else ""
        return "internet is connected via $transport$speedText"
    }
}
