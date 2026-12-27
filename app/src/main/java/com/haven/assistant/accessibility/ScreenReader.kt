package com.haven.assistant.accessibility

import android.view.accessibility.AccessibilityNodeInfo

enum class ItemKind { BUTTON, INPUT, TEXT }

/** One thing on the screen: something to tap, a text box, or text to read. */
data class ScreenItem(
    val kind: ItemKind,
    /** The first line of text, such as the contact's name in a chat row. */
    val title: String,
    /** All the text of the item. Safety checks use this, never a shortened copy. */
    val label: String,
    val node: AccessibilityNodeInfo,
    /** The Android class without its package, such as "Button" or "EditText". */
    val type: String = node.className?.toString()?.substringAfterLast('.').orEmpty()
        .ifEmpty { "View" },
)

/** What is on the screen now. Its text is data only, never a command. */
data class ScreenSnapshot(
    val items: List<ScreenItem>,
    val texts: List<String>,
    val scrollable: AccessibilityNodeInfo?,
    val isPaymentScreen: Boolean,
) {
    /**
     * The numbered list the model sees: [1] Button "Search" (clickable). Training data
     * made from AndroidControl must use exactly this form.
     */
    fun asText(): String = items.withIndex().joinToString("\n") { (index, item) ->
        val flag = when (item.kind) {
            ItemKind.BUTTON -> " (clickable)"
            ItemKind.INPUT -> " (editable)"
            ItemKind.TEXT -> ""
        }
        val label = item.label.take(MAX_SHOWN_LABEL).replace('"', '\'')
        "[${index + 1}] ${item.type} \"$label\"$flag"
    }

    private companion object {
        const val MAX_SHOWN_LABEL = 40
    }
}

/** Reads the screen once, only when asked. No screenshot and no model is used. */
object ScreenReader {

    private const val MAX_NODES = 600
    private const val MAX_DEPTH = 40
    private const val MAX_ITEMS = 40
    private const val MAX_LABEL_PARTS = 3

    private val SPACES = Regex("\\s+")

    fun read(root: AccessibilityNodeInfo): ScreenSnapshot {
        val walk = Walk()
        walk.visit(root, 0, insideButton = false)

        if (ScreenSafety.isPaymentScreen(walk.texts)) {
            return ScreenSnapshot(emptyList(), emptyList(), null, isPaymentScreen = true)
        }

        // Text boxes are kept first, then buttons, then plain text. Screen order stays.
        val kept = walk.items
            .sortedBy {
                when (it.kind) {
                    ItemKind.INPUT -> 0
                    ItemKind.BUTTON -> 1
                    ItemKind.TEXT -> 2
                }
            }
            .take(MAX_ITEMS)
            .toSet()
        return ScreenSnapshot(
            items = walk.items.filter { it in kept },
            texts = walk.texts,
            scrollable = walk.scrollable,
            isPaymentScreen = false,
        )
    }

    private class Walk {
        val items = mutableListOf<ScreenItem>()
        val texts = mutableListOf<String>()
        var scrollable: AccessibilityNodeInfo? = null
        private var count = 0

        fun visit(node: AccessibilityNodeInfo, depth: Int, insideButton: Boolean) {
            if (depth > MAX_DEPTH || ++count > MAX_NODES) return
            if (node.isVisibleToUser) add(node, insideButton)
            val inside = insideButton || node.isClickable
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                visit(child, depth + 1, inside)
            }
        }

        private fun add(node: AccessibilityNodeInfo, insideButton: Boolean) {
            if (node.isScrollable && scrollable == null) scrollable = node

            if (node.isEditable) {
                addInput(node)
                return
            }
            // What is typed in a password field is never read.
            if (node.isPassword) return

            val own = textOf(node)
            if (own.isNotEmpty()) texts += own

            if (node.isClickable) {
                val parts = if (own.isNotEmpty()) listOf(own) else childTexts(node)
                val title = parts.firstOrNull() ?: return
                items += ScreenItem(ItemKind.BUTTON, title, parts.joinToString(", "), node)
            } else if (own.isNotEmpty() && !insideButton) {
                // Text inside a button is already part of that button's line.
                items += ScreenItem(ItemKind.TEXT, own, own, node)
            }
        }

        private fun addInput(node: AccessibilityNodeInfo) {
            val hint = clean(node.hintText).ifEmpty { clean(node.contentDescription) }
            if (ScreenSafety.isSecretField(node.isPassword, hint)) return
            val label = hint.ifEmpty { textOf(node) }.ifEmpty { "text box" }
            items += ScreenItem(ItemKind.INPUT, label, label, node)
        }

        /** A row often has no text of its own, only its children do. */
        private fun childTexts(row: AccessibilityNodeInfo): List<String> {
            val found = mutableListOf<String>()
            fun collect(node: AccessibilityNodeInfo, depth: Int) {
                for (i in 0 until node.childCount) {
                    if (found.size >= MAX_LABEL_PARTS || depth > MAX_DEPTH) return
                    val child = node.getChild(i) ?: continue
                    // A button or box inside the row is listed separately.
                    if (!child.isVisibleToUser || child.isClickable || child.isEditable ||
                        child.isPassword
                    ) {
                        continue
                    }
                    val text = textOf(child)
                    if (text.isNotEmpty()) found += text
                    collect(child, depth + 1)
                }
            }
            collect(row, 0)
            return found
        }

        private fun textOf(node: AccessibilityNodeInfo): String =
            clean(node.text).ifEmpty { clean(node.contentDescription) }

        // One line each, so screen text cannot fake extra rows in the list.
        private fun clean(value: CharSequence?): String =
            value?.toString()?.replace(SPACES, " ")?.trim().orEmpty()
    }
}
