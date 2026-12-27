package com.haven.assistant.accessibility

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import com.haven.assistant.core.config.AssistantPrefs
import com.haven.assistant.tools.safety.SafetyGate

/** The outcome of one step, with words to show the user. */
data class ActResult(val ok: Boolean, val message: String)

/**
 * Does one step on the screen. The checks run again before every step, because the
 * screen may have changed since it was read.
 */
class ScreenActions(
    private val service: AccessibilityService,
    private val permit: ActionPermit,
    /** Package names the user ticked. */
    private val allowedApps: Set<String>,
) {

    fun tap(item: ScreenItem): ActResult {
        refuseTouch(item)?.let { return it }
        return if (item.node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            ActResult(true, "Tapped ${item.title.take(40)}.")
        } else {
            fail("Could not tap ${item.title.take(40)}.")
        }
    }

    /** Checked like a tap. Buttons in the menu it opens are checked when tapped. */
    fun longPress(item: ScreenItem): ActResult {
        refuseTouch(item)?.let { return it }
        return if (item.node.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)) {
            ActResult(true, "Long pressed ${item.title.take(40)}.")
        } else {
            fail("Could not long press ${item.title.take(40)}.")
        }
    }

    private fun refuseTouch(item: ScreenItem): ActResult? {
        blocked(item.node)?.let { return it }
        // A chat row of the asked person may hold any message text, so it is not judged by it.
        val isPersonRow = permit.isSamePerson(item.title)
        if (!isPersonRow) {
            permit.blockedReason(item.label)?.let { return fail(it) }
            if (permit.person != null && isSendButton(item.title) && !isPersonChatOpen()) {
                return wrongChat()
            }
        }
        if (!permit.allows(ScreenAct.TAP)) return fail(permit.refusal ?: "Tapping is not allowed.")
        return null
    }

    fun type(item: ScreenItem, text: String): ActResult {
        blocked(item.node)?.let { return it }
        if (!permit.allows(ScreenAct.TYPE)) {
            return fail(permit.refusal ?: "Your command did not ask to type.")
        }
        if (item.kind != ItemKind.INPUT) return fail("That is not a text box.")
        if (ScreenSafety.isSecretField(item.node.isPassword, item.label)) {
            return fail("Password and PIN fields are always blocked.")
        }
        // Only the user's own words may be typed: the message, or the name to search for.
        val expected = listOfNotNull(permit.message, permit.person)
        if (expected.isNotEmpty() && text !in expected) {
            return fail("That is not the text you asked for.")
        }
        if (permit.person != null && text != permit.person && !isPersonChatOpen()) {
            return wrongChat()
        }

        val arguments = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        return if (item.node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments)) {
            ActResult(true, "Typed the text.")
        } else {
            fail("Could not type there.")
        }
    }

    fun scroll(snapshot: ScreenSnapshot, down: Boolean): ActResult {
        val node = snapshot.scrollable ?: return fail("Nothing here can scroll.")
        blocked(node)?.let { return it }
        if (!permit.allows(ScreenAct.SCROLL)) return fail(permit.refusal ?: "Scrolling is not allowed.")
        val action = if (down) {
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        } else {
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        }
        return if (node.performAction(action)) {
            ActResult(true, if (down) "Scrolled down." else "Scrolled up.")
        } else {
            fail("Cannot scroll further.")
        }
    }

    /** "left" and "right" move sideways. "up" and "down" work like [scroll] above. */
    fun scroll(snapshot: ScreenSnapshot, direction: String): ActResult {
        when (direction) {
            "up" -> return scroll(snapshot, down = false)
            "down" -> return scroll(snapshot, down = true)
            "left", "right" -> Unit
            else -> return fail("Unknown scroll direction.")
        }
        val node = snapshot.scrollable ?: return fail("Nothing here can scroll.")
        blocked(node)?.let { return it }
        if (!permit.allows(ScreenAct.SCROLL)) return fail(permit.refusal ?: "Scrolling is not allowed.")

        val sideways = if (direction == "right") {
            AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_RIGHT
        } else {
            AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_LEFT
        }
        // Some lists only know "forward" and "backward".
        val fallback = if (direction == "right") {
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        } else {
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        }
        return if (node.performAction(sideways.id) || node.performAction(fallback)) {
            ActResult(true, "Scrolled $direction.")
        } else {
            fail("Cannot scroll further.")
        }
    }

    /** Going Home needs the same permission as going back. */
    fun home(): ActResult {
        val root = service.rootInActiveWindow ?: return fail("I cannot see the screen.")
        blocked(root)?.let { return it }
        if (!permit.allows(ScreenAct.BACK)) return fail(permit.refusal ?: "Going Home is not allowed.")
        return if (service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)) {
            ActResult(true, "Went to the Home screen.")
        } else {
            fail("Could not go Home.")
        }
    }

    fun back(): ActResult {
        val root = service.rootInActiveWindow ?: return fail("I cannot see the screen.")
        blocked(root)?.let { return it }
        if (!permit.allows(ScreenAct.BACK)) return fail(permit.refusal ?: "Going back is not allowed.")
        return if (service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)) {
            ActResult(true, "Went back.")
        } else {
            fail("Could not go back.")
        }
    }

    /** Returns a failure if nothing may be done right now, or null. */
    private fun blocked(node: AccessibilityNodeInfo): ActResult? {
        if (!AssistantPrefs(service).isEnabled) return fail("Assistant is switched off.")
        if (SafetyGate.isLocked(service)) return fail("Unlock your phone first.")
        permit.refusal?.let { return fail(it) }
        val root = service.rootInActiveWindow ?: return fail("I cannot see the screen.")
        val app = root.packageName?.toString() ?: return fail("I cannot tell which app is open.")
        ScreenSafety.appBlockReason(service, app, allowedApps)?.let { return fail(it) }
        if (!node.refresh() || node.packageName?.toString() != app) {
            return fail("The screen changed, so I stopped.")
        }
        if (ScreenReader.read(root).isPaymentScreen) return fail("This is a payment screen.")
        return null
    }

    /** True when the chat header at the top of the screen shows the asked person. */
    private fun isPersonChatOpen(): Boolean {
        val root = service.rootInActiveWindow ?: return false
        val headerEnd = (service.resources.displayMetrics.heightPixels * HEADER_PART).toInt()
        val bounds = Rect()

        fun search(node: AccessibilityNodeInfo, depth: Int): Boolean {
            node.getBoundsInScreen(bounds)
            if (node.isVisibleToUser && !node.isEditable && bounds.top < headerEnd) {
                val text = node.text?.toString().orEmpty()
                if (text.isNotEmpty() && permit.isSamePerson(text)) return true
            }
            if (depth >= MAX_DEPTH) return false
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                if (search(child, depth + 1)) return true
            }
            return false
        }
        return search(root, 0)
    }

    private fun isSendButton(title: String): Boolean {
        val text = title.trim().lowercase()
        return text == "send" || text.startsWith("send ") || text == "भेजें"
    }

    private fun wrongChat(): ActResult =
        fail("The open chat is not ${permit.person}, so nothing was sent.")

    private fun fail(message: String) = ActResult(false, message)

    private companion object {
        const val HEADER_PART = 0.14f
        const val MAX_DEPTH = 40
    }
}
