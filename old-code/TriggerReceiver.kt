package com.haven.assistant

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest

// Stage 3: Listens for charging and Wi-Fi changes while AssistantService is running,
// and fires any active tasks whose triggerType matches.
object TriggerMonitor {

    private var registered = false
    private var powerReceiver: BroadcastReceiver? = null
    private var wifiCallback: ConnectivityManager.NetworkCallback? = null

    fun start(context: Context) {
        if (registered) return
        val appCtx = context.applicationContext

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                when (intent.action) {
                    Intent.ACTION_POWER_CONNECTED -> fireTrigger(ctx, TaskStore.TRIGGER_CHARGING_ON)
                    Intent.ACTION_POWER_DISCONNECTED -> fireTrigger(ctx, TaskStore.TRIGGER_CHARGING_OFF)
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        }
        appCtx.registerReceiver(receiver, filter)
        powerReceiver = receiver

        try {
            val cm = appCtx.getSystemService(ConnectivityManager::class.java)
            val req = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .build()
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    fireTrigger(appCtx, TaskStore.TRIGGER_WIFI_ON)
                }

                override fun onLost(network: Network) {
                    fireTrigger(appCtx, TaskStore.TRIGGER_WIFI_OFF)
                }
            }
            cm.registerNetworkCallback(req, cb)
            wifiCallback = cb
        } catch (_: Exception) {
        }

        registered = true
    }

    fun stop(context: Context) {
        if (!registered) return
        val appCtx = context.applicationContext
        try {
            powerReceiver?.let { appCtx.unregisterReceiver(it) }
        } catch (_: Exception) {
        }
        try {
            val cm = appCtx.getSystemService(ConnectivityManager::class.java)
            wifiCallback?.let { cm.unregisterNetworkCallback(it) }
        } catch (_: Exception) {
        }
        powerReceiver = null
        wifiCallback = null
        registered = false
    }

    private fun fireTrigger(context: Context, triggerType: String) {
        if (!Prefs.isEnabled(context)) return
        val matches = TaskStore.all(context).filter { !it.done && it.triggerType == triggerType }
        for (task in matches) {
            val outcome = TaskReceiver.runTaskAction(context, task) ?: "triggered"
            CommandLog.add(context, "", "trigger:$triggerType", task.title, outcome)
        }
    }
}