package com.haven.assistant.tools.device

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.provider.Settings
import android.view.KeyEvent
import com.haven.assistant.core.permissions.PermissionUtils
import java.util.Locale
import kotlin.math.roundToInt

/** Torch, volume, media, brightness, rotation and Do Not Disturb. Each returns success and a message. */
object HardwareControlTools {

    fun setFlashlight(context: Context, on: Boolean): Pair<Boolean, String> =
        attempt("toggle flashlight") {
            val camera = context.getSystemService(CameraManager::class.java)
            val withFlash = camera.cameraIdList.filter { id ->
                camera.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
            val id = withFlash.firstOrNull { id ->
                camera.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) ==
                    CameraCharacteristics.LENS_FACING_BACK
            } ?: withFlash.firstOrNull()

            if (id == null) {
                false to "No flashlight hardware found on this device."
            } else {
                camera.setTorchMode(id, on)
                true to "Flashlight turned ${onOff(on)}."
            }
        }

    /** [mode] is mute, unmute, up, down, or anything else to set [percent]. */
    fun setVolume(context: Context, mode: String, percent: Int): Pair<Boolean, String> =
        attempt("change volume") {
            val audio = context.getSystemService(AudioManager::class.java)
            val stream = AudioManager.STREAM_MUSIC
            fun adjust(direction: Int, message: String): Pair<Boolean, String> {
                audio.adjustStreamVolume(stream, direction, AudioManager.FLAG_SHOW_UI)
                return true to message
            }

            when (mode.trim().lowercase(Locale.ROOT)) {
                "mute" -> adjust(AudioManager.ADJUST_MUTE, "Media volume muted.")
                "unmute" -> adjust(AudioManager.ADJUST_UNMUTE, "Media volume unmuted.")
                "up" -> adjust(AudioManager.ADJUST_RAISE, "Media volume turned up.")
                "down" -> adjust(AudioManager.ADJUST_LOWER, "Media volume turned down.")
                else -> {
                    val level = percent.coerceIn(0, 100)
                    val target = (level * audio.getStreamMaxVolume(stream) / 100f).roundToInt()
                    audio.setStreamVolume(stream, target, AudioManager.FLAG_SHOW_UI)
                    true to "Media volume set to $level%."
                }
            }
        }

    fun mediaControl(context: Context, command: String): Pair<Boolean, String> {
        val keyCode = when (command.trim().lowercase(Locale.ROOT)) {
            "play" -> KeyEvent.KEYCODE_MEDIA_PLAY
            "pause", "stop" -> KeyEvent.KEYCODE_MEDIA_PAUSE
            "toggle", "play_pause" -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
            "next", "skip" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "previous", "prev", "back" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            else -> return false to "Unknown media command: $command"
        }
        return attempt("control media") {
            val audio = context.getSystemService(AudioManager::class.java)
            audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
            audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
            true to "Media command sent: $command."
        }
    }

    fun setBrightness(context: Context, percent: Int): Pair<Boolean, String> {
        if (!PermissionUtils.canWriteSettings(context)) return askToModifySettings(context)
        return attempt("change brightness") {
            val level = percent.coerceIn(1, 100)
            val resolver = context.contentResolver
            Settings.System.putInt(
                resolver,
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL,
            )
            Settings.System.putInt(
                resolver,
                Settings.System.SCREEN_BRIGHTNESS,
                (level * 255 / 100f).roundToInt().coerceIn(1, 255),
            )
            true to "Screen brightness set to $level%."
        }
    }

    fun setRotation(context: Context, autoRotate: Boolean): Pair<Boolean, String> {
        if (!PermissionUtils.canWriteSettings(context)) return askToModifySettings(context)
        return attempt("change rotation") {
            Settings.System.putInt(
                context.contentResolver,
                Settings.System.ACCELEROMETER_ROTATION,
                if (autoRotate) 1 else 0,
            )
            true to "Auto-rotate turned ${onOff(autoRotate)}."
        }
    }

    fun setDnd(context: Context, on: Boolean): Pair<Boolean, String> {
        if (!PermissionUtils.hasDndAccess(context)) {
            open(context, PermissionUtils.dndAccessIntent())
            return false to "Please allow Do Not Disturb access for Haven Assistant, then try again."
        }
        return attempt("change Do Not Disturb") {
            context.getSystemService(NotificationManager::class.java).setInterruptionFilter(
                if (on) {
                    NotificationManager.INTERRUPTION_FILTER_PRIORITY
                } else {
                    NotificationManager.INTERRUPTION_FILTER_ALL
                },
            )
            true to "Do Not Disturb turned ${onOff(on)}."
        }
    }

    private fun askToModifySettings(context: Context): Pair<Boolean, String> {
        open(context, PermissionUtils.writeSettingsIntent(context))
        return false to "Please allow \"Modify system settings\" for Haven Assistant, then try again."
    }

    private fun open(context: Context, intent: Intent) {
        try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {
            // The message still tells the user what to allow.
        }
    }

    private fun onOff(on: Boolean): String = if (on) "on" else "off"

    private inline fun attempt(what: String, block: () -> Pair<Boolean, String>): Pair<Boolean, String> =
        try {
            block()
        } catch (e: Exception) {
            false to "Could not $what: ${e.message ?: "unknown error"}"
        }
}
