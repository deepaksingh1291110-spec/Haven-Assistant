package com.haven.assistant.feature.tasks

import android.app.TimePickerDialog
import android.text.format.DateFormat
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.text.KeyboardOptions
import com.haven.assistant.core.util.TimeFormatter
import com.haven.assistant.tasks.data.Task
import com.haven.assistant.tasks.data.TaskStore
import com.haven.assistant.tasks.scheduler.TaskScheduler
import com.haven.assistant.ui.theme.HavenColors
import com.haven.assistant.ui.theme.SelectPill
import java.util.Calendar

private const val TITLE_LIMIT = 80

private val repeatChoices = listOf(
    "Once" to TaskStore.REPEAT_NONE,
    "Daily" to TaskStore.REPEAT_DAILY,
    "Weekly" to TaskStore.REPEAT_WEEKLY,
)

/**
 * Adds a task, or edits [existing]. [onSave] gets the finished task and [onDelete] is
 * only offered for an existing one. The caller closes the dialog.
 */
@Composable
fun TaskEditorDialog(
    existing: Task?,
    onDismiss: () -> Unit,
    onSave: (Task) -> Unit,
    onDelete: (Task) -> Unit,
) {
    val context = LocalContext.current
    var title by rememberSaveable { mutableStateOf(existing?.title.orEmpty()) }
    var hour by rememberSaveable {
        mutableStateOf(
            existing?.hour ?: ((Calendar.getInstance().get(Calendar.HOUR_OF_DAY) + 1) % 24),
        )
    }
    var minute by rememberSaveable { mutableStateOf(existing?.minute ?: 0) }
    var repeat by rememberSaveable { mutableStateOf(existing?.repeat ?: TaskStore.REPEAT_NONE) }
    // Kept as text such as "246", so it survives rotating the phone.
    var days by rememberSaveable {
        mutableStateOf(existing?.days?.joinToString("").orEmpty())
    }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }

    fun toast(message: String) {
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }

    fun save() {
        val name = title.trim()
        val chosen = days.map { it.digitToInt() }.sorted()
        when {
            name.isEmpty() -> toast("Please type what to remind you.")
            repeat == TaskStore.REPEAT_WEEKLY && chosen.isEmpty() -> toast("Pick at least one day.")
            else -> onSave(buildTask(existing, name, hour, minute, repeat, chosen))
        }
    }

    if (confirmDelete && existing != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete task?") },
            text = { Text("\"${existing.title}\" will be removed.") },
            confirmButton = {
                TextButton(onClick = { onDelete(existing) }) {
                    Text("Delete", color = HavenColors.Danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text("Cancel") }
            },
        )
        return
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (existing == null) "New task" else "Edit task") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedTextField(
                    value = title,
                    // A longer title made in chat stays, and can still be shortened.
                    onValueChange = {
                        if (it.length <= TITLE_LIMIT || it.length < title.length) title = it
                    },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("What should I remind you?") },
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Sentences,
                    ),
                )
                OutlinedButton(
                    onClick = {
                        TimePickerDialog(
                            context,
                            android.R.style.Theme_DeviceDefault_Dialog_Alert,
                            { _, pickedHour, pickedMinute ->
                                hour = pickedHour
                                minute = pickedMinute
                            },
                            hour,
                            minute,
                            DateFormat.is24HourFormat(context),
                        ).show()
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        TimeFormatter.clockText(context, hour, minute),
                        color = HavenColors.Title,
                        fontSize = 22.sp,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    repeatChoices.forEach { (label, value) ->
                        SelectPill(label, selected = repeat == value, onClick = { repeat = value })
                    }
                }
                if (repeat == TaskStore.REPEAT_WEEKLY) {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        TimeFormatter.dayNames.forEach { (day, label) ->
                            val digit = day.toString()
                            SelectPill(
                                text = label.take(2),
                                selected = digit in days,
                                onClick = {
                                    days = if (digit in days) {
                                        days.replace(digit, "")
                                    } else {
                                        days + digit
                                    }
                                },
                            )
                        }
                    }
                }
                Text(
                    when (repeat) {
                        TaskStore.REPEAT_DAILY -> "Rings every day at this time."
                        TaskStore.REPEAT_WEEKLY -> "Rings on the days you pick."
                        else -> "Rings once, the next time the clock shows this time."
                    },
                    color = HavenColors.Soft,
                    fontSize = 13.sp,
                )
                if (existing != null) {
                    TextButton(onClick = { confirmDelete = true }) {
                        Text("Delete task", color = HavenColors.Danger)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = ::save) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

// Saving always re-arms the task, because the user has just chosen its time.
private fun buildTask(
    existing: Task?,
    title: String,
    hour: Int,
    minute: Int,
    repeat: String,
    days: List<Int>,
): Task {
    val keepsOldTime = existing != null &&
        existing.repeat == TaskStore.REPEAT_NONE &&
        existing.hour == hour && existing.minute == minute &&
        existing.onceAtMillis > System.currentTimeMillis()
    val onceAt = when {
        repeat != TaskStore.REPEAT_NONE -> 0L
        keepsOldTime -> existing?.onceAtMillis ?: 0L
        else -> nextOccurrence(hour, minute)
    }
    // Copying keeps what this screen does not show, such as the task's command.
    val base = existing ?: Task(id = TaskStore.newId(), title = title, hour = hour, minute = minute)
    return base.copy(
        title = title,
        hour = hour,
        minute = minute,
        repeat = repeat,
        days = if (repeat == TaskStore.REPEAT_WEEKLY) days else emptyList(),
        onceAtMillis = onceAt,
        done = false,
        snoozeUntilMillis = 0L,
    )
}

// Uses the scheduler's daily rule, so "once" and "daily" always agree on the next time.
private fun nextOccurrence(hour: Int, minute: Int): Long {
    val probe = Task(
        id = "",
        title = "",
        hour = hour,
        minute = minute,
        repeat = TaskStore.REPEAT_DAILY,
    )
    return TaskScheduler.nextTriggerMillis(probe) ?: System.currentTimeMillis()
}
