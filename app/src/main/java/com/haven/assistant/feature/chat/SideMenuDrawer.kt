package com.haven.assistant.feature.chat

import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.haven.assistant.chat.data.ChatSession
import com.haven.assistant.ui.components.GreenShimmerText
import com.haven.assistant.ui.components.HavenGlyph
import com.haven.assistant.ui.components.HavenIcon
import com.haven.assistant.ui.components.HavenIconButton
import com.haven.assistant.ui.theme.HavenColors

/** The side menu: new chat, search, saved chats, phone details and shortcuts. */
@Composable
fun SideMenuDrawer(
    sessions: List<ChatSession>,
    activeSessionId: String?,
    /** True while the menu is open, so the animation does not run unseen. */
    shimmerActive: Boolean,
    onClose: () -> Unit,
    onNewChat: () -> Unit,
    onOpenAssistant: () -> Unit,
    onOpenAutoReply: () -> Unit,
    onSelectSession: (String) -> Unit,
    onDeleteSession: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenTasks: () -> Unit,
    onOpenModels: () -> Unit,
    onClearChats: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var query by rememberSaveable { mutableStateOf("") }
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    val shown = sessions.filter { it.title.contains(query.trim(), ignoreCase = true) }
    val toast = { message: String ->
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }

    Column(
        modifier
            .fillMaxSize()
            .background(HavenColors.Background)
            .safeDrawingPadding()
            .padding(horizontal = 14.dp),
    ) {
        TopRow(query, onQueryChange = { query = it }, onNewChat, onClose)
        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            item { AssistantRow(shimmerActive, onOpenAssistant) }
            item { AutoReplyRow(onOpenAutoReply) }
            if (shown.isNotEmpty()) {
                item { SectionTitle("Recent") }
                items(shown, key = { it.id }) { session ->
                    SessionRow(
                        title = session.title,
                        selected = session.id == activeSessionId,
                        onClick = { onSelectSession(session.id) },
                        onDelete = { onDeleteSession(session.id) },
                    )
                }
            }
            item { HardwareCard() }
            item { SectionTitle("Preferences") }
            item { MenuRow(HavenGlyph.Gear, "Settings", onOpenSettings) }
            item { MenuRow(HavenGlyph.Tasks, "Tasks", onOpenTasks) }
            item { MenuRow(HavenGlyph.Model, "Model management", onOpenModels) }
            item {
                MenuRow(HavenGlyph.Privacy, "Privacy & local data") {
                    toast("100% on-device • Local storage only")
                }
            }
            item { MenuRow(HavenGlyph.Storage, "Storage & cache") { confirmClear = true } }
            item {
                MenuRow(HavenGlyph.About, "About Haven") { toast("Haven Assistant • On-device") }
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Delete all saved chats?") },
            text = { Text("This cannot be undone. Haven Assistant's and Auto reply history are kept.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmClear = false
                        onClearChats()
                        toast("Saved chats cleared")
                    },
                ) {
                    Text("Delete", color = HavenColors.Danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun TopRow(
    query: String,
    onQueryChange: (String) -> Unit,
    onNewChat: () -> Unit,
    onClose: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .clip(CircleShape)
                .background(HavenColors.Title)
                .clickable(onClick = onNewChat)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HavenIcon(HavenGlyph.Pencil, tint = HavenColors.Background, iconSize = 16.dp)
            Text(
                "New chat",
                color = HavenColors.Background,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.Medium,
            )
        }
        Row(
            modifier = Modifier
                .weight(1f)
                .border(1.dp, HavenColors.Border, CircleShape)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HavenIcon(HavenGlyph.Search, tint = HavenColors.Soft, iconSize = 16.dp)
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                modifier = Modifier.weight(1f),
                singleLine = true,
                textStyle = TextStyle(color = HavenColors.Title, fontSize = 14.5.sp),
                cursorBrush = SolidColor(HavenColors.Title),
                decorationBox = { field ->
                    Box {
                        if (query.isEmpty()) {
                            Text("Search", color = HavenColors.Soft, fontSize = 14.5.sp)
                        }
                        field()
                    }
                },
            )
        }
        HavenIconButton(HavenGlyph.Close, "Close menu", onClick = onClose)
    }
}

/** The permanent entry for the assistant's own history. */
@Composable
private fun AssistantRow(shimmerActive: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(HavenColors.GreenFill)
            .border(1.dp, HavenColors.Green.copy(alpha = 0.3f), shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Dot(HavenColors.Green)
        GreenShimmerText("Haven Assistant's history", shimmerActive, Modifier.weight(1f))
    }
}

/** The permanent entry for auto-reply history. */
@Composable
private fun AutoReplyRow(onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(HavenColors.WarningFill)
            .border(1.dp, HavenColors.WarningBorder, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Dot(HavenColors.Danger)
        Text(
            "Auto reply history",
            modifier = Modifier.weight(1f),
            color = HavenColors.WarningText,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun SessionRow(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) HavenColors.Card else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(start = 12.dp, end = 2.dp, top = 2.dp, bottom = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Dot(if (selected) HavenColors.Green else HavenColors.UserBubble)
        Text(
            title,
            modifier = Modifier.weight(1f),
            color = HavenColors.Title,
            fontSize = 15.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Box {
            HavenIconButton(
                glyph = HavenGlyph.MoreVertical,
                description = "Chat options",
                onClick = { menuOpen = true },
                tint = HavenColors.Soft,
            )
            DropdownMenu(
                expanded = menuOpen,
                onDismissRequest = { menuOpen = false },
                containerColor = HavenColors.Card,
            ) {
                DropdownMenuItem(
                    text = { Text("Delete chat", color = HavenColors.Danger) },
                    onClick = {
                        menuOpen = false
                        onDelete()
                    },
                )
            }
        }
    }
}

@Composable
private fun Dot(color: Color) {
    Box(Modifier.size(7.dp).background(color, CircleShape))
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        modifier = Modifier.padding(start = 4.dp, top = 14.dp, bottom = 4.dp),
        color = HavenColors.Soft,
        fontSize = 14.sp,
        fontWeight = FontWeight.Medium,
    )
}

@Composable
private fun HardwareCard() {
    val soc = remember {
        Build.SOC_MODEL.takeIf { it.isNotBlank() && it != Build.UNKNOWN } ?: Build.HARDWARE
    }
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 14.dp)
            .background(HavenColors.Card, shape)
            .border(1.dp, HavenColors.Border, shape)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            "Hardware Status",
            color = HavenColors.Title,
            fontSize = 16.sp,
            fontWeight = FontWeight.Medium,
        )
        StatusRow("CPU", soc)
        StatusRow("Instruction Set", Build.SUPPORTED_ABIS.firstOrNull()?.uppercase() ?: "ARM64")
        StatusRow("Threading", "${Runtime.getRuntime().availableProcessors()} cores")
    }
}

@Composable
private fun StatusRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth()) {
        Text(label, color = HavenColors.Soft, fontSize = 14.sp)
        Text(
            value,
            modifier = Modifier.weight(1f).padding(start = 12.dp),
            color = HavenColors.Title,
            fontSize = 14.sp,
            textAlign = TextAlign.End,
        )
    }
}

@Composable
private fun MenuRow(glyph: HavenGlyph, label: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .border(1.dp, HavenColors.Border, RoundedCornerShape(12.dp)),
            contentAlignment = Alignment.Center,
        ) {
            HavenIcon(glyph, iconSize = 20.dp)
        }
        Text(label, color = HavenColors.Title, fontSize = 15.5.sp)
    }
}
