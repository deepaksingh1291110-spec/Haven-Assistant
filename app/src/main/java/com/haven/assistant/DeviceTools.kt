package com.haven.assistant

import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Environment
import android.os.StatFs
import android.provider.AlarmClock
import android.provider.Settings
import java.util.Locale
import kotlin.math.roundToInt

// Phase 3 & Phase 5: Hardware status, system panels, intents, and device controls.
object DeviceTools {

    fun setFlashlight(context: Context, on: Boolean): Pair<Boolean, String> {
        return try {
            val cm = context.getSystemService(CameraManager::class.java)
            val cameraId = cm.cameraIdList.firstOrNull { id ->
                val chars = cm.getCameraCharacteristics(id)
                val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                val isBack = chars.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
                hasFlash && isBack
            } ?: cm.cameraIdList.firstOrNull { id ->
                cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }

            if (cameraId == null) {
                false to "No flashlight hardware found on this device."
            } else {
                cm.setTorchMode(cameraId, on)
                true to if (on) "Flashlight turned on." else "Flashlight turned off."
            }
        } catch (e: Exception) {
            false to "Could not toggle flashlight: ${e.message ?: "unknown error"}"
        }
    }

    fun getStatusSummary(context: Context): String {
        val wifiMgr = context.applicationContext.getSystemService(WifiManager::class.java)
        val wifiOn = try {
            wifiMgr?.isWifiEnabled == true
        } catch (_: Exception) {
            false
        }

        val btState = try {
            val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
            if (adapter?.isEnabled == true) "on" else "off"
        } catch (_: SecurityException) {
            "unknown"
        } catch (_: Exception) {
            "unknown"
        }

        val airplaneOn = Settings.Global.getInt(
            context.contentResolver,
            Settings.Global.AIRPLANE_MODE_ON,
            0
        ) != 0

        val connMgr = context.getSystemService(ConnectivityManager::class.java)
        val network = connMgr?.activeNetwork
        val caps = if (network != null) connMgr.getNetworkCapabilities(network) else null
        val hasInternet = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true

        val transport = when {
            caps == null -> "offline"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "mobile data"
            else -> "other"
        }

        val speedMbps = if (caps != null && caps.linkDownstreamBandwidthKbps > 0) {
            caps.linkDownstreamBandwidthKbps / 1000
        } else {
            0
        }

        val internetText = when {
            !hasInternet -> "internet is offline"
            speedMbps > 0 -> "internet is connected via $transport (~$speedMbps Mbps link)"
            else -> "internet is connected via $transport"
        }

        val airplaneText = if (airplaneOn) ", airplane mode is on" else ""
        return "Wi-Fi is ${if (wifiOn) "on" else "off"}, Bluetooth is $btState$airplaneText, and $internetText."
    }

    fun openPanel(context: Context, target: String): Pair<Boolean, String> {
        return try {
            val intent = when (target) {
                "wifi" -> Intent(Settings.Panel.ACTION_WIFI)
                "bluetooth" -> Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
                else -> Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY)
            }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

            context.startActivity(intent)
            true to "Opened ${target.replaceFirstChar { it.uppercase() }} settings panel."
        } catch (e: Exception) {
            false to "Could not open $target settings: ${e.message ?: "error"}"
        }
    }

    fun setVolume(context: Context, mode: String, percent: Int): Pair<Boolean, String> {
        return try {
            val audio = context.getSystemService(AudioManager::class.java)
            val stream = AudioManager.STREAM_MUSIC
            when (mode) {
                "mute" -> {
                    audio.adjustStreamVolume(stream, AudioManager.ADJUST_MUTE, AudioManager.FLAG_SHOW_UI)
                    true to "Media volume muted."
                }
                "up" -> {
                    audio.adjustStreamVolume(stream, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                    true to "Media volume turned up."
                }
                "down" -> {
                    audio.adjustStreamVolume(stream, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                    true to "Media volume turned down."
                }
                else -> {
                    val max = audio.getStreamMaxVolume(stream)
                    val target = (percent.coerceIn(0, 100) * max / 100f).roundToInt()
                    audio.setStreamVolume(stream, target, AudioManager.FLAG_SHOW_UI)
                    true to "Media volume set to ${percent.coerceIn(0, 100)}%."
                }
            }
        } catch (e: Exception) {
            false to "Could not change volume: ${e.message ?: "error"}"
        }
    }

    fun setTimer(context: Context, seconds: Int): Pair<Boolean, String> {
        if (seconds <= 0) return false to "Please specify a valid timer duration."
        return try {
            val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
                putExtra(AlarmClock.EXTRA_LENGTH, seconds)
                putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            val label = if (seconds >= 60 && seconds % 60 == 0) "${seconds / 60} min" else "$seconds sec"
            true to "Opening timer for $label."
        } catch (e: Exception) {
            false to "No clock app available to set timer."
        }
    }

    fun openApp(context: Context, appQuery: String): Pair<Boolean, String> {
        val query = appQuery.trim().lowercase(Locale.ROOT)
        if (query.isEmpty()) return false to "Which app should I open?"

        val pm = context.packageManager
        val mainIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(mainIntent, PackageManager.MATCH_ALL)

        val candidates = apps.map { info ->
            val label = info.loadLabel(pm).toString()
            label to info.activityInfo.packageName
        }

        val match = candidates.firstOrNull { (label, _) -> label.equals(query, ignoreCase = true) }
            ?: candidates.firstOrNull { (label, _) -> label.lowercase(Locale.ROOT).startsWith(query) }
            ?: candidates.firstOrNull { (label, _) -> label.lowercase(Locale.ROOT).contains(query) }

        if (match == null) {
            return false to "Could not find an installed app matching \"$appQuery\"."
        }

        val launch = pm.getLaunchIntentForPackage(match.second)
            ?: return false to "Found ${match.first}, but it cannot be launched directly."
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(launch)
        return true to "Opening ${match.first}."
    }

    fun getBatteryAndStorage(context: Context): String {
        val bm = context.getSystemService(BatteryManager::class.java)
        val level = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val charging = if (bm.isCharging) "charging" else "not charging"

        val stat = StatFs(Environment.getDataDirectory().path)
        val freeGb = stat.availableBytes / 1_000_000_000.0
        val totalGb = stat.totalBytes / 1_000_000_000.0

        return String.format(
            Locale.US,
            "Battery is at %d%% (%s). Internal storage has %.1f GB free out of %.1f GB.",
            level, charging, freeGb, totalGb
        )
    }
}