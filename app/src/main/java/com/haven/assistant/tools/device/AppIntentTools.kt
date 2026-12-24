package com.haven.assistant.tools.device

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.Settings
import java.util.Locale

/** Opens apps and system screens, and uses the clipboard. Each returns success and a message. */
object AppIntentTools {

    private const val MAX_TIMER_SECONDS = 86_400

    fun openPanel(context: Context, target: String): Pair<Boolean, String> {
        val (action, name) = when (target.trim().lowercase(Locale.ROOT)) {
            "wifi", "wi-fi" -> Settings.Panel.ACTION_WIFI to "Wi-Fi"
            "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS to "Bluetooth"
            else -> Settings.Panel.ACTION_INTERNET_CONNECTIVITY to "Internet"
        }
        return if (start(context, Intent(action))) {
            true to "Opened $name settings."
        } else {
            false to "Could not open $name settings."
        }
    }

    fun setTimer(context: Context, seconds: Int): Pair<Boolean, String> {
        if (seconds !in 1..MAX_TIMER_SECONDS) {
            return false to "A timer can be from 1 second to 24 hours."
        }
        val intent = Intent(AlarmClock.ACTION_SET_TIMER)
            .putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, false)
        if (!start(context, intent)) return false to "No clock app available to set timer."

        val length = if (seconds % 60 == 0) "${seconds / 60} min" else "$seconds sec"
        return true to "Opening timer for $length."
    }

    fun setAlarm(context: Context, hour: Int, minute: Int, label: String = ""): Pair<Boolean, String> {
        if (hour !in 0..23 || minute !in 0..59) return false to "That is not a valid alarm time."

        val name = label.trim()
        val intent = Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, hour)
            .putExtra(AlarmClock.EXTRA_MINUTES, minute)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, false)
        if (name.isNotEmpty()) intent.putExtra(AlarmClock.EXTRA_MESSAGE, name)
        if (!start(context, intent)) return false to "No clock app available to set an alarm."

        val time = String.format(Locale.US, "%02d:%02d", hour, minute)
        val suffix = if (name.isEmpty()) "" else " ($name)"
        return true to "Opening alarm for $time$suffix."
    }

    fun openApp(context: Context, appQuery: String): Pair<Boolean, String> {
        val query = appQuery.trim()
            .lowercase(Locale.ROOT)
            .removePrefix("the ")
            .removeSuffix(" app")
            .trim()
        if (query.isEmpty()) return false to "Which app should I open?"

        val packages = context.packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = packages.queryIntentActivities(launcher, PackageManager.MATCH_ALL)
            .map { it.loadLabel(packages).toString() to it.activityInfo.packageName }
            // Shortest first, so "maps" prefers "Maps" over "Maps Go Navigation".
            .sortedBy { it.first.length }

        fun find(matches: (String) -> Boolean) =
            apps.firstOrNull { matches(it.first.lowercase(Locale.ROOT)) }

        val (label, packageName) = find { it == query }
            ?: find { it.startsWith(query) }
            ?: find { it.contains(query) }
            ?: return false to "Could not find an installed app matching \"$appQuery\"."

        val launch = packages.getLaunchIntentForPackage(packageName)
        if (launch == null || !start(context, launch)) {
            return false to "Found $label, but it cannot be opened."
        }
        return true to "Opening $label."
    }

    fun getClipboard(context: Context): Pair<Boolean, String> =
        try {
            val clip = context.getSystemService(ClipboardManager::class.java)?.primaryClip
            val text = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()
            if (text.isNullOrBlank()) {
                true to "Clipboard is empty (Android only lets apps read it while open on screen)."
            } else {
                true to "Clipboard text:\n$text"
            }
        } catch (e: Exception) {
            false to "Could not read clipboard: ${e.message ?: "unknown error"}"
        }

    fun copyToClipboard(context: Context, text: String): Pair<Boolean, String> {
        if (text.isBlank()) return false to "Nothing to copy."
        return try {
            context.getSystemService(ClipboardManager::class.java)
                .setPrimaryClip(ClipData.newPlainText("Haven Assistant", text))
            true to "Copied to clipboard."
        } catch (e: Exception) {
            false to "Could not copy to clipboard: ${e.message ?: "unknown error"}"
        }
    }

    fun openCamera(context: Context): Pair<Boolean, String> =
        if (start(context, Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA))) {
            true to "Opening camera."
        } else {
            openApp(context, "camera")
        }

    fun openAudioRecorder(context: Context): Pair<Boolean, String> {
        if (start(context, Intent(MediaStore.Audio.Media.RECORD_SOUND_ACTION))) {
            return true to "Opening audio recorder."
        }
        val fallback = openApp(context, "recorder")
        return if (fallback.first) fallback else false to "No audio recorder app found."
    }

    fun openMaps(context: Context, query: String): Pair<Boolean, String> {
        val place = query.trim()
        val address = if (place.isEmpty()) "geo:0,0" else "geo:0,0?q=${Uri.encode(place)}"
        if (!start(context, view(address))) return false to "No maps app available."
        return true to if (place.isEmpty()) "Opening maps." else "Searching maps for \"$place\"."
    }

    fun openWebSearch(context: Context, query: String): Pair<Boolean, String> {
        val words = query.trim()
        if (words.isEmpty()) return false to "What should I search for?"
        val address = "https://www.google.com/search?q=${Uri.encode(words)}"
        if (!start(context, view(address))) return false to "Could not open a browser for search."
        return true to "Opening web search for \"$words\"."
    }

    private fun view(address: String) = Intent(Intent.ACTION_VIEW, Uri.parse(address))

    private fun start(context: Context, intent: Intent): Boolean =
        try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (_: Exception) {
            false
        }
}
