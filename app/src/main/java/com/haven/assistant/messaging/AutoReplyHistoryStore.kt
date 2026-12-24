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
    private const val MAX_TURNS = 10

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
                if ((role == USER || role == ASSISTANT) && text.isNotEmpty()) role to text else null
            }.takeLast(MAX_TURNS)
        } catch (e: Exception) {
            Log.w("Haven", "Could not read reply history", e)
            emptyList()
        }
    }

    /** Call after a reply is sent. */
    @Synchronized
    fun append(context: Context, appKey: String, sender: String, incoming: String, reply: String) {
        val added = listOf(USER to incoming, ASSISTANT to reply)
            .map { (role, text) -> role to text.trim().take(MAX_TURN_CHARS) }
        val array = JSONArray()
        (load(context, appKey, sender) + added).takeLast(MAX_TURNS).forEach { (role, text) ->
            array.put(JSONObject().put("role", role).put("text", text))
        }
        prefs(context).edit().putString(key(appKey, sender), array.toString()).apply()
    }

    // The same key format as before, so saved chats carry over.
    private fun key(appKey: String, sender: String): String =
        "${appKey.lowercase(Locale.ROOT)}|${sender.trim().lowercase(Locale.ROOT)}"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
}
