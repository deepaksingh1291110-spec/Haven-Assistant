package com.haven.assistant.feature.chat

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.Canvas
import android.Manifest
import android.app.Application
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.AndroidViewModel
import com.haven.assistant.chat.controller.ChatController
import com.haven.assistant.core.config.AssistantPrefs
import com.haven.assistant.core.permissions.PermissionUtils
import com.haven.assistant.feature.models.ModelManagementActivity
import com.haven.assistant.feature.settings.SettingsActivity
import com.haven.assistant.feature.tasks.TasksActivity
import com.haven.assistant.service.AssistantService
import com.haven.assistant.ui.components.HavenGlyph
import com.haven.assistant.ui.components.HavenIconButton
import com.haven.assistant.ui.components.SendButton
import com.haven.assistant.ui.components.TopFadeScrim
import com.haven.assistant.ui.components.WaveBackground
import com.haven.assistant.ui.theme.HavenColors
import com.haven.assistant.ui.theme.HavenTheme
import com.haven.assistant.voice.BackgroundVoiceListener
import kotlinx.coroutines.launch

/** Keeps the chat, and a reply being written, when the screen rotates. */
class ChatViewModel(application: Application) : AndroidViewModel(application) {
    val controller = ChatController(application)
}

/** The main chat screen. */
class ChatActivity : ComponentActivity() {

    private val model: ChatViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            HavenTheme {
                ChatScreen(model.controller)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        BackgroundVoiceListener.setAppForeground(this, true)
        // Started from the foreground, the service can get back a refused microphone.
        if (AssistantPrefs(this).isEnabled) AssistantService.start(this)
        model.controller.refreshStatus()
    }

    override fun onPause() {
        // The chat mic must be released before the background mic takes over.
        model.controller.cancelRecording()
        BackgroundVoiceListener.setAppForeground(this, false)
        super.onPause()
    }
}

@Composable
private fun ChatScreen(controller: ChatController) {
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val drawer = rememberDrawerState(DrawerValue.Closed)

    fun closeDrawer() {
        scope.launch { drawer.close() }
    }

    fun open(screen: Class<*>) {
        closeDrawer()
        context.startActivity(Intent(context, screen))
    }

    LaunchedEffect(controller.notice) {
        controller.notice?.let {
            Toast.makeText(context, it, Toast.LENGTH_LONG).show()
            controller.notice = null
        }
    }

    ModalNavigationDrawer(
        drawerState = drawer,
        // No swipe to open, as it would fight with sideways scrolling of code and tables.
        gesturesEnabled = drawer.isOpen,
        drawerContent = {
            SideMenuDrawer(
                sessions = controller.sessions,
                activeSessionId = controller.currentSessionId,
                shimmerActive = drawer.isOpen,
                onClose = ::closeDrawer,
                onNewChat = {
                    controller.newChat()
                    closeDrawer()
                },
                onOpenAssistant = {
                    controller.openAssistant()
                    closeDrawer()
                },
                onOpenAutoReply = {
                    controller.openAutoReply()
                    closeDrawer()
                },
                onSelectSession = {
                    controller.openSession(it)
                    closeDrawer()
                },
                onDeleteSession = {
                    controller.deleteSession(it)
                },
                onOpenSettings = { open(SettingsActivity::class.java) },
                onOpenTasks = { open(TasksActivity::class.java) },
                onOpenModels = { open(ModelManagementActivity::class.java) },
                onClearChats = controller::clearAllSessions,
            )
        },
    ) {
        // Back closes the menu before it leaves the screen.
        BackHandler(enabled = drawer.isOpen, onBack = ::closeDrawer)

        Box(Modifier.fillMaxSize().background(HavenColors.Background)) {
            WaveBackground()
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                Box(Modifier.weight(1f)) {
                    Messages(controller)
                    TopFadeScrim()
                    Header(
                        controller = controller,
                        onMenu = {
                            focus.clearFocus()
                            controller.refreshSessions()
                            scope.launch { drawer.open() }
                        },
                        onSettings = { open(SettingsActivity::class.java) },
                    )
                }
                InputBar(controller)
            }
        }
    }
}

@Composable
private fun Messages(controller: ChatController) {
    val state = rememberLazyListState()
    val newestFirst = controller.items.asReversed()

    // A new message is brought into view. A growing reply stays in view by itself.
    LaunchedEffect(controller.items.size) {
        if (controller.items.isNotEmpty()) state.scrollToItem(0)
    }

    LazyColumn(
        state = state,
        modifier = Modifier.fillMaxSize(),
        reverseLayout = true,
        contentPadding = PaddingValues(start = 16.dp, top = 108.dp, end = 16.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.Top),
    ) {
        items(newestFirst, key = { System.identityHashCode(it) }) { item ->
            ChatMessage(item, controller)
        }
    }
}

@Composable
private fun Header(controller: ChatController, onMenu: () -> Unit, onSettings: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HavenIconButton(HavenGlyph.Menu, "Menu", onClick = onMenu)
            Text(
                "Haven Assistant",
                modifier = Modifier.weight(1f).padding(start = 8.dp),
                color = HavenColors.Title,
                fontSize = 18.sp,
                fontWeight = FontWeight.Medium,
            )
            HavenIconButton(HavenGlyph.Sliders, "Assistant settings", onClick = onSettings)
        }
        Text(
            controller.status,
            modifier = Modifier
                .background(HavenColors.Card, CircleShape)
                .border(1.dp, HavenColors.Border, CircleShape)
                .padding(horizontal = 14.dp, vertical = 6.dp),
            color = if (controller.assistantEnabled) HavenColors.Green else HavenColors.Soft,
            fontSize = 12.5.sp,
        )
    }
}

@Composable
private fun InputBar(controller: ChatController) {
    val context = LocalContext.current
    val askForMic = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        // The user taps Mic again, so recording never starts by surprise.
        controller.notice =
            if (granted) "Microphone allowed. Tap Mic to speak." else "Microphone access is needed."
    }
    val shape = RoundedCornerShape(26.dp)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .background(HavenColors.InputBar, shape)
            .border(1.dp, HavenColors.Border, shape)
            .padding(start = 18.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicTextField(
            value = controller.input,
            onValueChange = { controller.input = it },
            modifier = Modifier.weight(1f).padding(vertical = 10.dp),
            maxLines = 5,
            textStyle = TextStyle(color = HavenColors.Title, fontSize = 16.sp),
            cursorBrush = SolidColor(HavenColors.Title),
            decorationBox = { field ->
                Box {
                    if (controller.input.isEmpty()) {
                        Text("Message Haven...", color = HavenColors.Soft, fontSize = 16.sp)
                    }
                    field()
                }
            },
        )
        // While the answer is being written, the mic turns into a speaker switch.
        if (controller.isGenerating && controller.isAnswering) {
            SpeakerButton(on = controller.readAloud, onClick = controller::toggleReadAloud)
        } else {
            Text(
                if (controller.isRecording) "Stop" else "Mic",
                modifier = Modifier
                    .clip(CircleShape)
                    .background(
                        if (controller.isRecording) HavenColors.WarningFill else HavenColors.Card,
                    )
                    .clickable(enabled = !controller.isGenerating) {
                        if (PermissionUtils.hasMicrophone(context)) {
                            controller.toggleMic()
                        } else {
                            askForMic.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    }
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                color = if (controller.isRecording) HavenColors.WarningText else HavenColors.Title,
                fontSize = 14.sp,
            )
        }
        SendButton(
            active = controller.input.isNotBlank(),
            isStop = controller.isGenerating,
            onClick = { if (controller.isGenerating) controller.stop() else controller.send() },
        )
    }
}

/** A speaker symbol. Sound waves mean the reply will be read aloud. */
@Composable
private fun SpeakerButton(on: Boolean, onClick: () -> Unit) {
    val color = if (on) HavenColors.Green else HavenColors.Soft
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(if (on) HavenColors.GreenFill else HavenColors.Card)
            .clickable(
                onClickLabel = if (on) "Turn voice off" else "Read this reply aloud",
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Canvas(Modifier.size(20.dp)) {
            val w = size.width
            val h = size.height
            val speaker = Path().apply {
                moveTo(w * 0.05f, h * 0.35f)
                lineTo(w * 0.25f, h * 0.35f)
                lineTo(w * 0.5f, h * 0.12f)
                lineTo(w * 0.5f, h * 0.88f)
                lineTo(w * 0.25f, h * 0.65f)
                lineTo(w * 0.05f, h * 0.65f)
                close()
            }
            drawPath(speaker, color)
            if (on) {
                val line = Stroke(width = w * 0.08f, cap = StrokeCap.Round)
                listOf(0.18f, 0.36f).forEach { radius ->
                    drawArc(
                        color = color,
                        startAngle = -45f,
                        sweepAngle = 90f,
                        useCenter = false,
                        topLeft = Offset(w * (0.55f - radius), h * (0.5f - radius)),
                        size = Size(w * radius * 2, h * radius * 2),
                        style = line,
                    )
                }
            }
        }
    }
}
