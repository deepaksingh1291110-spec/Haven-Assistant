package com.haven.assistant.feature.settings

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.haven.assistant.accessibility.HavenAccessibilityService
import com.haven.assistant.core.permissions.PermissionUtils
import com.haven.assistant.messaging.HavenNotificationListener
import com.haven.assistant.ui.theme.HavenCard
import com.haven.assistant.ui.theme.HavenColors
import com.haven.assistant.ui.theme.HavenDivider
import com.haven.assistant.ui.theme.SelectPill
import com.haven.assistant.ui.theme.SwitchRow

private val vibrationChoices = listOf("Off" to 0, "3 s" to 3, "15 s" to 15, "1 min" to 60)

/**
 * Switches and Android access. The screen around it does the scrolling.
 *
 * [refreshKey] must change on every resume, so the access list is read again.
 */
@Composable
fun ToolsTab(
    state: SettingsState,
    refreshKey: Int,
    onOpenTasks: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SwitchesCard(state)
        AccessCard(refreshKey, onOpenTasks)
        AllowedAppsCard()
    }
}

@Composable
private fun SwitchesCard(state: SettingsState) {
    val context = LocalContext.current
    val askForMic = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        // Turned on only if Android said yes.
        state.setGlobalMic(granted)
        if (!granted) {
            toast(context, "Microphone access is needed. Allow it under App info.")
        }
    }

    HavenCard {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Title("Tools & permissions")
            SwitchRow(
                title = "Assistant service",
                description = "Global kill switch and background service.",
                checked = state.assistantEnabled,
                onCheckedChange = state::setAssistant,
            )
            HavenDivider()
            SwitchRow(
                title = "Global Mic (Jarvis mode)",
                description = "Double-clap trigger in background. Pauses when app is open.",
                checked = state.globalMicEnabled,
                onCheckedChange = { on ->
                    if (on && !PermissionUtils.hasMicrophone(context)) {
                        askForMic.launch(Manifest.permission.RECORD_AUDIO)
                    } else {
                        state.setGlobalMic(on)
                    }
                },
            )
            HavenDivider()
            SwitchRow(
                title = "Auto-reply incoming messages",
                description = "Your local model answers 1-on-1 WhatsApp, Telegram and " +
                    "Instagram messages by itself. Replies carry an AI label.",
                checked = state.autoReplyEnabled,
                onCheckedChange = state::setAutoReply,
            )
            OutlinedTextField(
                value = state.autoReplyWhitelist,
                onValueChange = { state.autoReplyWhitelist = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Allowed names, separated by commas") },
                placeholder = { Text("Example: prince, rakesh") },
            )
            Text(
                if (state.autoReplyWhitelist.isBlank()) {
                    "No names: everyone who messages you gets an automatic reply."
                } else {
                    "Press Save to apply changes to this list."
                },
                color = if (state.autoReplyWhitelist.isBlank()) {
                    HavenColors.WarningText
                } else {
                    HavenColors.Soft
                },
                fontSize = 12.5.sp,
            )
            HavenDivider()
            SwitchRow(
                title = "Android voice typing",
                description = "Use the phone's voice to text for the mic. Off uses Whisper.",
                checked = state.useSystemStt,
                onCheckedChange = state::setSystemStt,
            )
            HavenDivider()
            SwitchRow(
                title = "Speak replies to voice messages",
                description = "Mic messages get a spoken reply. Typed messages stay silent.",
                checked = state.speakReplies,
                onCheckedChange = state::setReadAloud,
            )
            HavenDivider()
            Text("Reminder vibration", color = HavenColors.Title, fontSize = 15.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                vibrationChoices.forEach { (label, seconds) ->
                    SelectPill(
                        text = label,
                        selected = state.vibrateSeconds == seconds,
                        onClick = { state.vibrateSeconds = seconds },
                    )
                }
            }
        }
    }
}

@Composable
private fun AccessCard(refreshKey: Int, onOpenTasks: () -> Unit) {
    val context = LocalContext.current
    // Read again whenever refreshKey changes.
    val access = refreshKey.let { Access.read(context) }

    val askForData = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { results ->
        // After repeated refusals Android shows no dialog, so open App info instead.
        val activity = context as? Activity
        val blocked = activity != null && results.any { (permission, granted) ->
            !granted && !activity.shouldShowRequestPermissionRationale(permission)
        }
        if (blocked) open(context, PermissionUtils.appDetailsIntent(context))
    }

    HavenCard {
        Column {
            Title("Access")
            AccessRow("Tasks & reminders", null, onOpenTasks)
            AccessRow("Message access (WhatsApp / Telegram / Instagram)", access.messages) {
                open(context, PermissionUtils.notificationListenerIntent())
            }
            AccessRow("Post notifications", access.notifications) {
                open(context, PermissionUtils.notificationSettingsIntent(context))
            }
            AccessRow("Battery optimization off", access.battery) {
                open(context, PermissionUtils.batteryIntent(context))
            }
            AccessRow("Brightness / rotation access", access.writeSettings) {
                open(context, PermissionUtils.writeSettingsIntent(context))
            }
            AccessRow("Do Not Disturb access", access.dnd) {
                open(context, PermissionUtils.dndAccessIntent())
            }
            val total = PermissionUtils.DATA_PERMISSIONS.size
            AccessRow(
                "Contacts, SMS, calendar, location: ${total - access.missing.size}/$total",
                access.missing.isEmpty(),
            ) {
                if (access.missing.isEmpty()) {
                    open(context, PermissionUtils.appDetailsIntent(context))
                } else {
                    askForData.launch(access.missing.toTypedArray())
                }
            }
            AccessRow("Screen control (Accessibility)", access.screen) {
                open(context, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
            AccessRow("App info (restricted settings)", null) {
                open(context, PermissionUtils.appDetailsIntent(context))
            }
        }
    }
}

/** What Android currently allows. */
private class Access(
    val messages: Boolean,
    val notifications: Boolean,
    val battery: Boolean,
    val writeSettings: Boolean,
    val dnd: Boolean,
    val screen: Boolean,
    val missing: List<String>,
) {
    companion object {
        fun read(context: Context) = Access(
            messages = PermissionUtils.hasNotificationListenerAccess(
                context,
                ComponentName(context, HavenNotificationListener::class.java),
            ),
            notifications = PermissionUtils.canPostNotifications(context),
            battery = PermissionUtils.isIgnoringBatteryLimit(context),
            writeSettings = PermissionUtils.canWriteSettings(context),
            dnd = PermissionUtils.hasDndAccess(context),
            screen = HavenAccessibilityService.instance != null,
            missing = PermissionUtils.missing(context, PermissionUtils.DATA_PERMISSIONS),
        )
    }
}

@Composable
private fun Title(text: String) {
    Text(text, color = HavenColors.Title, fontSize = 17.sp, fontWeight = FontWeight.Bold)
}

/** A tappable line. Green with a tick when [granted]; null means there is nothing to grant. */
@Composable
private fun AccessRow(label: String, granted: Boolean?, onClick: () -> Unit) {
    Text(
        if (granted == true) "✓  $label" else label,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
        color = if (granted == true) HavenColors.Green else HavenColors.Title,
        fontSize = 14.5.sp,
    )
}

// Some phones lack one of these system screens.
private fun open(context: Context, intent: Intent) {
    try {
        context.startActivity(intent)
    } catch (e: Exception) {
        toast(context, "This phone does not offer that screen. Use App info.")
    }
}

private fun toast(context: Context, message: String) {
    Toast.makeText(context, message, Toast.LENGTH_LONG).show()
}
