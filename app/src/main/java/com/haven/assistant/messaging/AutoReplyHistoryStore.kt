package com.haven.assistant.messaging

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * The last few messages of each auto-reply chat, kept only on the phone.
 * Turns are pairs of role ("user" or "assistant") and text, as the model engine takes them.
 */
object AutoReplyHistoryStore {

    private const val FILE = "haven_auto_reply_history"
    private const val MAX_TURNS = 4

    /** After this much quiet, the next message is treated as a new conversation. */
    private const val EXPIRY_MS = 15 * 60 * 1000L

    /** Stops a few long messages from filling the model's context. */
    private const val MAX_TURN_CHARS = 500

    private const val USER = "user"
    private const val ASSISTANT = "assistant"

    @Synchronized
    fun load(context: Context, appKey: String, sender: String): List<Pair<String, String>> {
        val raw = prefs(context).getString(key(appKey, sender), null) ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { i ->
                val turn = array.optJSONObject(i) ?: return@mapNotNull null
                val role = turn.optString("role")
                val text = turn.optString("text").trim()
                if ((role == USER || role == ASSISTANT) && text.isNotEmpty()) {
                    Turn(role, text, turn.optLong("time", 0L))
                } else {
                    null
                }
            }
                .filter { System.currentTimeMillis() - it.time < EXPIRY_MS }
                .takeLast(MAX_TURNS)
                .map { it.role to it.text }
        } catch (e: Exception) {
            Log.w("Haven", "Could not read reply history", e)
            emptyList()
        }
    }

    /** Call after a reply is sent. */
    @Synchronized
    fun append(context: Context, appKey: String, sender: String, incoming: String, reply: String) {
        val now = System.currentTimeMillis()
        val added = listOf(USER to incoming, ASSISTANT to reply)
            .map { (role, text) -> role to text.trim().take(MAX_TURN_CHARS) }
        // A new reply keeps the recent turns alive, so they share its time.
        val array = JSONArray()
        (load(context, appKey, sender) + added).takeLast(MAX_TURNS).forEach { (role, text) ->
            array.put(JSONObject().put("role", role).put("text", text).put("time", now))
        }
        prefs(context).edit().putString(key(appKey, sender), array.toString()).apply()
    }

    private class Turn(val role: String, val text: String, val time: Long)

    // The same key format as before, so saved chats carry over.
    private fun key(appKey: String, sender: String): String =
        "${appKey.lowercase(Locale.ROOT)}|${sender.trim().lowercase(Locale.ROOT)}"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
}
