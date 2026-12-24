package com.haven.assistant.feature.settings

import android.app.Application
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.AndroidViewModel
import com.haven.assistant.core.config.AppConstants
import com.haven.assistant.feature.models.ModelManagementActivity
import com.haven.assistant.feature.tasks.TasksActivity
import com.haven.assistant.ui.components.HavenGlyph
import com.haven.assistant.ui.components.HavenIconButton
import com.haven.assistant.ui.theme.HavenCard
import com.haven.assistant.ui.theme.HavenColors
import com.haven.assistant.ui.theme.HavenTheme
import com.haven.assistant.ui.theme.SelectPill

private val tabNames = listOf("Compute", "Tools", "Prompts")

/** Keeps unsaved edits when the screen rotates. */
class SettingsViewModel(application: Application) : AndroidViewModel(application) {
    val state = SettingsState(application)
}

/** The settings screen: model card and three tabs. */
class SettingsActivity : ComponentActivity() {

    private val model: SettingsViewModel by viewModels()
    private var resumeCount by mutableStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val firstTab = intent.getIntExtra(AppConstants.Extras.SETTINGS_TAB, 0)
            .coerceIn(0, tabNames.lastIndex)
        setContent {
            HavenTheme {
                SettingsScreen(model.state, firstTab, resumeCount, onBack = ::finish)
            }
        }
    }

    // Permissions and models may have changed while another screen was open.
    override fun onResume() {
        super.onResume()
        model.state.refresh()
        resumeCount++
    }
}

@Composable
private fun SettingsScreen(
    state: SettingsState,
    firstTab: Int,
    resumeCount: Int,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    var tab by rememberSaveable { mutableStateOf(firstTab) }

    Column(Modifier.fillMaxSize().background(HavenColors.Background).safeDrawingPadding()) {
        TopRow(
            onBack = onBack,
            onSave = {
                state.saveAndReload()
                Toast.makeText(context, "Saved", Toast.LENGTH_SHORT).show()
            },
        )
        // Each tab keeps its own scroll position.
        key(tab) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ModelCard(state) {
                    context.startActivity(Intent(context, ModelManagementActivity::class.java))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    tabNames.forEachIndexed { index, name ->
                        SelectPill(name, selected = tab == index, onClick = { tab = index })
                    }
                }
                when (tab) {
                    0 -> ComputeTab(state)
                    1 -> ToolsTab(
                        state = state,
                        refreshKey = resumeCount,
                        onOpenTasks = {
                            context.startActivity(Intent(context, TasksActivity::class.java))
                        },
                    )
                    else -> PromptsTab(state)
                }
            }
        }
    }
}

@Composable
private fun TopRow(onBack: () -> Unit, onSave: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HavenIconButton(HavenGlyph.Back, "Back", onClick = onBack)
        Text(
            "Settings",
            modifier = Modifier.weight(1f).padding(start = 4.dp),
            color = HavenColors.Title,
            fontSize = 20.sp,
            fontWeight = FontWeight.Medium,
        )
        Button(
            onClick = onSave,
            colors = ButtonDefaults.buttonColors(
                containerColor = HavenColors.Green,
                contentColor = HavenColors.Background,
            ),
        ) {
            Text("↻  Save & Reload")
        }
    }
}

@Composable
private fun ModelCard(state: SettingsState, onManage: () -> Unit) {
    HavenCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    "Main model",
                    color = HavenColors.Title,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                )
                ModelLine("Chat", state.mainModel)
                ModelLine("Speech", state.mainSttModel)
            }
            TextButton(onClick = onManage) { Text("Manage", color = HavenColors.Green) }
        }
        Text(
            "Unsaved edits are lost when you leave Settings.",
            modifier = Modifier.padding(top = 8.dp),
            color = HavenColors.Soft,
            fontSize = 12.sp,
        )
    }
}

@Composable
private fun ModelLine(label: String, fileName: String) {
    val name = if (fileName.isEmpty()) "None" else fileName.substringBeforeLast('.')
    Text(
        "$label: $name",
        color = HavenColors.Soft,
        fontSize = 13.5.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}
