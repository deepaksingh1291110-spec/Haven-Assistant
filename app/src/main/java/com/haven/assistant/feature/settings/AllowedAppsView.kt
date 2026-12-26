package com.haven.assistant.feature.settings

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.haven.assistant.accessibility.ScreenSafety
import com.haven.assistant.core.config.AppSettings
import com.haven.assistant.ui.theme.HavenCard
import com.haven.assistant.ui.theme.HavenColors
import com.haven.assistant.ui.theme.SwitchRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val MAX_SHOWN = 25

private class InstalledApp(val name: String, val packageName: String)

/** Where the user picks the apps Haven may control. A tick is saved at once. */
@Composable
fun AllowedAppsCard(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val settings = remember { AppSettings(context) }
    var allowed by remember { mutableStateOf(settings.allowedScreenApps) }
    var expanded by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf("") }

    // The list is built only when opened, and away from the main thread.
    val apps by produceState<List<InstalledApp>?>(initialValue = null, expanded) {
        if (expanded && value == null) {
            value = withContext(Dispatchers.IO) { controllableApps(context) }
        }
    }

    HavenCard(modifier) {
        Column {
            Text(
                "Screen control apps (${allowed.size})",
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(vertical = 8.dp),
                color = HavenColors.Title,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                "Haven can control only the apps you tick. Payment apps and Settings " +
                    "are never listed.",
                color = HavenColors.Soft,
                fontSize = 12.5.sp,
            )
            if (!expanded) return@Column

            val list = apps
            if (list == null) {
                Text("Loading apps...", color = HavenColors.Soft, fontSize = 14.5.sp)
                return@Column
            }
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Search apps") },
                singleLine = true,
            )
            // Ticked apps come first.
            val found = list
                .filter { it.name.contains(search.trim(), ignoreCase = true) }
                .sortedByDescending { it.packageName in allowed }
            found.take(MAX_SHOWN).forEach { app ->
                SwitchRow(
                    title = app.name,
                    description = app.packageName,
                    checked = app.packageName in allowed,
                    onCheckedChange = { on ->
                        allowed = if (on) allowed + app.packageName else allowed - app.packageName
                        settings.allowedScreenApps = allowed
                    },
                )
            }
            if (found.size > MAX_SHOWN) {
                Text(
                    "${found.size - MAX_SHOWN} more. Search to find them.",
                    color = HavenColors.Soft,
                    fontSize = 12.5.sp,
                )
            }
        }
    }
}

private fun controllableApps(context: Context): List<InstalledApp> {
    val manager = context.packageManager
    val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    return manager.queryIntentActivities(main, 0)
        .distinctBy { it.activityInfo.packageName }
        .filter { ScreenSafety.neverReason(context, it.activityInfo.packageName) == null }
        .map { InstalledApp(it.loadLabel(manager).toString(), it.activityInfo.packageName) }
        .sortedBy { it.name.lowercase() }
}
