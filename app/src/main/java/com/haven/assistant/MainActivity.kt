package com.haven.assistant

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.WindowInsets
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView

class MainActivity : Activity() {
    private lateinit var toggle: Switch
    private lateinit var status: TextView
    private lateinit var notifications: Button
    private lateinit var battery: Button
    private lateinit var listenerAccess: Button
    private lateinit var log: TextView
    private val handler = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val column = LinearLayout(this)
        column.orientation = LinearLayout.VERTICAL
        column.setPadding(48, 48, 48, 48)

        column.addView(text("Haven Assistant", 24f))

        toggle = Switch(this)
        toggle.text = "Assistant on"
        toggle.textSize = 18f
        toggle.setOnCheckedChangeListener { _, on -> setAssistant(on) }
        column.addView(toggle)
        status = text("", 14f)
        column.addView(status)

        column.addView(text("\nSetup", 18f))
        notifications = button(column) { askNotifications() }
        battery = button(column) { askBattery() }
        button(column) { openAppInfo() }.text = "3. Realme: open App info"
        column.addView(
            text("In App info, open Battery usage and allow background activity and auto launch. " +
                "Names differ between Realme versions.", 14f)
        )
        listenerAccess = button(column) { openNotificationAccessSettings() }

        column.addView(text("\nRecent log", 18f))
        log = text("", 12f)
        column.addView(log)

        val scroll = ScrollView(this)
        scroll.addView(column)
        // Android 15 draws apps behind the system bars, so keep content clear of them.
        scroll.setOnApplyWindowInsetsListener { v, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        setContentView(scroll)
    }

    override fun onResume() {
        super.onResume()
        if (Prefs.isEnabled(this) && !AssistantService.running) AssistantService.start(this)
        refresh()
        handler.postDelayed({ refresh() }, 500)
    }

    override fun onPause() {
        handler.removeCallbacksAndMessages(null)
        super.onPause()
    }

    override fun onRequestPermissionsResult(code: Int, names: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, names, results)
        // If Android no longer shows the prompt, send the user to the settings page instead.
        if (results.firstOrNull() == PackageManager.PERMISSION_DENIED &&
            !shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)
        ) openNotificationSettings()
        refresh()
    }

    private fun setAssistant(on: Boolean) {
        if (on == Prefs.isEnabled(this)) return
        Prefs.setEnabled(this, on)
        if (on) {
            AssistantService.start(this)
        } else {
            AssistantService.stop(this)
            CommandLog.add(this, "", "system", "switched off", "ok")
        }
        handler.postDelayed({ refresh() }, 500)
    }

    private fun refresh() {
        toggle.isChecked = Prefs.isEnabled(this)
        status.text = if (AssistantService.running) "Service is running" else "Service is stopped"
        val notify = Build.VERSION.SDK_INT < 33 ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        notifications.text = "1. Notifications: " + if (notify) "allowed" else "tap to allow"
        val exempt = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
        battery.text = "2. Battery limit: " + if (exempt) "removed" else "tap to remove"
        val listenerAllowed = HavenNotificationListener.isPermissionGranted(this)
        listenerAccess.text = "4. Message access: " + if (listenerAllowed) "allowed" else "tap to allow"
        log.text = CommandLog.recent(this, 20).joinToString("\n").ifEmpty { "Nothing yet" }
    }

    private fun askNotifications() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        } else {
            openNotificationSettings()
        }
    }

    private fun askBattery() {
        val exempt = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
        if (exempt) {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        } else {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, packageUri()))
        }
    }

    private fun openNotificationSettings() {
        startActivity(
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
        )
    }

    private fun openNotificationAccessSettings() {
        startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
    }

    private fun openAppInfo() {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri()))
    }

    private fun packageUri() = Uri.parse("package:$packageName")

    private fun text(value: String, size: Float) = TextView(this).apply {
        text = value
        textSize = size
    }

    private fun button(parent: LinearLayout, onClick: () -> Unit) = Button(this).apply {
        isAllCaps = false
        setOnClickListener { onClick() }
        parent.addView(this)
    }
}