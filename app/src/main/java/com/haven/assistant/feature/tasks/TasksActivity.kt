package com.haven.assistant.feature.tasks

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.haven.assistant.core.config.AssistantPrefs
import com.haven.assistant.core.logging.CommandLog
import com.haven.assistant.core.permissions.PermissionUtils
import com.haven.assistant.core.util.TimeFormatter
import com.haven.assistant.tasks.data.Task
import com.haven.assistant.tasks.data.TaskStore
import com.haven.assistant.tasks.scheduler.TaskActionRunner
import com.haven.assistant.tasks.scheduler.TaskScheduler
import com.haven.assistant.ui.components.HavenGlyph
import com.haven.assistant.ui.components.HavenIconButton
import com.haven.assistant.ui.theme.HavenColors
import com.haven.assistant.ui.theme.HavenTheme

/** View, add, edit and delete reminders. */
class TasksActivity : ComponentActivity() {

    // Goes up on every return to the screen, so the list and warnings are read again.
    private var resumeCount by mutableStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            HavenTheme {
                TasksScreen(resumeCount, onBack = ::finish)
            }
        }
    }

    // Tapping a reminder opens this screen, so it also silences one that is still buzzing.
    override fun onResume() {
        super.onResume()
        TaskActionRunner.stopVibration(this)
        resumeCount++
    }
}

private const val NEW_TASK = ""

private enum class TaskState { ACTIVE, MISSED, DONE }

private fun stateOf(task: Task, now: Long): TaskState = when {
    task.done -> TaskState.DONE
    TaskScheduler.nextTriggerMillis(task, now) != null -> TaskState.ACTIVE
    else -> TaskState.MISSED
}

@Composable
private fun TasksScreen(resumeCount: Int, onBack: () -> Unit) {
    val context = LocalContext.current
    var changes by remember { mutableStateOf(0) }
    // Null is closed, NEW_TASK is a new task, anything else is the id being edited.
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }

    val now = remember(resumeCount, changes) { System.currentTimeMillis() }
    val tasks = remember(resumeCount, changes) {
        TaskStore.all(context).sortedWith(
            compareBy<Task>(
                { stateOf(it, now).ordinal },
                { TaskScheduler.nextTriggerMillis(it, now) ?: it.createdAt },
            ),
        )
    }
    val warnings = remember(resumeCount, changes) {
        buildList {
            if (!AssistantPrefs(context).isEnabled) {
                add("The assistant is off, so reminders will not show. Turn it on in Settings, under Tools.")
            }
            if (!PermissionUtils.canPostNotifications(context)) {
                add("Notifications are off for Haven, so reminders cannot show.")
            }
            if (!PermissionUtils.canScheduleExactAlarms(context)) {
                add("Android only allows approximate alarms, so reminders may be late.")
            }
        }
    }

    fun toast(message: String) {
        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
    }

    fun save(task: Task) {
        if (!TaskStore.save(context, task)) {
            // The editor stays open, so nothing typed is lost.
            toast("The task could not be saved.")
            return
        }
        val exact = TaskScheduler.schedule(context, task)
        CommandLog.add(
            context, "", "user", "task saved: ${task.title}",
            if (exact) "ok" else "ok (approximate alarm)",
        )
        if (!exact) toast("Android allowed only an approximate alarm. Reminders may be a little late.")
        editingId = null
        changes++
    }

    fun delete(task: Task) {
        if (!TaskStore.delete(context, task.id)) {
            toast("The task could not be deleted.")
            return
        }
        TaskScheduler.cancel(context, task.id)
        CommandLog.add(context, "", "user", "task deleted: ${task.title}", "ok")
        editingId = null
        changes++
    }

    Column(Modifier.fillMaxSize().background(HavenColors.Background).safeDrawingPadding()) {
        Row(
            modifier = Modifier.padding(start = 4.dp, end = 16.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HavenIconButton(HavenGlyph.Back, "Back", onClick = onBack)
            Text(
                "Tasks",
                modifier = Modifier.weight(1f).padding(start = 4.dp),
                color = HavenColors.Title,
                fontSize = 20.sp,
                fontWeight = FontWeight.Medium,
            )
            Button(
                onClick = { editingId = NEW_TASK },
                colors = ButtonDefaults.buttonColors(
                    containerColor = HavenColors.Green,
                    contentColor = HavenColors.Background,
                ),
            ) {
                Text("+  Add task")
            }
        }
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (warnings.isNotEmpty()) {
                item { WarningBanner(warnings) }
            }
            if (tasks.isEmpty()) {
                item {
                    Text(
                        "No tasks yet.\n\nTap \"+ Add task\", or type in chat:\n" +
                            "\"remind me to drink water in 10 minutes\"",
                        modifier = Modifier.fillMaxWidth().padding(top = 28.dp),
                        color = HavenColors.Soft,
                        textAlign = TextAlign.Center,
                    )
                }
            }
            items(tasks, key = { it.id }) { task ->
                TaskCard(task, now, onClick = { editingId = task.id })
            }
        }
    }

    editingId?.let { id ->
        val existing = tasks.firstOrNull { it.id == id }
        // A task removed elsewhere must not reopen as a new one.
        if (id == NEW_TASK || existing != null) {
            TaskEditorDialog(
                existing = existing,
                onDismiss = { editingId = null },
                onSave = ::save,
                onDelete = ::delete,
            )
        }
    }
}

@Composable
private fun WarningBanner(warnings: List<String>) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = HavenColors.WarningFill,
        contentColor = HavenColors.WarningText,
        border = BorderStroke(1.dp, HavenColors.WarningBorder),
    ) {
        Text(
            warnings.joinToString("\n\n") { "\u26A0  $it" },
            modifier = Modifier.padding(12.dp),
            fontSize = 13.sp,
        )
    }
}

@Composable
private fun TaskCard(task: Task, now: Long, onClick: () -> Unit) {
    val context = LocalContext.current
    val state = stateOf(task, now)
    val next = TaskScheduler.nextTriggerMillis(task, now)
    val (status, statusColor) = when {
        state == TaskState.DONE -> "Done" to HavenColors.Soft
        state == TaskState.MISSED -> "Missed" to HavenColors.WarningText
        task.snoozeUntilMillis > now ->
            "Snoozed until ${TimeFormatter.formatWhen(context, task.snoozeUntilMillis, now)}" to
                HavenColors.Green
        else -> "Next: ${TimeFormatter.formatWhen(context, next ?: now, now)}" to HavenColors.Green
    }
    val clock = TimeFormatter.clockText(context, task.hour, task.minute)
    val repeats = when (task.repeat) {
        TaskStore.REPEAT_DAILY -> "Every day at $clock"
        TaskStore.REPEAT_WEEKLY -> {
            val days = TimeFormatter.dayNames.filterKeys { it in task.days }.values.joinToString(", ")
            "Every $days at $clock"
        }
        else -> "Once at $clock"
    }

    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().alpha(if (state == TaskState.DONE) 0.6f else 1f),
        shape = RoundedCornerShape(20.dp),
        color = HavenColors.Card,
        border = BorderStroke(1.dp, HavenColors.Border),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                task.title.ifBlank { "Reminder" },
                color = HavenColors.Title,
                fontSize = 17.sp,
                fontWeight = FontWeight.Medium,
            )
            Text(repeats, color = HavenColors.Soft, fontSize = 13.5.sp)
            Text(status, color = statusColor, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        }
    }
}
