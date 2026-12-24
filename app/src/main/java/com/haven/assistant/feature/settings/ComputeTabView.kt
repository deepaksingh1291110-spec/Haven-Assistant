package com.haven.assistant.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.haven.assistant.ui.theme.HavenCard
import com.haven.assistant.ui.theme.HavenColors
import com.haven.assistant.ui.theme.SelectPill
import com.haven.assistant.ui.theme.SwitchRow
import kotlin.math.roundToInt

// The largest the engine accepts is 8K.
private val contextChoices = listOf("2K" to 2048, "4K" to 4096, "8K" to 8192)

private const val REPLY_STEP = 32
private const val MAX_REPLY = 2048

/** Model and sampling settings. The screen around it does the scrolling. */
@Composable
fun ComputeTab(state: SettingsState, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ModelCard(state)
        SamplingCard(state)
    }
}

@Composable
private fun ModelCard(state: SettingsState) {
    Card("Model configuration") {
        ValueRow("Threads", "${state.threads}")
        Slider(
            value = state.threads.toFloat(),
            onValueChange = { state.threads = it.roundToInt() },
            valueRange = 1f..6f,
            steps = 4,
        )

        ValueRow("Context window", "${state.contextTokens} tokens")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            contextChoices.forEach { (label, tokens) ->
                SelectPill(
                    text = label,
                    selected = state.contextTokens == tokens,
                    onClick = { state.contextTokens = tokens },
                )
            }
        }
        if (state.contextTokens >= 8192) {
            RamWarning(state.contextTokens)
        }

        ValueRow("Reasoning", "")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SelectPill(
                text = "Thinking ON",
                selected = state.reasoningThinking,
                onClick = { state.reasoningThinking = true },
            )
            SelectPill(
                text = "Standard",
                selected = !state.reasoningThinking,
                onClick = { state.reasoningThinking = false },
            )
        }

        ValueRow("Max reply length", "${state.maxReplyLength} tok")
        Slider(
            value = state.maxReplyLength.toFloat(),
            onValueChange = {
                // Whole steps of 32 tokens.
                state.maxReplyLength = (it / REPLY_STEP).roundToInt() * REPLY_STEP
            },
            valueRange = REPLY_STEP.toFloat()..MAX_REPLY.toFloat(),
        )
    }
}

@Composable
private fun SamplingCard(state: SettingsState) {
    Card("Inference parameters") {
        SwitchRow(
            title = "Use my own values",
            description = "OFF uses the model's recommended values.",
            checked = state.customParams,
            onCheckedChange = { state.customParams = it },
        )
        val on = state.customParams
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Field("Temp (0–2)", state.temperature, on, Modifier.weight(1f)) {
                state.temperature = it
            }
            Field("Top-K (0–200)", state.topK, on, Modifier.weight(1f)) { state.topK = it }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Field("Top-P (0.05–1)", state.topP, on, Modifier.weight(1f)) { state.topP = it }
            // A text keyboard, because the value may be the word "Random".
            Field("Seed", state.seed, on, Modifier.weight(1f), KeyboardType.Text) {
                state.seed = it
            }
        }
    }
}

@Composable
private fun Card(title: String, content: @Composable ColumnScope.() -> Unit) {
    // HavenCard already fills the width and adds padding.
    HavenCard {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, color = HavenColors.Title, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            content()
        }
    }
}

@Composable
private fun ValueRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
        Text(label, Modifier.weight(1f), color = HavenColors.Title, fontSize = 15.sp)
        Text(value, color = HavenColors.Soft, fontSize = 13.5.sp)
    }
}

@Composable
private fun RamWarning(tokens: Int) {
    val shape = RoundedCornerShape(12.dp)
    Text(
        "⚠  $tokens tokens uses much more RAM. Android may close the app in the background.",
        modifier = Modifier
            .fillMaxWidth()
            .background(HavenColors.WarningFill, shape)
            .border(1.dp, HavenColors.WarningBorder, shape)
            .padding(12.dp),
        color = HavenColors.WarningText,
        fontSize = 13.sp,
    )
}

@Composable
private fun Field(
    label: String,
    value: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    keyboard: KeyboardType = KeyboardType.Decimal,
    onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        modifier = modifier,
        enabled = enabled,
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard),
    )
}
