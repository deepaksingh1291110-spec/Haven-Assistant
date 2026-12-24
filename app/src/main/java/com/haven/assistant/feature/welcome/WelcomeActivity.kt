package com.haven.assistant.feature.welcome

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.haven.assistant.core.config.AppConstants
import com.haven.assistant.core.config.AssistantPrefs
import com.haven.assistant.feature.chat.ChatActivity
import com.haven.assistant.feature.settings.SettingsActivity
import com.haven.assistant.service.AssistantService
import com.haven.assistant.ui.components.GlowButton
import com.haven.assistant.ui.components.HavenGlyph
import com.haven.assistant.ui.components.HavenIconButton
import com.haven.assistant.ui.components.RobotView
import com.haven.assistant.ui.components.WaveBackground
import com.haven.assistant.ui.theme.HavenColors
import com.haven.assistant.ui.theme.HavenTheme
import kotlinx.coroutines.delay

/** Launcher screen: a calm two second start, then a button that opens the chat. */
class WelcomeActivity : ComponentActivity() {

    private var started = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            HavenTheme {
                WelcomeScreen(onStart = ::startAssistant, onSettings = ::openSettings)
            }
        }
    }

    // Saves the ON setting, starts the service and opens the chat.
    private fun startAssistant() {
        if (started) return
        started = true
        AssistantPrefs(this).isEnabled = true
        AssistantService.start(this)
        startActivity(Intent(this, ChatActivity::class.java))
        finish()
    }

    private fun openSettings() {
        startActivity(
            Intent(this, SettingsActivity::class.java)
                .putExtra(AppConstants.Extras.SETTINGS_TAB, AppConstants.SettingsTabs.TOOLS),
        )
    }
}

@Composable
private fun WelcomeScreen(onStart: () -> Unit, onSettings: () -> Unit) {
    // Kept across rotation, so the wait does not start again.
    var awake by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!awake) {
            delay(2000)
            awake = true
        }
    }
    val glow by animateFloatAsState(if (awake) 1f else 0f, tween(450), label = "glow")

    Box(Modifier.fillMaxSize().background(HavenColors.Background)) {
        // Outside the padding, so the wave reaches the screen edges.
        WaveBackground()
        Box(Modifier.fillMaxSize().safeDrawingPadding()) {
            Intro(awake, glow, onStart)
            // Drawn last, so it stays on top and can be tapped.
            Header(awake, onSettings)
        }
    }
}

@Composable
private fun Header(awake: Boolean, onSettings: () -> Unit) {
    var menuOpen by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, top = 14.dp, end = 10.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RobotView(Modifier.width(46.dp), compact = true)
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(
                "Haven",
                color = HavenColors.Title,
                fontSize = 20.sp,
                fontWeight = FontWeight.Medium,
            )
            Text("Assistant", color = HavenColors.Soft, fontSize = 14.sp)
        }
        if (awake) {
            Box {
                HavenIconButton(HavenGlyph.Menu, "Menu", onClick = { menuOpen = true })
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text("Assistant settings") },
                        onClick = {
                            menuOpen = false
                            onSettings()
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun Intro(awake: Boolean, glow: Float, onStart: () -> Unit) {
    // Limited, so the robot does not fill a wide or sideways screen.
    val robotWidth = (LocalConfiguration.current.screenWidthDp * 0.62f).coerceAtMost(260f).dp

    // Scrolls when the screen is too short to show everything.
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(top = 64.dp, bottom = 72.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        RobotView(Modifier.width(robotWidth))
        Spacer(Modifier.height(20.dp))
        Text(
            "Start Haven\nAssistant",
            color = HavenColors.Title,
            fontSize = 34.sp,
            lineHeight = 38.sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(12.dp))
        Text(
            if (awake) "100% on-device • Tap to start" else "100% on-device",
            color = HavenColors.Soft,
            fontSize = 15.5.sp,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(16.dp))
        GlowButton(
            label = if (awake) "Start Haven Assistant" else "Starting Haven Assistant...",
            onClick = onStart,
            modifier = Modifier.padding(horizontal = 6.dp),
            enabled = awake,
            glowAlpha = glow,
        )
    }
}
