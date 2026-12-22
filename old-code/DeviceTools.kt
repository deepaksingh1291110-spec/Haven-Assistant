package com.haven.assistant

import android.Manifest
import android.app.NotificationManager
import android.bluetooth.BluetoothManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.location.Location
import android.location.LocationManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Environment
import android.os.StatFs
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.CallLog
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Settings
import android.provider.Telephony
import android.telephony.SmsManager
import android.view.KeyEvent
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

// Phase 3 & Phase 5: Hardware status, system panels, intents, device controls, and personal data tools.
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

    fun setAlarm(context: Context, hour: Int, minute: Int, label: String = ""): Pair<Boolean, String> {
        val h = hour.coerceIn(0, 23)
        val m = minute.coerceIn(0, 59)
        return try {
            val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
                putExtra(AlarmClock.EXTRA_HOUR, h)
                putExtra(AlarmClock.EXTRA_MINUTES, m)
                if (label.isNotBlank()) putExtra(AlarmClock.EXTRA_MESSAGE, label.trim())
                putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            val timeStr = String.format(Locale.US, "%02d:%02d", h, m)
            val labelPart = if (label.isNotBlank()) " ($label)" else ""
            true to "Opening alarm for $timeStr$labelPart."
        } catch (_: Exception) {
            false to "No clock app available to set an alarm."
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

    // --- Stage 2A: Media, brightness, DND, rotation, clipboard, camera, recorder, maps, search, location ---

    fun mediaControl(context: Context, command: String): Pair<Boolean, String> {
        val keyCode = when (command.lowercase(Locale.ROOT).trim()) {
            "play" -> KeyEvent.KEYCODE_MEDIA_PLAY
            "pause", "stop" -> KeyEvent.KEYCODE_MEDIA_PAUSE
            "toggle", "play_pause" -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
            "next", "skip" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "previous", "prev", "back" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            else -> return false to "Unknown media command: $command"
        }
        return try {
            val audio = context.getSystemService(AudioManager::class.java)
            audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
            audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
            true to "Media command sent: $command."
        } catch (e: Exception) {
            false to "Could not control media: ${e.message ?: "error"}"
        }
    }

    fun setBrightness(context: Context, percent: Int): Pair<Boolean, String> {
        if (!Settings.System.canWrite(context)) {
            openWriteSettings(context)
            return false to "Please allow \"Modify system settings\" for Haven Assistant, then try again."
        }
        return try {
            val p = percent.coerceIn(1, 100)
            val value = (p * 255 / 100f).roundToInt().coerceIn(1, 255)
            Settings.System.putInt(
                context.contentResolver,
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
            )
            Settings.System.putInt(
                context.contentResolver,
                Settings.System.SCREEN_BRIGHTNESS,
                value
            )
            true to "Screen brightness set to $p%."
        } catch (e: Exception) {
            false to "Could not change brightness: ${e.message ?: "error"}"
        }
    }

    fun setRotation(context: Context, autoRotate: Boolean): Pair<Boolean, String> {
        if (!Settings.System.canWrite(context)) {
            openWriteSettings(context)
            return false to "Please allow \"Modify system settings\" for Haven Assistant, then try again."
        }
        return try {
            Settings.System.putInt(
                context.contentResolver,
                Settings.System.ACCELEROMETER_ROTATION,
                if (autoRotate) 1 else 0
            )
            true to if (autoRotate) "Auto-rotate turned on." else "Auto-rotate turned off."
        } catch (e: Exception) {
            false to "Could not change rotation: ${e.message ?: "error"}"
        }
    }

    private fun openWriteSettings(context: Context) {
        try {
            val intent = Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS).apply {
                data = Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (_: Exception) {
        }
    }

    fun setDnd(context: Context, on: Boolean): Pair<Boolean, String> {
        val nm = context.getSystemService(NotificationManager::class.java)
        if (!nm.isNotificationPolicyAccessGranted) {
            try {
                val intent = Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
            } catch (_: Exception) {
            }
            return false to "Please allow Do Not Disturb access for Haven Assistant, then try again."
        }
        return try {
            nm.setInterruptionFilter(
                if (on) NotificationManager.INTERRUPTION_FILTER_PRIORITY
                else NotificationManager.INTERRUPTION_FILTER_ALL
            )
            true to if (on) "Do Not Disturb turned on." else "Do Not Disturb turned off."
        } catch (e: Exception) {
            false to "Could not change Do Not Disturb: ${e.message ?: "error"}"
        }
    }

    fun getClipboard(context: Context): Pair<Boolean, String> {
        return try {
            val cm = context.getSystemService(ClipboardManager::class.java)
            val clip = cm?.primaryClip
            val item = if (clip != null && clip.itemCount > 0) clip.getItemAt(0).text?.toString() else null
            if (item.isNullOrBlank()) {
                true to "Clipboard is empty (note: Android only lets apps read clipboard while open on screen)."
            } else {
                true to "Clipboard text:\n$item"
            }
        } catch (e: Exception) {
            false to "Could not read clipboard: ${e.message ?: "error"}"
        }
    }

    fun copyToClipboard(context: Context, text: String): Pair<Boolean, String> {
        if (text.isBlank()) return false to "Nothing to copy."
        return try {
            val cm = context.getSystemService(ClipboardManager::class.java)
            cm.setPrimaryClip(ClipData.newPlainText("Haven Assistant", text))
            true to "Copied to clipboard."
        } catch (e: Exception) {
            false to "Could not copy to clipboard: ${e.message ?: "error"}"
        }
    }

    fun openCamera(context: Context): Pair<Boolean, String> {
        return try {
            val intent = Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true to "Opening camera."
        } catch (_: Exception) {
            openApp(context, "camera")
        }
    }

    fun openAudioRecorder(context: Context): Pair<Boolean, String> {
        return try {
            val intent = Intent(MediaStore.Audio.Media.RECORD_SOUND_ACTION).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true to "Opening audio recorder."
        } catch (_: Exception) {
            val fallback = openApp(context, "recorder")
            if (fallback.first) fallback else false to "No audio recorder app found."
        }
    }

    fun openMaps(context: Context, query: String): Pair<Boolean, String> {
        val q = query.trim()
        return try {
            val uri = if (q.isEmpty()) {
                Uri.parse("geo:0,0")
            } else {
                Uri.parse("geo:0,0?q=${Uri.encode(q)}")
            }
            val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true to if (q.isEmpty()) "Opening maps." else "Searching maps for \"$q\"."
        } catch (_: Exception) {
            false to "No maps app available."
        }
    }

    fun openWebSearch(context: Context, query: String): Pair<Boolean, String> {
        val q = query.trim()
        if (q.isEmpty()) return false to "What should I search for?"
        return try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=${Uri.encode(q)}")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true to "Opening web search for \"$q\"."
        } catch (_: Exception) {
            false to "Could not open a browser for search."
        }
    }

    fun getLastLocation(context: Context): Pair<Boolean, String> {
        val hasFine = hasPermission(context, Manifest.permission.ACCESS_FINE_LOCATION)
        val hasCoarse = hasPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION)
        if (!hasFine && !hasCoarse) {
            return false to "Location permission is not granted yet. Enable it in Settings → Tools."
        }
        return try {
            val lm = context.getSystemService(LocationManager::class.java)
            val providers = listOfNotNull(
                if (hasFine) LocationManager.GPS_PROVIDER else null,
                LocationManager.NETWORK_PROVIDER,
                LocationManager.PASSIVE_PROVIDER
            )
            var best: Location? = null
            for (p in providers) {
                val loc = try {
                    lm.getLastKnownLocation(p)
                } catch (_: SecurityException) {
                    null
                }
                if (loc != null && (best == null || loc.time > best.time)) {
                    best = loc
                }
            }
            if (best == null) {
                false to "No saved location found yet. Turn on Location and open Maps once."
            } else {
                val lat = String.format(Locale.US, "%.5f", best.latitude)
                val lon = String.format(Locale.US, "%.5f", best.longitude)
                true to "Last known location: $lat, $lon\nhttps://maps.google.com/?q=$lat,$lon"
            }
        } catch (e: Exception) {
            false to "Could not read location: ${e.message ?: "error"}"
        }
    }

    // --- Stage 2B: Contacts, Call log, SMS (read = data only, send = confirmed), Calendar ---

    fun searchContacts(context: Context, query: String): Pair<Boolean, String> {
        if (!hasPermission(context, Manifest.permission.READ_CONTACTS)) {
            return false to "Contacts permission is not granted yet. Enable it in Settings → Tools."
        }
        val q = query.trim()
        val lines = mutableListOf<String>()
        return try {
            val selection = if (q.isNotEmpty()) "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?" else null
            val args = if (q.isNotEmpty()) arrayOf("%$q%") else null
            val cursor = context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                    ContactsContract.CommonDataKinds.Phone.NUMBER
                ),
                selection,
                args,
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC"
            )
            cursor?.use {
                val nameIdx = it.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val numIdx = it.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                while (it.moveToNext() && lines.size < 10) {
                    val name = it.getString(nameIdx).orEmpty()
                    val num = it.getString(numIdx).orEmpty()
                    val line = "$name: $num"
                    if (line !in lines) lines.add(line)
                }
            }
            if (lines.isEmpty()) {
                true to if (q.isEmpty()) "No contacts found." else "No contact found matching \"$q\"."
            } else {
                true to lines.joinToString("\n")
            }
        } catch (e: Exception) {
            false to "Could not read contacts: ${e.message ?: "error"}"
        }
    }

    fun getRecentCalls(context: Context, limit: Int = 5): Pair<Boolean, String> {
        if (!hasPermission(context, Manifest.permission.READ_CALL_LOG)) {
            return false to "Call log permission is not granted yet. Enable it in Settings → Tools."
        }
        val cap = limit.coerceIn(1, 15)
        val lines = mutableListOf<String>()
        val fmt = SimpleDateFormat("dd MMM HH:mm", Locale.US)
        return try {
            val cursor = context.contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                arrayOf(
                    CallLog.Calls.CACHED_NAME,
                    CallLog.Calls.NUMBER,
                    CallLog.Calls.TYPE,
                    CallLog.Calls.DATE
                ),
                null,
                null,
                "${CallLog.Calls.DATE} DESC"
            )
            cursor?.use {
                val nameIdx = it.getColumnIndex(CallLog.Calls.CACHED_NAME)
                val numIdx = it.getColumnIndex(CallLog.Calls.NUMBER)
                val typeIdx = it.getColumnIndex(CallLog.Calls.TYPE)
                val dateIdx = it.getColumnIndex(CallLog.Calls.DATE)
                while (it.moveToNext() && lines.size < cap) {
                    val who = it.getString(nameIdx)?.takeIf { s -> s.isNotBlank() } ?: it.getString(numIdx).orEmpty()
                    val kind = when (it.getInt(typeIdx)) {
                        CallLog.Calls.INCOMING_TYPE -> "Incoming"
                        CallLog.Calls.OUTGOING_TYPE -> "Outgoing"
                        CallLog.Calls.MISSED_TYPE -> "Missed"
                        CallLog.Calls.REJECTED_TYPE -> "Rejected"
                        else -> "Call"
                    }
                    val whenStr = fmt.format(Date(it.getLong(dateIdx)))
                    lines.add("• [$kind] $who ($whenStr)")
                }
            }
            if (lines.isEmpty()) true to "No recent calls found."
            else true to "Recent calls:\n" + lines.joinToString("\n")
        } catch (e: Exception) {
            false to "Could not read call log: ${e.message ?: "error"}"
        }
    }

    fun getRecentSms(context: Context, limit: Int = 5): Pair<Boolean, String> {
        if (!hasPermission(context, Manifest.permission.READ_SMS)) {
            return false to "SMS permission is not granted yet. Enable it in Settings → Tools."
        }
        val cap = limit.coerceIn(1, 10)
        val lines = mutableListOf<String>()
        val fmt = SimpleDateFormat("dd MMM HH:mm", Locale.US)
        return try {
            val cursor = context.contentResolver.query(
                Telephony.Sms.CONTENT_URI,
                arrayOf(
                    Telephony.Sms.ADDRESS,
                    Telephony.Sms.BODY,
                    Telephony.Sms.DATE
                ),
                null,
                null,
                "${Telephony.Sms.DATE} DESC"
            )
            cursor?.use {
                val addrIdx = it.getColumnIndex(Telephony.Sms.ADDRESS)
                val bodyIdx = it.getColumnIndex(Telephony.Sms.BODY)
                val dateIdx = it.getColumnIndex(Telephony.Sms.DATE)
                while (it.moveToNext() && lines.size < cap) {
                    val from = it.getString(addrIdx).orEmpty()
                    val body = it.getString(bodyIdx).orEmpty().replace('\n', ' ').take(140)
                    val whenStr = fmt.format(Date(it.getLong(dateIdx)))
                    lines.add("• From $from ($whenStr): $body")
                }
            }
            if (lines.isEmpty()) true to "No SMS messages found."
            else true to "Recent SMS (data only):\n" + lines.joinToString("\n")
        } catch (e: Exception) {
            false to "Could not read SMS: ${e.message ?: "error"}"
        }
    }

    // Call ONLY after explicit user confirmation in UI.
    fun sendSms(context: Context, number: String, text: String): Pair<Boolean, String> {
        if (!hasPermission(context, Manifest.permission.SEND_SMS)) {
            return false to "Send SMS permission is not granted yet. Enable it in Settings → Tools."
        }
        val cleanNum = number.trim()
        val cleanText = text.trim()
        if (cleanNum.isEmpty() || cleanText.isEmpty()) {
            return false to "Phone number and message text are both required."
        }
        return try {
            val smsManager = context.getSystemService(SmsManager::class.java)
            val parts = smsManager.divideMessage(cleanText)
            if (parts.size > 1) {
                smsManager.sendMultipartTextMessage(cleanNum, null, parts, null, null)
            } else {
                smsManager.sendTextMessage(cleanNum, null, cleanText, null, null)
            }
            true to "SMS sent to $cleanNum."
        } catch (e: Exception) {
            false to "Could not send SMS: ${e.message ?: "error"}"
        }
    }

    fun getUpcomingEvents(context: Context, limit: Int = 5): Pair<Boolean, String> {
        if (!hasPermission(context, Manifest.permission.READ_CALENDAR)) {
            return false to "Calendar permission is not granted yet. Enable it in Settings → Tools."
        }
        val cap = limit.coerceIn(1, 10)
        val now = System.currentTimeMillis()
        val fmt = SimpleDateFormat("dd MMM HH:mm", Locale.US)
        val lines = mutableListOf<String>()
        return try {
            val cursor = context.contentResolver.query(
                CalendarContract.Events.CONTENT_URI,
                arrayOf(
                    CalendarContract.Events.TITLE,
                    CalendarContract.Events.DTSTART
                ),
                "${CalendarContract.Events.DTSTART} >= ?",
                arrayOf(now.toString()),
                "${CalendarContract.Events.DTSTART} ASC"
            )
            cursor?.use {
                val titleIdx = it.getColumnIndex(CalendarContract.Events.TITLE)
                val startIdx = it.getColumnIndex(CalendarContract.Events.DTSTART)
                while (it.moveToNext() && lines.size < cap) {
                    val title = it.getString(titleIdx).orEmpty().ifBlank { "(No title)" }
                    val whenStr = fmt.format(Date(it.getLong(startIdx)))
                    lines.add("• $title — $whenStr")
                }
            }
            if (lines.isEmpty()) true to "No upcoming calendar events."
            else true to "Upcoming events:\n" + lines.joinToString("\n")
        } catch (e: Exception) {
            false to "Could not read calendar: ${e.message ?: "error"}"
        }
    }

    fun addCalendarEvent(
        context: Context,
        title: String,
        startMillis: Long,
        endMillis: Long = startMillis + 3_600_000L
    ): Pair<Boolean, String> {
        val cleanTitle = title.trim().ifBlank { "Event" }
        // Use the Calendar app insert intent so it works even without WRITE_CALENDAR permission.
        return try {
            val intent = Intent(Intent.ACTION_INSERT).apply {
                data = CalendarContract.Events.CONTENT_URI
                putExtra(CalendarContract.Events.TITLE, cleanTitle)
                putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, startMillis)
                putExtra(CalendarContract.EXTRA_EVENT_END_TIME, endMillis)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true to "Opening calendar to save \"$cleanTitle\"."
        } catch (_: Exception) {
            if (!hasPermission(context, Manifest.permission.WRITE_CALENDAR)) {
                return false to "No calendar app found, and calendar write permission is not granted."
            }
            try {
                val values = ContentValues().apply {
                    put(CalendarContract.Events.TITLE, cleanTitle)
                    put(CalendarContract.Events.DTSTART, startMillis)
                    put(CalendarContract.Events.DTEND, endMillis)
                    put(CalendarContract.Events.CALENDAR_ID, 1L)
                    put(CalendarContract.Events.EVENT_TIMEZONE, java.util.TimeZone.getDefault().id)
                }
                context.contentResolver.insert(CalendarContract.Events.CONTENT_URI, values)
                true to "Added calendar event \"$cleanTitle\"."
            } catch (e: Exception) {
                false to "Could not add calendar event: ${e.message ?: "error"}"
            }
        }
    }

    fun hasPermission(context: Context, permission: String): Boolean {
        return context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    }
}