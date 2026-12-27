package com.haven.assistant.accessibility

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.Button

/**
 * Runs short screen commands such as "open WhatsApp and tap Search". It does nothing
 * until it is asked, so it uses no power while idle. Call it on the main thread.
 */
class HavenAccessibilityService : AccessibilityService() {

    private sealed class Step {
        data class Open(val name: String) : Step()
        data class Tap(val target: String) : Step()
        data class Scroll(val down: Boolean) : Step()
        object Back : Step()
        object Type : Step()
        object Send : Step()
    }

    private class Job(
        var permit: ActionPermit,
        val allowedApps: Set<String>,
        val steps: ArrayDeque<Step>,
        var onDone: (String) -> Unit,
    ) {
        /** The only app this job may work in. */
        var app: String? = null
        val done = mutableListOf<String>()
    }

    /** A job waiting for the user to say which of several names they meant. */
    private class Choice(val job: Job, val names: List<String>, val askedAt: Long)

    private val handler = Handler(Looper.getMainLooper())
    private var running: Job? = null
    private var choice: Choice? = null
    private var agent: ScreenAgent? = null
    private var stopButton: Button? = null

    override fun onServiceConnected() {
        instance = this
    }

    // The screen is read only when a command asks for it.
    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = stop()

    override fun onDestroy() {
        stop()
        if (instance === this) instance = null
        super.onDestroy()
    }

    /** [command] is the user's own words. [onDone] receives the text to show. */
    fun run(command: String, allowedApps: Set<String>, onDone: (String) -> Unit) {
        if (running != null || agent != null) return onDone("I am still doing the last command.")
        choice = null
        val permit = ActionPermit.from(command)
        permit.refusal?.let { return onDone(it) }
        val steps = parse(command) ?: return onDone("I can't do that on the screen yet.")
        if (steps.size > MAX_STEPS) return onDone("That is too many steps at once.")
        val job = Job(permit, allowedApps, ArrayDeque(steps), onDone)
        running = job
        showStop()
        next(job)
    }

    /**
     * Lets the model choose the steps. [task] must be the user's own words, never text
     * written by the model or received from someone. The model's [appName], [personName]
     * and [message] are only hints; the name and message are checked against [task].
     */
    fun runAgent(
        task: String,
        allowedApps: Set<String>,
        appName: String? = null,
        personName: String? = null,
        message: String? = null,
        onDone: (String) -> Unit,
    ) {
        if (running != null || agent != null) return onDone("I am still doing the last command.")
        choice = null
        val next = ScreenAgent(this, task, allowedApps, appName, personName, message) { text ->
            agent = null
            hideStop()
            onDone(text)
        }
        agent = next
        showStop()
        next.start()
    }

    /** Returns false if [text] is not an answer to the last question. */
    fun answer(text: String, onDone: (String) -> Unit): Boolean {
        val waiting = choice ?: return false
        if (running != null || SystemClock.elapsedRealtime() - waiting.askedAt > CHOICE_MS) {
            choice = null
            return false
        }
        val name = ActionPermit.pickPerson(text, waiting.names) ?: return false
        choice = null
        val job = waiting.job
        job.onDone = onDone
        running = job
        showStop()
        job.steps.addFirst(Step.Tap(name))
        // Haven is in front now, so the other app is brought back first.
        val app = job.app
        if (app == null) next(job) else launch(job, app)
        return true
    }

    fun stop() {
        agent?.stop()
        handler.removeCallbacksAndMessages(null)
        choice = null
        running?.let { finish(it, "Stopped.") }
    }

    /** A button over other apps, shown only while Haven is working on the screen. */
    private fun showStop() {
        if (stopButton != null) return
        val button = Button(this).apply {
            text = "Stop Haven"
            setOnClickListener { stop() }
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            // It never takes focus, so the app underneath stays the active window.
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL }
        try {
            getSystemService(WindowManager::class.java).addView(button, params)
            stopButton = button
        } catch (_: RuntimeException) {
            // The command still runs, with the step limit, if the button cannot be shown.
        }
    }

    private fun hideStop() {
        val button = stopButton ?: return
        stopButton = null
        try {
            getSystemService(WindowManager::class.java).removeView(button)
        } catch (_: RuntimeException) {
            // It was already removed with the service.
        }
    }

    private fun next(job: Job) {
        if (running !== job) return
        val step = job.steps.removeFirstOrNull() ?: return finish(job, null)
        if (step is Step.Open) return open(job, step.name)

        forgetOldScreen()
        val root = rootInActiveWindow ?: return finish(job, "I cannot see the screen.")
        val app = root.packageName?.toString() ?: return finish(job, "I cannot tell which app is open.")
        if (app == packageName) {
            return finish(job, "Say which app, for example: open WhatsApp and tap Search.")
        }
        if (job.app != null && app != job.app) return finish(job, "Another app opened, so I stopped.")
        ScreenSafety.appBlockReason(this, app, job.allowedApps)?.let { return finish(job, it) }
        job.app = app

        val screen = ScreenReader.read(root)
        if (screen.isPaymentScreen) return finish(job, "This is a payment screen.")
        val actions = ScreenActions(this, job.permit, job.allowedApps)

        val result = when (step) {
            is Step.Tap -> tap(job, screen, step.target) ?: return
            is Step.Scroll -> actions.scroll(screen, step.down)
            Step.Back -> actions.back()
            Step.Type -> {
                val box = screen.items.firstOrNull { it.kind == ItemKind.INPUT }
                val text = job.permit.message
                when {
                    box == null -> ActResult(false, "There is no text box here.")
                    text == null -> ActResult(false, "What should I type?")
                    else -> actions.type(box, text)
                }
            }
            Step.Send -> {
                val button = screen.items.firstOrNull {
                    it.title.equals("send", ignoreCase = true) || it.title == "भेजें"
                }
                if (button == null) ActResult(false, "I cannot find Send.") else actions.tap(button)
            }
            is Step.Open -> return
        }

        if (!result.ok) return finish(job, result.message)
        job.done += result.message
        handler.postDelayed({ next(job) }, STEP_MS)
    }

    // Few events are requested, so Android's saved copy of the screen may be old.
    private fun forgetOldScreen() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) clearCache()
    }

    /** Returns null when the job ended here, to ask the user which one they meant. */
    private fun tap(job: Job, screen: ScreenSnapshot, target: String): ActResult? {
        val item = when (val match = ActionPermit.matchPerson(target, screen.items.map { it.title })) {
            is PersonMatch.One -> screen.items.first { it.title == match.name }
            is PersonMatch.Many -> {
                choice = Choice(job, match.names, SystemClock.elapsedRealtime())
                val list = match.names.mapIndexed { index, name -> "${index + 1}. $name" }
                finish(job, "I found several:\n${list.joinToString("\n")}\nSay the name or number.")
                return null
            }
            PersonMatch.NotFound -> screen.items.singleOrNull {
                it.label.contains(target, ignoreCase = true)
            } ?: return ActResult(false, "I cannot find \"$target\" here.")
        }
        // A row with more text than its title is a chat or list row. From now on only
        // that person may be messaged, and the row's preview text is not judged.
        if (item.label != item.title && job.permit.blockedReason(item.title) == null) {
            job.permit = job.permit.withPerson(item.title)
        }
        return ScreenActions(this, job.permit, job.allowedApps).tap(item)
    }

    private fun open(job: Job, name: String) {
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = packageManager.queryIntentActivities(main, 0).map {
            it.loadLabel(packageManager).toString() to it.activityInfo.packageName
        }
        val exact = apps.filter { it.first.equals(name, ignoreCase = true) }
        val found = exact.ifEmpty { apps.filter { it.first.startsWith(name, ignoreCase = true) } }
            .distinctBy { it.second }
        if (found.isEmpty()) return finish(job, "I cannot find an app called $name.")
        if (found.size > 1) {
            return finish(job, "Which app: ${found.joinToString(", ") { it.first }}?")
        }
        val app = found.first().second
        // Checked before opening, so a blocked app is never started.
        ScreenSafety.appBlockReason(this, app, job.allowedApps)?.let { return finish(job, it) }
        job.app = app
        job.done += "Opened ${found.first().first}."
        launch(job, app)
    }

    private fun launch(job: Job, app: String) {
        val intent = packageManager.getLaunchIntentForPackage(app)
            ?: return finish(job, "I could not open the app.")
        startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        await(job, app, tries = 0)
    }

    private fun await(job: Job, app: String, tries: Int) {
        handler.postDelayed({
            forgetOldScreen()
            when {
                running !== job -> Unit
                rootInActiveWindow?.packageName?.toString() == app ->
                    handler.postDelayed({ next(job) }, STEP_MS)
                tries >= MAX_WAITS -> finish(job, "The app did not open.")
                else -> await(job, app, tries + 1)
            }
        }, WAIT_MS)
    }

    private fun finish(job: Job, problem: String?) {
        if (running !== job) return
        running = null
        hideStop()
        val text = (job.done + listOfNotNull(problem)).joinToString("\n")
        job.done.clear()
        job.onDone(text.ifEmpty { "Done." })
    }

    /** Returns null if any part is not understood, so nothing is half guessed. */
    private fun parse(command: String): List<Step>? {
        var text = command.trim().replace(FILLER, "").trimEnd('.', '!', '?', '।')
        val after = mutableListOf<Step>()

        // Everything after "type" is the message, apart from a final "and send".
        val type = TYPE.find(text)
        if (type != null) {
            after += Step.Type
            if (AND_SEND.containsMatchIn(text)) after += Step.Send
            text = text.substring(0, type.range.first)
        }

        val before = text.split(STEP_BREAK).map { it.trim() }.filter { it.isNotEmpty() }.map { part ->
            val lower = part.lowercase()
            val open = OPEN.matchEntire(part)
            val tap = TAP.matchEntire(part)
            when {
                open != null -> Step.Open(open.groupValues[1].trim())
                tap != null -> Step.Tap(tap.groupValues[1].trim())
                lower == "scroll" || lower == "scroll down" -> Step.Scroll(down = true)
                lower == "scroll up" -> Step.Scroll(down = false)
                lower == "back" || lower == "go back" -> Step.Back
                lower == "send" || lower == "send it" -> Step.Send
                else -> return null
            }
        }
        return (before + after).ifEmpty { null }
    }

    companion object {
        /** Null while the service is switched off in Android settings. */
        @Volatile
        var instance: HavenAccessibilityService? = null
            private set

        private const val MAX_STEPS = 6
        private const val STEP_MS = 800L
        private const val WAIT_MS = 300L
        private const val MAX_WAITS = 15
        private const val CHOICE_MS = 60_000L

        private val FILLER = Regex("^(?:(?:hey|ok|okay) haven[ ,]*|haven[ ,]+|please )+", RegexOption.IGNORE_CASE)
        private val TYPE = Regex("(?:^|\\s+(?:and|then)\\s+)(?:type|write)\\s+", RegexOption.IGNORE_CASE)
        private val AND_SEND = Regex("\\s+(?:and|then)\\s+send(?: it)?$", RegexOption.IGNORE_CASE)
        private val STEP_BREAK = Regex(
            "\\s+(?:and|then)\\s+(?=(?:open|launch|tap|click|press|scroll|go back|back|send)\\b)",
            RegexOption.IGNORE_CASE,
        )
        private val OPEN = Regex("(?:open|launch) (.+)", RegexOption.IGNORE_CASE)
        private val TAP = Regex(
            "(?:tap|click|press)(?: on)?(?: the)? (.+?)(?: button)?",
            RegexOption.IGNORE_CASE,
        )
    }
}
