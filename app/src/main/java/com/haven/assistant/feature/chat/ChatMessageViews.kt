package com.haven.assistant.feature.chat

import com.haven.assistant.tools.ToolEngine
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.haven.assistant.chat.controller.ChatController
import com.haven.assistant.chat.controller.ChatItem
import com.haven.assistant.chat.markdown.MarkdownText
import com.haven.assistant.ui.components.HavenGlyph
import com.haven.assistant.ui.components.HavenIcon
import com.haven.assistant.ui.theme.HavenColors

/** One message of the chat: a blue bubble for the user, a card for the reply. */
@Composable
fun ChatMessage(item: ChatItem, controller: ChatController, modifier: Modifier = Modifier) {
    val screenWidth = LocalConfiguration.current.screenWidthDp.dp
    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = if (item.isUser) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        if (item.isUser) {
            UserBubble(item.text, screenWidth * 0.78f)
        } else {
            ReplyCard(item, controller, screenWidth * 0.88f)
        }
    }
}

@Composable
private fun UserBubble(text: String, maxWidth: Dp) {
    SelectionContainer {
        Text(
            text = text,
            modifier = Modifier
                .widthIn(max = maxWidth)
                .background(HavenColors.UserBubble, RoundedCornerShape(22.dp))
                .padding(horizontal = 18.dp, vertical = 11.dp),
            color = Color.White,
            fontSize = 15.5.sp,
        )
    }
}

@Composable
private fun ReplyCard(item: ChatItem, controller: ChatController, maxWidth: Dp) {
    val shape = RoundedCornerShape(20.dp)
    Column(
        modifier = Modifier
            .widthIn(max = maxWidth)
            .background(HavenColors.Card, shape)
            .border(1.dp, HavenColors.Border, shape)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (item.thinking.isNotBlank()) {
            ThinkingBox(item, onToggle = { controller.toggleThinking(item) })
        }
        if (item.text.isNotEmpty()) {
            SelectionContainer {
                MarkdownText(text = item.text, color = HavenColors.Title)
            }
        }
        if (item.meta.isNotEmpty()) {
            Text(item.meta, color = HavenColors.Soft, fontSize = 12.sp)
        }
        item.draft?.let { draft ->
            // Task and event changes use the same buttons as a message draft.
            ButtonRow(
                main = if (draft.app in ToolEngine.CHANGE_KINDS) "Confirm" else "Send Reply",
                onMain = { controller.confirmDraft(item) },
                other = "Cancel",
                onOther = { controller.cancelDraft(item) },
            )
        }
        // Hidden while another reply is being written, as Resend would do nothing then.
        if (item.canRetry && !controller.isGenerating) {
            ButtonRow(
                main = "Resend",
                onMain = { controller.resend(item) },
                other = "Edit",
                onOther = { controller.edit(item) },
            )
        }
    }
}

@Composable
private fun ThinkingBox(item: ChatItem, onToggle: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(HavenColors.ThinkingBox)
            .border(1.dp, HavenColors.Border, shape),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggle)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "Thinking process",
                color = HavenColors.Title,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.Medium,
            )
            HavenIcon(
                glyph = if (item.thinkingExpanded) {
                    HavenGlyph.ChevronUp
                } else {
                    HavenGlyph.ChevronDown
                },
                tint = HavenColors.Soft,
                iconSize = 18.dp,
                description = if (item.thinkingExpanded) "Hide thinking" else "Show thinking",
            )
        }
        if (item.thinkingExpanded) {
            SelectionContainer {
                MarkdownText(
                    text = item.thinking,
                    modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                    color = HavenColors.Soft,
                )
            }
        }
    }
}

@Composable
private fun ButtonRow(main: String, onMain: () -> Unit, other: String, onOther: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Button(
            onClick = onMain,
            colors = ButtonDefaults.buttonColors(
                containerColor = HavenColors.Green,
                contentColor = HavenColors.Background,
            ),
        ) {
            Text(main)
        }
        OutlinedButton(
            onClick = onOther,
            border = BorderStroke(1.dp, HavenColors.Border),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = HavenColors.Title),
        ) {
            Text(other)
        }
    }
}
