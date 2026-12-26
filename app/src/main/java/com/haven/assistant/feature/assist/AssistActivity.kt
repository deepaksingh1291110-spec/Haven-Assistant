package com.haven.assistant.feature.assist

import android.Manifest
import android.app.Application
import android.content.Intent
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Bundle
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
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.AndroidViewModel
import com.haven.assistant.chat.controller.ChatController
import com.haven.assistant.core.permissions.PermissionUtils
import com.haven.assistant.feature.chat.ChatActivity
import com.haven.assistant.feature.chat.ChatMessage
import com.haven.assistant.ui.theme.HavenColors
import com.haven.assistant.ui.theme.HavenTheme
import com.haven.assistant.voice.BackgroundVoiceListener
import kotlinx.coroutines.delay

/** Holds the conversation shown in the panel, also across screen rotation. */
class AssistViewModel(application: Application) : AndroidViewModel(application) {
    val controller = ChatController(application)

    /** Older chat history is used by the model, but is not shown in the panel. */
    var firstShown by mutableIntStateOf(0)
        private set

    fun startFresh() {
        if (controller.isGenerating || controller.isRecording) return
        controller.openAssistant()
        controller.refreshStatus()
        controller.input = ""
        controller.notice = null
        firstShown = controller.items.size
    }
}

/** The panel opened by the power button or an earbud button. It listens at once. */
class AssistActivity : ComponentActivity() {

    private val model: AssistViewModel by viewModels()

    // Goes up each time the assistant is called, so listening starts again.
    private var listenRequest by mutableIntStateOf(0)
    private var fromHeadset = false
    private var usingHeadset = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        enableEdgeToEdge()
        // Not after a rotation.
        if (savedInstanceState == null) called(intent)
        setContent {
            HavenTheme {
                AssistPanel()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        called(intent)
    }

    override fun onResume() {
        super.onResume()
        BackgroundVoiceListener.setAppForeground(this, true)
    }

    override fun onPause() {
        BackgroundVoiceListener.setAppForeground(this, false)
        super.onPause()
    }

    override fun onStop() {
        model.controller.cancelRecording()
        releaseHeadset()
        super.onStop()
    }

    private fun called(intent: Intent) {
        fromHeadset = intent.action == Intent.ACTION_VOICE_COMMAND
        if (model.controller.isRecording) return
        model.startFresh()
        listenRequest++
    }

    private fun listen() {
        val controller = model.controller
        if (controller.isRecording || controller.isGenerating) return
        controller.input = ""
        controller.notice = null
        controller.toggleMic(stopOnSilence = true)
        if (!controller.isRecording) releaseHeadset()
    }

    /** Listen through the earbud microphone. Returns true if the route was changed. */
    private fun useHeadset(): Boolean {
        val audio = getSystemService(AudioManager::class.java) ?: return false
        val headset = audio.availableCommunicationDevices.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
        } ?: return false
        audio.mode = AudioManager.MODE_IN_COMMUNICATION
        usingHeadset = audio.setCommunicationDevice(headset)
        if (!usingHeadset) audio.mode = AudioManager.MODE_NORMAL
        return usingHeadset
    }

    /** Gives the earbuds back to normal audio, so replies sound right. */
    private fun releaseHeadset() {
        if (!usingHeadset) return
        usingHeadset = false
        val audio = getSystemService(AudioManager::class.java) ?: return
        audio.clearCommunicationDevice()
        audio.mode = AudioManager.MODE_NORMAL
    }

    private fun close() {
        model.controller.stop()
        model.controller.cancelRecording()
        releaseHeadset()
        finish()
    }

    @Composable
    private fun AssistPanel() {
        val controller = model.controller
        val context = LocalContext.current
        val askForMic = rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { granted ->
            if (granted) listen() else controller.notice = "Microphone access is needed."
        }
        val startListening = {
            if (PermissionUtils.hasMicrophone(context)) {
                listen()
            } else {
                askForMic.launch(Manifest.permission.RECORD_AUDIO)
            }
        }

        LaunchedEffect(listenRequest) {
            if (listenRequest == 0) return@LaunchedEffect
            // The earbud microphone needs a moment to connect.
            delay(if (fromHeadset && useHeadset()) 1000L else 200L)
            startListening()
        }
        DisposableEffect(controller.isRecording) {
            val recording = controller.isRecording
            onDispose { if (recording) releaseHeadset() }
        }
        BackHandler { close() }

        val shown = controller.items.drop(model.firstShown)
        val shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.35f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { close() },
            contentAlignment = Alignment.BottomCenter
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(HavenColors.Background, shape)
                    .border(1.dp, HavenColors.Border, shape)
                    // Taps on the panel must not close it.
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {}
                    .navigationBarsPadding()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    controller.status,
                    color = if (controller.assistantEnabled) HavenColors.Green else HavenColors.Soft,
                    fontSize = 14.sp
                )
                controller.notice?.let {
                    Text(it, color = HavenColors.WarningText, fontSize = 14.sp)
                }
                if (shown.isNotEmpty()) {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp),
                        reverseLayout = true,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(shown.asReversed()) { item ->
                            ChatMessage(item, controller)
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    PanelButton("Open chat") {
                        close()
                        startActivity(Intent(this@AssistActivity, ChatActivity::class.java))
                    }
                    PanelButton(
                        when {
                            controller.isRecording -> "Done"
                            controller.isGenerating -> "Stop"
                            else -> "Speak"
                        }
                    ) {
                        when {
                            controller.isRecording -> controller.toggleMic()
                            controller.isGenerating -> controller.stop()
                            else -> startListening()
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun PanelButton(label: String, onClick: () -> Unit) {
        Text(
            label,
            modifier = Modifier
                .clip(CircleShape)
                .background(HavenColors.Card)
                .clickable(onClick = onClick)
                .padding(horizontal = 20.dp, vertical = 12.dp),
            color = HavenColors.Title,
            fontSize = 15.sp
        )
    }
}
