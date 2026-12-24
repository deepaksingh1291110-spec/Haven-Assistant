package com.haven.assistant.feature.models

import android.content.Context
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.haven.assistant.ai.models.ModelFileInfo
import com.haven.assistant.ai.models.ModelRepository
import com.haven.assistant.ai.models.ModelResult
import com.haven.assistant.core.util.SizeFormatter
import com.haven.assistant.ui.components.HavenGlyph
import com.haven.assistant.ui.components.HavenIconButton
import com.haven.assistant.ui.theme.HavenCard
import com.haven.assistant.ui.theme.HavenColors
import com.haven.assistant.ui.theme.HavenTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch

/** Add, choose, rename and delete the model files. */
class ModelManagementActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            HavenTheme {
                ModelScreen(onBack = ::finish)
            }
        }
    }
}

/**
 * Lives longer than the screen, so leaving or rotating does not cancel a large copy.
 * Android can still end it if it closes the whole app.
 */
private object ModelImport {
    private val scope: CoroutineScope = MainScope()
    var running by mutableStateOf(false)
        private set

    /** Goes up when a copy ends, so an open screen reads the list again. */
    var finished by mutableStateOf(0)
        private set

    fun start(context: Context, uri: android.net.Uri) {
        if (running) return
        running = true
        val app = context.applicationContext
        scope.launch(Dispatchers.Main) {
            try {
                val result = ModelRepository(app).import(uri)
                val message = when (result) {
                    is ModelResult.Success -> "Added ${result.name}"
                    is ModelResult.Failure -> result.message
                }
                Toast.makeText(app, message, Toast.LENGTH_LONG).show()
            } finally {
                running = false
                finished++
            }
        }
    }
}

@Composable
private fun ModelScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val repository = remember { ModelRepository(context) }
    var models by remember { mutableStateOf(emptyList<ModelFileInfo>()) }
    var freeBytes by remember { mutableStateOf(0L) }
    var renaming by remember { mutableStateOf<ModelFileInfo?>(null) }
    var deleting by remember { mutableStateOf<ModelFileInfo?>(null) }

    fun reload() {
        models = repository.list()
        freeBytes = repository.freeBytes()
    }

    fun report(result: ModelResult, success: (String) -> String) {
        val message = when (result) {
            is ModelResult.Success -> success(result.name)
            is ModelResult.Failure -> result.message
        }
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        reload()
    }

    LaunchedEffect(ModelImport.finished) { reload() }

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) ModelImport.start(context, uri)
    }

    Column(Modifier.fillMaxSize().background(HavenColors.Background).safeDrawingPadding()) {
        Row(
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HavenIconButton(HavenGlyph.Back, "Back", onClick = onBack)
            Text(
                "Model management",
                modifier = Modifier.padding(start = 4.dp),
                color = HavenColors.Title,
                fontSize = 20.sp,
                fontWeight = FontWeight.Medium,
            )
        }
        LazyColumn(
            modifier = Modifier.weight(1f).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                IntroCard(
                    freeBytes = freeBytes,
                    importing = ModelImport.running,
                    onAdd = { picker.launch(arrayOf("*/*")) },
                )
            }
            if (models.isEmpty()) {
                item {
                    Text(
                        "No .gguf, .litertlm, or .bin models added yet.",
                        color = HavenColors.Soft,
                    )
                }
            }
            items(models, key = { it.fileName }) { model ->
                ModelCard(
                    model = model,
                    onMainChat = {
                        report(repository.setMainChat(model)) { "Set as Main Chat: $it" }
                    },
                    onMainStt = {
                        report(repository.setMainStt(model)) { "Set as Main STT: $it" }
                    },
                    onRename = { renaming = model },
                    onDelete = { deleting = model },
                )
            }
        }
    }

    renaming?.let { model ->
        RenameDialog(
            model = model,
            onDismiss = { renaming = null },
            onSave = { name ->
                renaming = null
                report(repository.rename(model, name)) { "Renamed to $it" }
            },
        )
    }

    deleting?.let { model ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete ${model.displayName}?") },
            text = { Text("This removes the app's copy. You cannot undo it.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        deleting = null
                        report(repository.delete(model)) { "Deleted $it" }
                    },
                ) {
                    Text("Delete", color = HavenColors.Danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleting = null }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun IntroCard(freeBytes: Long, importing: Boolean, onAdd: () -> Unit) {
    HavenCard {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                "Your models",
                color = HavenColors.Title,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                "Adding a model copies it into the app, so it uses extra space until you " +
                    "delete the original file. Choose which model runs from a card's ⋮ menu.",
                color = HavenColors.Soft,
                fontSize = 13.sp,
            )
            Text(
                "Free space on the phone: ${SizeFormatter.format(freeBytes)}",
                color = HavenColors.Soft,
                fontSize = 13.sp,
            )
            Button(
                onClick = onAdd,
                enabled = !importing,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = HavenColors.Green,
                    contentColor = HavenColors.Background,
                ),
            ) {
                Text(if (importing) "Copying model..." else "+   Add model")
            }
            if (importing) {
                LinearProgressIndicator(Modifier.fillMaxWidth(), color = HavenColors.Green)
            }
        }
    }
}

@Composable
private fun ModelCard(
    model: ModelFileInfo,
    onMainChat: () -> Unit,
    onMainStt: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }

    fun choose(action: () -> Unit) {
        menuOpen = false
        action()
    }

    HavenCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    model.displayName,
                    color = HavenColors.Title,
                    fontSize = 15.5.sp,
                    fontWeight = FontWeight.Medium,
                )
                Text(model.details, color = HavenColors.Soft, fontSize = 13.sp)
                val use = listOfNotNull(
                    "Main Chat".takeIf { model.isMainChat },
                    "Main STT".takeIf { model.isMainStt },
                )
                Text(
                    if (use.isEmpty()) "Not in use" else use.joinToString(" • "),
                    color = if (use.isEmpty()) HavenColors.Soft else HavenColors.Green,
                    fontSize = 13.sp,
                )
            }
            Box {
                HavenIconButton(
                    HavenGlyph.MoreVertical,
                    "Model options",
                    onClick = { menuOpen = true },
                )
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    if (model.format.canChat && !model.isMainChat) {
                        DropdownMenuItem(
                            text = { Text("Set as Main Chat model") },
                            onClick = { choose(onMainChat) },
                        )
                    }
                    if (model.format.canTranscribe && !model.isMainStt) {
                        DropdownMenuItem(
                            text = { Text("Set as Main Voice-to-Text (STT)") },
                            onClick = { choose(onMainStt) },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("Rename model") },
                        onClick = { choose(onRename) },
                    )
                    DropdownMenuItem(
                        text = { Text("Delete model", color = HavenColors.Danger) },
                        onClick = { choose(onDelete) },
                    )
                }
            }
        }
    }
}

@Composable
private fun RenameDialog(model: ModelFileInfo, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var name by remember(model) { mutableStateOf(model.displayName) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Rename model") },
        text = {
            OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true)
        },
        confirmButton = { TextButton(onClick = { onSave(name) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
