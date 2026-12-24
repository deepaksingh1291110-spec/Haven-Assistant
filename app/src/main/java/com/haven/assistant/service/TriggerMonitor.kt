package com.haven.assistant.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.haven.assistant.core.config.AssistantPrefs
import com.haven.assistant.core.logging.CommandLog
import com.haven.assistant.tasks.data.TaskStore
import com.haven.assistant.tasks.scheduler.TaskActionRunner

/** Runs matching tasks on charging and Wi-Fi changes, while [AssistantService] is running. */
object TriggerMonitor {

    private const val TAG = "Haven"

    private var powerReceiver: BroadcastReceiver? = null
    private var wifiCallback: ConnectivityManager.NetworkCallback? = null

    fun start(context: Context) {
        val app = context.applicationContext
        if (powerReceiver == null) watchPower(app)
        if (wifiCallback == null) watchWifi(app)
    }

    fun stop(context: Context) {
        val app = context.applicationContext
        try {
            powerReceiver?.let { app.unregisterReceiver(it) }
        } catch (e: Exception) {
            Log.w(TAG, "Could not stop the power trigger", e)
        }
        try {
            wifiCallback?.let {
                app.getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(it)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not stop the Wi-Fi trigger", e)
        }
        powerReceiver = null
        wifiCallback = null
    }

    private fun watchPower(app: Context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                when (intent.action) {
                    Intent.ACTION_POWER_CONNECTED -> fire(app, TaskStore.TRIGGER_CHARGING_ON)
                    Intent.ACTION_POWER_DISCONNECTED -> fire(app, TaskStore.TRIGGER_CHARGING_OFF)
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        }
        app.registerReceiver(receiver, filter)
        powerReceiver = receiver
    }

    @Suppress("DEPRECATION")
    private fun watchWifi(app: Context) {
        try {
            val manager = app.getSystemService(ConnectivityManager::class.java)
            val request = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .build()

            // Android reports networks that are already connected as new, so note them first.
            val connected = manager.allNetworks.filter { network ->
                val capabilities = manager.getNetworkCapabilities(network)
                capabilities != null &&
                    capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                    capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                    capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            }.toMutableSet()

            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    val wasOff = connected.isEmpty()
                    if (connected.add(network) && wasOff) fire(app, TaskStore.TRIGGER_WIFI_ON)
                }

                override fun onLost(network: Network) {
                    if (connected.remove(network) && connected.isEmpty()) {
                        fire(app, TaskStore.TRIGGER_WIFI_OFF)
                    }
                }
            }
            // Delivered on the main thread, the same as the power events.
            manager.registerNetworkCallback(request, callback, Handler(Looper.getMainLooper()))
            wifiCallback = callback
        } catch (e: Exception) {
            Log.w(TAG, "Could not watch Wi-Fi", e)
        }
    }

    private fun fire(context: Context, trigger: String) {
        if (!AssistantPrefs(context).isEnabled) return
        TaskStore.all(context)
            .filter { !it.done && it.triggerType == trigger }
            .forEach { task ->
                val outcome = TaskActionRunner.runAction(context, task) ?: "triggered"
                CommandLog.add(context, "", "trigger:$trigger", task.title, outcome)
            }
    }
}
