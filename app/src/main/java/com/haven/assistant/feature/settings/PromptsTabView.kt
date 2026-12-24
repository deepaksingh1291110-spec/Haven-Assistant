package com.haven.assistant.feature.settings

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.haven.assistant.ui.theme.HavenCard
import com.haven.assistant.ui.theme.HavenColors

// Suggested lengths. Longer text is allowed, so a pasted prompt is never cut.
private const val PROMPT_LENGTH = 2000
private const val STOP_LENGTH = 100

/** System prompt and stop sequence. The screen around it does the scrolling. */
@Composable
fun PromptsTab(state: SettingsState, modifier: Modifier = Modifier) {
    val context = LocalContext.current

    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        PromptCard(
            title = "System prompt",
            help = "Sent at the start of the context window.",
            value = state.systemPrompt,
            suggested = PROMPT_LENGTH,
            minLines = 6,
            capitalization = KeyboardCapitalization.Sentences,
            onChange = { state.systemPrompt = it },
        )
        PromptCard(
            title = "Stop sequence",
            help = "The answer ends when the model writes this text. Empty = none.",
            value = state.stopSequence,
            suggested = STOP_LENGTH,
            minLines = 1,
            // Must be typed exactly, so the keyboard does not capitalise it.
            capitalization = KeyboardCapitalization.None,
            onChange = { state.stopSequence = it },
        )
        TextButton(
            onClick = {
                state.restoreDefaultPrompts()
                Toast.makeText(context, "Defaults restored. Press Save.", Toast.LENGTH_SHORT)
                    .show()
            },
        ) {
            Text("Reset to default", color = HavenColors.Green)
        }
    }
}

@Composable
private fun PromptCard(
    title: String,
    help: String,
    value: String,
    suggested: Int,
    minLines: Int,
    capitalization: KeyboardCapitalization,
    onChange: (String) -> Unit,
) {
    val tooLong = value.length > suggested
    HavenCard {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, color = HavenColors.Title, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Text(help, color = HavenColors.Soft, fontSize = 12.5.sp)
            OutlinedTextField(
                value = value,
                onValueChange = onChange,
                modifier = Modifier.fillMaxWidth(),
                minLines = minLines,
                keyboardOptions = KeyboardOptions(capitalization = capitalization),
            )
            Text(
                if (tooLong) {
                    "${value.length} / $suggested, long text leaves less room for the chat"
                } else {
                    "${value.length} / $suggested"
                },
                color = if (tooLong) HavenColors.WarningText else HavenColors.Soft,
                fontSize = 13.sp,
            )
        }
    }
}
