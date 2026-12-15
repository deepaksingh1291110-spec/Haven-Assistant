package com.haven.assistant

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class StoredMessage(
    val role: String,
    val text: String
)

data class ChatSession(
    val id: String,
    val title: String,
    val updatedAt: Long,
    val messages: List<StoredMessage>
)

// Persists chat threads and Haven Assistant's history locally as JSON (clean role + final text only; no thinking or stopped replies).
object ChatStore {

    private const val SESSIONS_FILE = "chat_sessions.json"
    private const val ASSISTANT_HISTORY_FILE = "assistant_history.json"
    private const val TITLE_MAX_LEN = 40
    private const val MAX_ASSISTANT_HISTORY = 200

    @Synchronized
    fun listSessions(context: Context): List<ChatSession> {
        return readSessions(context).sortedByDescending { it.updatedAt }
    }

    @Synchronized
    fun getSession(context: Context, sessionId: String): ChatSession? {
        return readSessions(context).firstOrNull { it.id == sessionId }
    }

    @Synchronized
    fun appendToSession(context: Context, sessionId: String?, role: String, text: String): String {
        val cleanText = text.trim()
        if (cleanText.isEmpty() || cleanText == "(stopped)") {
            return sessionId ?: ""
        }

        val sessions = readSessions(context).toMutableList()
        val now = System.currentTimeMillis()
        val index = if (sessionId.isNullOrEmpty()) -1 else sessions.indexOfFirst { it.id == sessionId }

        if (index >= 0) {
            val existing = sessions[index]
            val updatedTitle = if (existing.title.isEmpty() && role == "user") {
                makeTitle(cleanText)
            } else {
                existing.title
            }
            val updatedMsgs = existing.messages + StoredMessage(role, cleanText)
            sessions[index] = existing.copy(title = updatedTitle, updatedAt = now, messages = updatedMsgs)
            writeSessions(context, sessions)
            return existing.id
        } else {
            val newId = UUID.randomUUID().toString()
            val title = if (role == "user") makeTitle(cleanText) else "New chat"
            sessions.add(
                ChatSession(
                    id = newId,
                    title = title,
                    updatedAt = now,
                    messages = listOf(StoredMessage(role, cleanText))
                )
            )
            writeSessions(context, sessions)
            return newId
        }
    }

    @Synchronized
    fun clearSessions(context: Context) {
        File(context.filesDir, SESSIONS_FILE).delete()
    }

    @Synchronized
    fun appendAssistantHistory(context: Context, role: String, text: String) {
        val cleanText = text.trim()
        if (cleanText.isEmpty() || cleanText == "(stopped)") return

        val list = getAssistantHistory(context).toMutableList()
        list.add(StoredMessage(role, cleanText))
        while (list.size > MAX_ASSISTANT_HISTORY) {
            list.removeAt(0)
        }
        val arr = JSONArray()
        for (m in list) {
            arr.put(JSONObject().put("role", m.role).put("text", m.text))
        }
        try {
            File(context.filesDir, ASSISTANT_HISTORY_FILE).writeText(arr.toString())
        } catch (_: Exception) {
        }
    }

    @Synchronized
    fun getAssistantHistory(context: Context): List<StoredMessage> {
        val file = File(context.filesDir, ASSISTANT_HISTORY_FILE)
        if (!file.exists()) return emptyList()
        return try {
            val arr = JSONArray(file.readText())
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(StoredMessage(o.getString("role"), o.getString("text")))
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun makeTitle(firstMessage: String): String {
        val singleLine = firstMessage.replace('\n', ' ').replace(Regex("""\s+"""), " ").trim()
        return if (singleLine.length <= TITLE_MAX_LEN) {
            singleLine
        } else {
            singleLine.take(TITLE_MAX_LEN).trimEnd() + "..."
        }
    }

    private fun readSessions(context: Context): List<ChatSession> {
        val file = File(context.filesDir, SESSIONS_FILE)
        if (!file.exists()) return emptyList()
        return try {
            val arr = JSONArray(file.readText())
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val msgsArr = o.optJSONArray("messages") ?: JSONArray()
                    val msgs = buildList {
                        for (j in 0 until msgsArr.length()) {
                            val mo = msgsArr.getJSONObject(j)
                            add(StoredMessage(mo.getString("role"), mo.getString("text")))
                        }
                    }
                    add(
                        ChatSession(
                            id = o.getString("id"),
                            title = o.optString("title", "New chat"),
                            updatedAt = o.optLong("updatedAt", 0L),
                            messages = msgs
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun writeSessions(context: Context, sessions: List<ChatSession>) {
        val arr = JSONArray()
        for (s in sessions) {
            val msgsArr = JSONArray()
            for (m in s.messages) {
                msgsArr.put(JSONObject().put("role", m.role).put("text", m.text))
            }
            arr.put(
                JSONObject()
                    .put("id", s.id)
                    .put("title", s.title)
                    .put("updatedAt", s.updatedAt)
                    .put("messages", msgsArr)
            )
        }
        try {
            File(context.filesDir, SESSIONS_FILE).writeText(arr.toString())
        } catch (_: Exception) {
        }
    }
}