package com.haven.assistant

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.StatFs
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import kotlin.math.max

// Model management screen matching Haven Assistant's dark/mint-green theme. Accepts only .gguf and .litertlm files.
class ModelManagementActivity : Activity() {

    private val bgColor = Color.rgb(10, 10, 10)
    private val cardColor = Color.rgb(22, 22, 24)
    private val innerColor = Color.rgb(16, 16, 18)
    private val borderColor = Color.rgb(42, 42, 48)
    private val titleColor = Color.rgb(236, 236, 240)
    private val softColor = Color.rgb(142, 142, 148)
    private val greenColor = Color.rgb(110, 220, 140)
    private val greenFillDark = Color.rgb(18, 34, 24)

    private val match = ViewGroup.LayoutParams.MATCH_PARENT
    private val wrap = ViewGroup.LayoutParams.WRAP_CONTENT

    private val prefs by lazy { getSharedPreferences("haven_settings", Context.MODE_PRIVATE) }
    private val modelsDir by lazy { File(filesDir, "models").apply { mkdirs() } }

    private lateinit var freeSpaceText: TextView
    private lateinit var addModelBtn: TextView
    private lateinit var modelsContainer: LinearLayout
    private var cardPopup: PopupWindow? = null
    private var copying = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bgColor)
        }
        root.addView(buildTopBar(), LinearLayout.LayoutParams(match, wrap))

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(24))
        }
        body.addView(buildHeaderCard(), LinearLayout.LayoutParams(match, wrap))

        modelsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        body.addView(modelsContainer, LinearLayout.LayoutParams(match, wrap).apply {
            topMargin = dp(14)
        })

        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(body, FrameLayout.LayoutParams(match, wrap))
        }
        root.addView(scroll, LinearLayout.LayoutParams(match, 0, 1f))

        root.setOnApplyWindowInsetsListener { v, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars())
            val ime = insets.getInsets(WindowInsets.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, max(bars.bottom, ime.bottom))
            insets
        }
        setContentView(root)
        refreshModels()
    }

    override fun onPause() {
        cardPopup?.dismiss()
        super.onPause()
    }

    private fun buildTopBar(): View {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(10), dp(16), dp(10))
        }
        val back = ModelBackIcon(this).apply { setOnClickListener { finish() } }
        bar.addView(back, LinearLayout.LayoutParams(dp(44), dp(44)))

        val title = TextView(this).apply {
            text = "Model management"
            textSize = 21f
            setTextColor(titleColor)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        bar.addView(title, LinearLayout.LayoutParams(0, wrap, 1f).apply { leftMargin = dp(6) })
        return bar
    }

    private fun buildHeaderCard(): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            background = pillDrawable(cardColor, borderColor, dp(20))
        }

        card.addView(TextView(this).apply {
            text = "Your models"
            textSize = 17.5f
            setTextColor(titleColor)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        })

        card.addView(TextView(this).apply {
            text = "Models are kept in the app's private space. Adding a model COPIES it, so it uses extra space on the phone until you delete the original file in your file manager. Pick which model runs from the \"\u22EE\" menu of a card."
            textSize = 13.5f
            setTextColor(softColor)
            setLineSpacing(0f, 1.22f)
            setPadding(0, dp(8), 0, dp(10))
        })

        freeSpaceText = TextView(this).apply {
            textSize = 14f
            setTextColor(greenColor)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(0, 0, 0, dp(14))
        }
        card.addView(freeSpaceText)

        addModelBtn = TextView(this).apply {
            text = "+   Add model"
            textSize = 15f
            setTextColor(Color.rgb(10, 14, 12))
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(dp(20), dp(12), dp(22), dp(12))
            background = pillDrawable(greenColor, greenColor, dp(999))
            setOnClickListener { pickModelFile() }
        }
        card.addView(addModelBtn, LinearLayout.LayoutParams(wrap, wrap))
        return card
    }

    private fun pickModelFile() {
        if (copying) return
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        @Suppress("DEPRECATION")
        startActivityForResult(intent, REQ_PICK_MODEL)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_PICK_MODEL || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        importModelUri(uri)
    }

    private fun importModelUri(uri: Uri) {
        val rawName = resolveFileName(uri)
        val lower = rawName.lowercase(Locale.ROOT)
        if (!lower.endsWith(".gguf") && !lower.endsWith(".litertlm") && !lower.endsWith(".bin")) {
            Toast.makeText(this, "Only .gguf, .litertlm, and .bin files are supported", Toast.LENGTH_LONG).show()
            return
        }

        val targetFile = uniqueTargetFile(rawName)
        copying = true
        addModelBtn.text = "Copying model..."
        addModelBtn.isEnabled = false

        Thread {
            val success = try {
                contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(targetFile).use { output ->
                        val buf = ByteArray(256 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            output.write(buf, 0, n)
                        }
                        output.flush()
                    }
                } != null
            } catch (_: Exception) {
                targetFile.delete()
                false
            }

            runOnUiThread {
                copying = false
                addModelBtn.text = "+   Add model"
                addModelBtn.isEnabled = true
                if (success) {
                    if (prefs.getString(KEY_MAIN_MODEL, "").isNullOrEmpty()) {
                        prefs.edit().putString(KEY_MAIN_MODEL, targetFile.name).apply()
                    }
                    Toast.makeText(this, "Added ${targetFile.nameWithoutExtension}", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, "Could not copy model file", Toast.LENGTH_SHORT).show()
                }
                refreshModels()
            }
        }.start()
    }

    private fun resolveFileName(uri: Uri): String {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) {
                    val name = cursor.getString(idx)
                    if (!name.isNullOrBlank()) return name
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "model.gguf"
    }

    private fun uniqueTargetFile(fileName: String): File {
        var candidate = File(modelsDir, fileName)
        if (!candidate.exists()) return candidate
        val base = candidate.nameWithoutExtension
        val ext = candidate.extension
        var n = 2
        while (candidate.exists()) {
            candidate = File(modelsDir, "${base}_$n.$ext")
            n++
        }
        return candidate
    }

    private fun refreshModels() {
        val stat = StatFs(Environment.getDataDirectory().path)
        val freeGb = stat.availableBytes / 1_000_000_000.0
        freeSpaceText.text = String.format(Locale.US, "Free space on the phone: %.1f GB", freeGb)

        modelsContainer.removeAllViews()
        val files = modelsDir.listFiles { f ->
            val n = f.name.lowercase(Locale.ROOT)
            f.isFile && (n.endsWith(".gguf") || n.endsWith(".litertlm") || n.endsWith(".bin"))
        }?.sortedBy { it.name.lowercase(Locale.ROOT) }.orEmpty()

        if (files.isEmpty()) {
            modelsContainer.addView(TextView(this).apply {
                text = "No .gguf, .litertlm, or .bin models added yet."
                textSize = 14f
                setTextColor(softColor)
                gravity = Gravity.CENTER
                setPadding(dp(16), dp(28), dp(16), dp(16))
            })
            return
        }

        val mainModel = prefs.getString(KEY_MAIN_MODEL, "")
        val mainSttModel = prefs.getString(KEY_MAIN_STT_MODEL, "")
        for (file in files) {
            modelsContainer.addView(buildModelCard(file, file.name == mainModel, file.name == mainSttModel))
        }
    }

    private fun buildModelCard(file: File, isMain: Boolean, isStt: Boolean): View {
        val cardBorder = when {
            isMain -> Color.rgb(42, 78, 54)
            isStt -> Color.rgb(46, 80, 120)
            else -> borderColor
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(16), dp(8), dp(16))
            background = pillDrawable(cardColor, cardBorder, dp(20))
        }

        val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        info.addView(TextView(this).apply {
            text = file.nameWithoutExtension
            textSize = 17.5f
            setTextColor(titleColor)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        })

        val formatLabel = when {
            file.extension.equals("litertlm", ignoreCase = true) -> "LiteRT-LM"
            file.extension.equals("bin", ignoreCase = true) -> "BIN / Whisper"
            else -> "GGUF"
        }
        info.addView(TextView(this).apply {
            text = "$formatLabel \u2022 ${formatSize(file.length())}"
            textSize = 13.5f
            setTextColor(softColor)
            setPadding(0, dp(4), 0, dp(10))
        })

        if (isMain || isStt) {
            val badgeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            if (isMain) {
                badgeRow.addView(TextView(this).apply {
                    text = "Main Chat"
                    textSize = 13f
                    setTextColor(greenColor)
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    setPadding(dp(12), dp(5), dp(12), dp(5))
                    background = pillDrawable(greenFillDark, Color.rgb(42, 78, 54), dp(999))
                }, LinearLayout.LayoutParams(wrap, wrap).apply { rightMargin = dp(8) })
            }
            if (isStt) {
                badgeRow.addView(TextView(this).apply {
                    text = "Main STT"
                    textSize = 13f
                    setTextColor(Color.rgb(138, 199, 255))
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    setPadding(dp(12), dp(5), dp(12), dp(5))
                    background = pillDrawable(Color.rgb(21, 40, 60), Color.rgb(46, 80, 120), dp(999))
                }, LinearLayout.LayoutParams(wrap, wrap))
            }
            info.addView(badgeRow, LinearLayout.LayoutParams(wrap, wrap))
        } else {
            info.addView(TextView(this).apply {
                text = "Not in use"
                textSize = 13.5f
                setTextColor(softColor)
            })
        }

        card.addView(info, LinearLayout.LayoutParams(0, wrap, 1f))

        val dotsBtn = ThreeDotsIcon(this).apply {
            setOnClickListener { showCardMenu(this, file, isMain, isStt) }
        }
        card.addView(dotsBtn, LinearLayout.LayoutParams(dp(44), dp(44)))

        return card.apply {
            layoutParams = LinearLayout.LayoutParams(match, wrap).apply { bottomMargin = dp(12) }
        }
    }

    private fun showCardMenu(anchor: View, file: File, isMain: Boolean, isStt: Boolean) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = pillDrawable(Color.rgb(30, 30, 34), Color.rgb(62, 62, 68), dp(14))
        }

        if (!isMain) {
            box.addView(menuItem("Set as Main Chat model", titleColor) {
                cardPopup?.dismiss()
                GgufEngine.unload()
                prefs.edit().putString(KEY_MAIN_MODEL, file.name).apply()
                refreshModels()
            })
        }
        if (!isStt) {
            box.addView(menuItem("Set as Main Voice-to-Text (STT)", Color.rgb(138, 199, 255)) {
                cardPopup?.dismiss()
                prefs.edit().putString(KEY_MAIN_STT_MODEL, file.name).apply()
                Toast.makeText(this, "Set as Main STT: ${file.nameWithoutExtension}", Toast.LENGTH_SHORT).show()
                refreshModels()
            })
        }
        box.addView(menuItem("Rename model", titleColor) {
            cardPopup?.dismiss()
            showRenameDialog(file, isMain, isStt)
        })
        box.addView(menuItem("Delete model", Color.rgb(242, 138, 132)) {
            cardPopup?.dismiss()
            GgufEngine.unloadIfMatches(file.name)
            if (file.delete()) {
                val ed = prefs.edit()
                if (isMain) ed.remove(KEY_MAIN_MODEL)
                if (isStt) ed.remove(KEY_MAIN_STT_MODEL)
                ed.apply()
                Toast.makeText(this, "Deleted ${file.nameWithoutExtension}", Toast.LENGTH_SHORT).show()
                refreshModels()
            }
        })

        val popup = PopupWindow(box, wrap, wrap, true)
        popup.elevation = dp(8).toFloat()
        popup.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        popup.showAsDropDown(anchor, 0, 0, Gravity.END)
        cardPopup = popup
    }

    private fun showRenameDialog(file: File, isMain: Boolean, isStt: Boolean) {
        val input = EditText(this).apply {
            setText(file.nameWithoutExtension)
            setSelection(text.length)
            setTextColor(titleColor)
            setHintTextColor(softColor)
            isSingleLine = true
            setPadding(dp(16), dp(12), dp(16), dp(12))
            background = pillDrawable(innerColor, borderColor, dp(12))
        }
        val wrapBox = FrameLayout(this).apply {
            setPadding(dp(20), dp(12), dp(20), dp(4))
            addView(input, FrameLayout.LayoutParams(match, wrap))
        }

        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Rename model")
            .setView(wrapBox)
            .setPositiveButton("Save") { _, _ ->
                val newBase = input.text.toString().trim().replace("/", "_")
                if (newBase.isEmpty()) {
                    Toast.makeText(this, "Name cannot be empty", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val newFile = File(modelsDir, "$newBase.${file.extension}")
                if (newFile.exists() && newFile.absolutePath != file.absolutePath) {
                    Toast.makeText(this, "A model with that name already exists", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                GgufEngine.unloadIfMatches(file.name)
                if (file.renameTo(newFile)) {
                    val ed = prefs.edit()
                    if (isMain) ed.putString(KEY_MAIN_MODEL, newFile.name)
                    if (isStt) ed.putString(KEY_MAIN_STT_MODEL, newFile.name)
                    ed.apply()
                    refreshModels()
                } else {
                    Toast.makeText(this, "Could not rename model", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun menuItem(label: String, color: Int, onClick: () -> Unit) = TextView(this).apply {
        text = label
        textSize = 15f
        setTextColor(color)
        setPadding(dp(20), dp(13), dp(24), dp(13))
        setOnClickListener { onClick() }
    }

    private fun formatSize(bytes: Long): String {
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1024.0) {
            String.format(Locale.US, "%.1f GB", mb / 1024.0)
        } else {
            String.format(Locale.US, "%.0f MB", mb)
        }
    }

    private fun pillDrawable(fill: Int, stroke: Int, radiusPx: Int) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = radiusPx.toFloat()
        setStroke(dp(1), stroke)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

    companion object {
        private const val REQ_PICK_MODEL = 401
        const val KEY_MAIN_MODEL = "main_model"
        const val KEY_MAIN_STT_MODEL = "main_stt_model"
    }
}

private class ModelBackIcon(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(236, 236, 240)
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val path = Path()

    init {
        isClickable = true
        isFocusable = true
        contentDescription = "Back"
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val arm = 6.5f * density
        path.reset()
        path.moveTo(cx + arm, cy)
        path.lineTo(cx - arm, cy)
        path.moveTo(cx - arm + 4.5f * density, cy - 4.5f * density)
        path.lineTo(cx - arm, cy)
        path.lineTo(cx - arm + 4.5f * density, cy + 4.5f * density)
        canvas.drawPath(path, paint)
    }
}

private class ThreeDotsIcon(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(210, 210, 218)
        style = Paint.Style.FILL
    }

    init {
        isClickable = true
        isFocusable = true
        contentDescription = "Model options"
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val r = 2f * density
        val gap = 6f * density
        canvas.drawCircle(cx, cy - gap, r, paint)
        canvas.drawCircle(cx, cy, r, paint)
        canvas.drawCircle(cx, cy + gap, r, paint)
    }
}