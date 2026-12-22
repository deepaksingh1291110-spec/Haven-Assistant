package com.haven.assistant

import android.app.Activity
import android.app.AlertDialog
import android.app.NotificationManager
import android.app.TimePickerDialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputFilter
import android.text.InputType
import android.text.format.DateFormat
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

// Phase 6: Haven-themed screen to view, add, edit and delete tasks (reminders).
class TasksActivity : Activity() {

    private val bgColor = Color.rgb(10, 10, 10)
    private val cardColor = Color.rgb(22, 22, 24)
    private val innerColor = Color.rgb(16, 16, 18)
    private val borderColor = Color.rgb(42, 42, 48)
    private val titleColor = Color.rgb(236, 236, 240)
    private val softColor = Color.rgb(142, 142, 148)
    private val greenColor = Color.rgb(110, 220, 140)
    private val greenFillDark = Color.rgb(18, 34, 24)
    private val warnFill = Color.rgb(58, 24, 24)
    private val warnBorder = Color.rgb(112, 44, 44)
    private val warnText = Color.rgb(244, 184, 180)
    private val deleteColor = Color.rgb(242, 138, 132)

    private val match = ViewGroup.LayoutParams.MATCH_PARENT
    private val wrap = ViewGroup.LayoutParams.WRAP_CONTENT

    // Calendar day numbers (Sunday = 1) in the order people read a week: Monday first.
    private val dayOrder = listOf(2, 3, 4, 5, 6, 7, 1)
    private val dayNames = mapOf(
        2 to "Mon", 3 to "Tue", 4 to "Wed", 5 to "Thu", 6 to "Fri", 7 to "Sat", 1 to "Sun"
    )

    private enum class State { ACTIVE, MISSED, DONE }

    private lateinit var warningBanner: TextView
    private lateinit var listContainer: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bgColor)
        }
        root.addView(buildTopBar(), LinearLayout.LayoutParams(match, wrap))

        warningBanner = TextView(this).apply {
            textSize = 13f
            setTextColor(warnText)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = pillDrawable(warnFill, warnBorder, dp(12))
            visibility = View.GONE
        }
        listContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(24))
        }
        body.addView(warningBanner, LinearLayout.LayoutParams(match, wrap).apply { bottomMargin = dp(14) })
        body.addView(listContainer, LinearLayout.LayoutParams(match, wrap))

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
    }

    // Tapping a reminder opens this screen, so it also silences a reminder that is still buzzing.
    override fun onResume() {
        super.onResume()
        TaskReceiver.stopVibration(this)
        refresh()
    }

    private fun buildTopBar(): View {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(10), dp(16), dp(10))
        }
        val back = TasksBackIcon(this).apply { setOnClickListener { finish() } }
        bar.addView(back, LinearLayout.LayoutParams(dp(44), dp(44)))

        bar.addView(
            label("Tasks", 22f, titleColor, bold = true),
            LinearLayout.LayoutParams(0, wrap, 1f).apply { leftMargin = dp(6) }
        )

        val addBtn = TextView(this).apply {
            text = "+  Add task"
            textSize = 14f
            setTextColor(Color.rgb(10, 14, 12))
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(dp(16), dp(10), dp(16), dp(10))
            background = pillDrawable(greenColor, greenColor, dp(999))
            setOnClickListener { showTaskDialog(null) }
        }
        bar.addView(addBtn, LinearLayout.LayoutParams(wrap, wrap))
        return bar
    }

    private fun refresh() {
        renderWarnings()
        listContainer.removeAllViews()

        val now = System.currentTimeMillis()
        val tasks = TaskStore.all(this).sortedWith(
            compareBy<Task>(
                { stateOf(it, now).ordinal },
                { TaskScheduler.nextTriggerMillis(it, now) ?: it.createdAt }
            )
        )
        if (tasks.isEmpty()) {
            listContainer.addView(label(
                "No tasks yet.\n\nTap \"+ Add task\", or type in chat:\n\"remind me to drink water in 10 minutes\"",
                14.5f, softColor
            ).apply {
                gravity = Gravity.CENTER
                setPadding(dp(16), dp(36), dp(16), dp(16))
            })
            return
        }
        tasks.forEach { listContainer.addView(buildTaskCard(it, now)) }
    }

    // Warns about each thing that would silently stop reminders, since the user otherwise sees nothing.
    private fun renderWarnings() {
        val issues = mutableListOf<String>()
        if (!Prefs.isEnabled(this)) {
            issues.add("The assistant is switched off, so reminders will not show. Turn it on in Settings > Tools.")
        }
        if (!getSystemService(NotificationManager::class.java).areNotificationsEnabled()) {
            issues.add("Notifications are off for Haven, so reminders cannot show.")
        }
        if (!TaskScheduler.canScheduleExact(this)) {
            issues.add("Android only allows approximate alarms, so reminders may be late.")
        }
        warningBanner.visibility = if (issues.isEmpty()) View.GONE else View.VISIBLE
        warningBanner.text = issues.joinToString("\n\n") { "\u26A0  $it" }
    }

    private fun stateOf(task: Task, now: Long): State = when {
        task.done -> State.DONE
        TaskScheduler.nextTriggerMillis(task, now) != null -> State.ACTIVE
        else -> State.MISSED
    }

    private fun buildTaskCard(task: Task, now: Long): View {
        val state = stateOf(task, now)
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = pillDrawable(cardColor, borderColor, dp(20))
            alpha = if (state == State.DONE) 0.6f else 1f
        }
        card.setOnClickListener { showTaskDialog(task) }

        card.addView(label(task.title.ifBlank { "Reminder" }, 17f, titleColor, bold = true))
        card.addView(label(describeRepeat(task), 13.5f, softColor).apply {
            setPadding(0, dp(4), 0, dp(6))
        })

        val next = TaskScheduler.nextTriggerMillis(task, now)
        val (statusText, statusColor) = when {
            state == State.DONE -> "Done" to softColor
            state == State.MISSED -> "Missed" to warnText
            task.snoozeUntilMillis > now -> "Snoozed until ${formatWhen(task.snoozeUntilMillis)}" to greenColor
            else -> "Next: ${formatWhen(next ?: now)}" to greenColor
        }
        card.addView(label(statusText, 14f, statusColor, bold = true))

        card.layoutParams = LinearLayout.LayoutParams(match, wrap).apply { bottomMargin = dp(12) }
        return card
    }

    // One dialog for both add and edit; the Save click is re-wired after show() so mistakes keep it open.
    private fun showTaskDialog(existing: Task?) {
        var hour = existing?.hour ?: ((Calendar.getInstance().get(Calendar.HOUR_OF_DAY) + 1) % 24)
        var minute = existing?.minute ?: 0
        var repeat = existing?.repeat ?: TaskStore.REPEAT_NONE
        val days = (existing?.days ?: emptyList()).toMutableSet()

        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
        }

        val titleInput = EditText(this).apply {
            setText(existing?.title.orEmpty())
            hint = "What should I remind you?"
            setHintTextColor(softColor)
            setTextColor(titleColor)
            textSize = 15.5f
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            filters = arrayOf(InputFilter.LengthFilter(80))
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = pillDrawable(innerColor, borderColor, dp(12))
        }
        form.addView(titleInput, LinearLayout.LayoutParams(match, wrap))

        form.addView(label("Time", 13f, softColor).apply { setPadding(0, dp(16), 0, dp(6)) })
        val timeBtn = TextView(this).apply {
            textSize = 22f
            gravity = Gravity.CENTER
            setTextColor(greenColor)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(0, dp(12), 0, dp(12))
            background = pillDrawable(innerColor, borderColor, dp(12))
        }
        fun updateTimeText() {
            timeBtn.text = clockText(hour, minute)
        }
        updateTimeText()
        timeBtn.setOnClickListener {
            TimePickerDialog(
                this,
                android.R.style.Theme_DeviceDefault_Dialog_Alert,
                { _, h, m ->
                    hour = h
                    minute = m
                    updateTimeText()
                },
                hour, minute, DateFormat.is24HourFormat(this)
            ).show()
        }
        form.addView(timeBtn, LinearLayout.LayoutParams(match, wrap))

        form.addView(label("Repeat", 13f, softColor).apply { setPadding(0, dp(16), 0, dp(6)) })
        val repeatOptions = listOf(
            "Once" to TaskStore.REPEAT_NONE,
            "Daily" to TaskStore.REPEAT_DAILY,
            "Weekly" to TaskStore.REPEAT_WEEKLY
        )
        val repeatRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val repeatPills = mutableListOf<TextView>()
        val hint = label("", 12.5f, softColor).apply { setPadding(0, dp(8), 0, 0) }
        val dayRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(10), 0, 0)
        }

        fun refreshRepeatUi() {
            repeatPills.forEachIndexed { i, tv -> styleSelectPill(tv, repeatOptions[i].second == repeat) }
            dayRow.visibility = if (repeat == TaskStore.REPEAT_WEEKLY) View.VISIBLE else View.GONE
            hint.text = when (repeat) {
                TaskStore.REPEAT_DAILY -> "Rings every day at this time."
                TaskStore.REPEAT_WEEKLY -> "Rings on the days you pick."
                else -> "Rings once, the next time the clock shows this time."
            }
        }

        repeatOptions.forEachIndexed { i, (name, value) ->
            val pill = TextView(this).apply {
                text = name
                textSize = 14.5f
                gravity = Gravity.CENTER
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setPadding(0, dp(10), 0, dp(10))
            }
            pill.setOnClickListener {
                repeat = value
                refreshRepeatUi()
            }
            repeatPills.add(pill)
            repeatRow.addView(pill, LinearLayout.LayoutParams(0, wrap, 1f).apply {
                if (i < repeatOptions.lastIndex) rightMargin = dp(8)
            })
        }
        form.addView(repeatRow, LinearLayout.LayoutParams(match, wrap))
        form.addView(dayRow, LinearLayout.LayoutParams(match, wrap))
        form.addView(hint, LinearLayout.LayoutParams(match, wrap))

        dayOrder.forEachIndexed { i, d ->
            val chip = TextView(this).apply {
                text = dayNames.getValue(d).take(2)
                textSize = 13f
                gravity = Gravity.CENTER
                setPadding(0, dp(10), 0, dp(10))
            }
            styleSelectPill(chip, d in days)
            chip.setOnClickListener {
                if (d in days) days.remove(d) else days.add(d)
                styleSelectPill(chip, d in days)
            }
            dayRow.addView(chip, LinearLayout.LayoutParams(0, wrap, 1f).apply {
                if (i < dayOrder.lastIndex) rightMargin = dp(4)
            })
        }
        refreshRepeatUi()

        val builder = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(if (existing == null) "New task" else "Edit task")
            .setView(ScrollView(this).apply { addView(form) })
            .setPositiveButton("Save", null)
            .setNegativeButton("Cancel", null)
        if (existing != null) builder.setNeutralButton("Delete", null)

        val dialog = builder.create()
        val keyboard = if (existing == null) WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE else 0
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or keyboard)
        dialog.show()

        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.apply {
            setTextColor(greenColor)
            setOnClickListener {
                val title = titleInput.text.toString().trim()
                if (title.isEmpty()) {
                    toast("Please type what to remind you.")
                    return@setOnClickListener
                }
                if (repeat == TaskStore.REPEAT_WEEKLY && days.isEmpty()) {
                    toast("Pick at least one day.")
                    return@setOnClickListener
                }
                saveTask(existing, title, hour, minute, repeat, days.toList().sorted())
                dialog.dismiss()
            }
        }
        if (existing != null) {
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL)?.apply {
                setTextColor(deleteColor)
                setOnClickListener { confirmDelete(existing, dialog) }
            }
        }
    }

    // Editing always re-arms the task (not done, no snooze), because the user just chose a new time.
    private fun saveTask(existing: Task?, title: String, hour: Int, minute: Int, repeat: String, days: List<Int>) {
        val now = System.currentTimeMillis()
        val keepsOldTime = existing != null &&
            existing.repeat == TaskStore.REPEAT_NONE &&
            existing.hour == hour && existing.minute == minute &&
            existing.onceAtMillis > now
        val onceAt = when {
            repeat != TaskStore.REPEAT_NONE -> 0L
            keepsOldTime -> existing?.onceAtMillis ?: nextOccurrence(hour, minute)
            else -> nextOccurrence(hour, minute)
        }
        val task = Task(
            id = existing?.id ?: TaskStore.newId(),
            title = title,
            hour = hour,
            minute = minute,
            repeat = repeat,
            days = if (repeat == TaskStore.REPEAT_WEEKLY) days else emptyList(),
            onceAtMillis = onceAt,
            createdBy = existing?.createdBy ?: "owner",
            createdAt = existing?.createdAt ?: now
        )
        TaskStore.save(this, task)
        val exact = TaskScheduler.schedule(this, task)
        CommandLog.add(this, "", "user", "task saved: $title", if (exact) "ok" else "ok (approximate alarm)")
        if (!exact) toast("Android allowed only an approximate alarm. Reminders may be a little late.", long = true)
        refresh()
    }

    private fun confirmDelete(task: Task, parentDialog: AlertDialog) {
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Delete task?")
            .setMessage("\"${task.title}\" will be removed.")
            .setPositiveButton("Delete") { _, _ ->
                TaskScheduler.cancel(this, task.id)
                TaskStore.delete(this, task.id)
                CommandLog.add(this, "", "user", "task deleted: ${task.title}", "ok")
                parentDialog.dismiss()
                refresh()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // Reuses the scheduler's daily rule so "once" and "daily" can never disagree about the next time.
    private fun nextOccurrence(hour: Int, minute: Int): Long {
        val probe = Task(id = "", title = "", hour = hour, minute = minute, repeat = TaskStore.REPEAT_DAILY)
        return TaskScheduler.nextTriggerMillis(probe) ?: System.currentTimeMillis()
    }

    private fun describeRepeat(task: Task): String {
        val clock = clockText(task.hour, task.minute)
        return when (task.repeat) {
            TaskStore.REPEAT_DAILY -> "Every day \u2022 $clock"
            TaskStore.REPEAT_WEEKLY -> {
                val names = dayOrder.filter { it in task.days }.joinToString(", ") { dayNames.getValue(it) }
                "Every $names \u2022 $clock"
            }
            else -> "Once \u2022 $clock"
        }
    }

    // Follows the phone's 12/24-hour setting so times look the way the user expects.
    private fun clockText(hour: Int, minute: Int): String {
        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
        }
        return SimpleDateFormat(clockPattern(), Locale.getDefault()).format(cal.time)
    }

    private fun clockPattern(): String = if (DateFormat.is24HourFormat(this)) "HH:mm" else "h:mm a"

    private fun formatWhen(millis: Long): String {
        val clock = SimpleDateFormat(clockPattern(), Locale.getDefault()).format(Date(millis))
        val dayDiff = ((startOfDay(millis) - startOfDay(System.currentTimeMillis())) / 86_400_000.0).roundToInt()
        return when (dayDiff) {
            0 -> "Today $clock"
            1 -> "Tomorrow $clock"
            else -> SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(Date(millis)) + " $clock"
        }
    }

    // Rounding the day gap (not truncating) keeps daylight-saving days of 23 or 25 hours correct.
    private fun startOfDay(millis: Long): Long = Calendar.getInstance().apply {
        timeInMillis = millis
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    private fun styleSelectPill(tv: TextView, selected: Boolean) {
        if (selected) {
            tv.setTextColor(greenColor)
            tv.background = pillDrawable(greenFillDark, greenColor, dp(14))
        } else {
            tv.setTextColor(titleColor)
            tv.background = pillDrawable(innerColor, borderColor, dp(14))
        }
    }

    private fun toast(message: String, long: Boolean = false) {
        Toast.makeText(this, message, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
    }

    private fun label(text: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        this.text = text
        textSize = size
        setTextColor(color)
        if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    private fun pillDrawable(fill: Int, stroke: Int, radiusPx: Int) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = radiusPx.toFloat()
        setStroke(dp(1), stroke)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()
}

private class TasksBackIcon(context: Context) : View(context) {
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
