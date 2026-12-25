package com.haven.assistant.messaging

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.provider.Settings
import android.text.TextUtils
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/**
 * A small card over other apps. It uses plain views because it lives outside any screen,
 * and it never takes the keyboard.
 */
object ApprovalOverlay {

    private class Card(val root: View, val title: TextView, val body: TextView) {
        var id = ""
    }

    private var card: Card? = null
    private var windows: WindowManager? = null

    val isShowing: Boolean get() = card != null

    fun show(context: Context, draft: ApprovalManager.Draft, seconds: Long) {
        if (!Settings.canDrawOverlays(context)) return
        val current = card ?: create(context) ?: return
        current.id = draft.id
        current.title.text = "${draft.sender} • ${draft.appLabel} • ${seconds}s"
        current.body.text = "${draft.incoming}\n\n↪ ${draft.reply}"
    }

    fun hide() {
        val current = card ?: return
        card = null
        try {
            windows?.removeView(current.root)
        } catch (e: IllegalArgumentException) {
            Log.w("Haven", "Pop-up was already gone", e)
        }
    }

    private fun create(context: Context): Card? {
        val app = context.applicationContext
        val space = (16 * app.resources.displayMetrics.density).toInt()

        fun text(size: Float) = TextView(app).apply {
            textSize = size
            setTextColor(Color.WHITE)
        }
        val title = text(14f)
        val body = text(15f).apply {
            maxLines = 8
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, space / 2, 0, space / 2)
        }
        val root = LinearLayout(app).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(space, space, space, space)
            background = GradientDrawable().apply {
                setColor(Color.rgb(24, 32, 28))
                cornerRadius = space.toFloat()
            }
        }

        fun button(label: String, action: (String) -> Unit) = Button(app).apply {
            text = label
            setOnClickListener { card?.id?.let(action) }
        }
        val buttons = LinearLayout(app).apply {
            gravity = Gravity.END
            addView(button("Reject") { ApprovalManager.reject(app, it) })
            addView(button("Send") { ApprovalManager.approve(app, it) })
        }
        root.addView(title)
        root.addView(body)
        root.addView(buttons)

        val params = WindowManager.LayoutParams(
            app.resources.displayMetrics.widthPixels - space * 2,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = space * 3
        }
        return try {
            val manager = app.getSystemService(WindowManager::class.java)
            manager.addView(root, params)
            windows = manager
            Card(root, title, body).also { card = it }
        } catch (e: Exception) {
            Log.w("Haven", "Could not show the pop-up", e)
            null
        }
    }
}
