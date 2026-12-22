package com.haven.assistant

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class StoredMessage(
    val role: String,
    val text: String,
    val source: String = "rules", // "model" for GGUF model turns, "rules" for rule-based / system / auto-reply UI logs
    val modelText: String? = null // clean text fed back to the model (no <think>, no rule-based output)
)

data class ChatSession(
    val id: String,
    val title: String,
    val updatedAt: Long,
    val messages: List<StoredMessage>
)

// Persists chat threads and Haven Assistant's history locally as JSON.
// Separates model turns (source = "model") from rule-based AI turns (source = "rules")
// so only the last 10 model messages are fed back to the GGUF model.
object ChatStore {

    private const val SESSIONS_FILE = "chat_sessions.json"
    private const val ASSISTANT_HISTORY_FILE = "assistant_history.json"
    private const val TITLE_MAX_LEN = 40
    private const val MAX_ASSISTANT_HISTORY = 200
    const val DEFAULT_MODEL_HISTORY_LIMIT = 10

    const val SOURCE_MODEL = "model"
    const val SOURCE_RULES = "rules"

    @Synchronized
    fun listSessions(context: Context): List<ChatSession> {
        return readSessions(context).sortedByDescending { it.updatedAt }
    }

    @Synchronized
    fun getSession(context: Context, sessionId: String): ChatSession? {
        return readSessions(context).firstOrNull { it.id == sessionId }
    }

    @Synchronized
    fun appendToSession(
        context: Context,
        sessionId: String?,
        role: String,
        text: String,
        source: String = SOURCE_RULES,
        modelText: String? = null
    ): String {
        val cleanText = text.trim()
        if (cleanText.isEmpty() || cleanText == "(stopped)") {
            return sessionId ?: ""
        }

        val cleanModelText = modelText?.trim()?.takeIf { it.isNotEmpty() && it != "(stopped)" }
        val entry = StoredMessage(role, cleanText, source, cleanModelText)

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
            val updatedMsgs = existing.messages + entry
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
                    messages = listOf(entry)
                )
            )
            writeSessions(context, sessions)
            return newId
        }
    }

    @Synchronized
    fun deleteSession(context: Context, sessionId: String): Boolean {
        val sessions = readSessions(context).toMutableList()
        val removed = sessions.removeAll { it.id == sessionId }
        if (removed) {
            writeSessions(context, sessions)
        }
        return removed
    }

    @Synchronized
    fun clearSessions(context: Context) {
        File(context.filesDir, SESSIONS_FILE).delete()
    }

    @Synchronized
    fun clearAssistantHistory(context: Context) {
        File(context.filesDir, ASSISTANT_HISTORY_FILE).delete()
    }

    @Synchronized
    fun appendAssistantHistory(
        context: Context,
        role: String,
        text: String,
        source: String = SOURCE_RULES,
        modelText: String? = null
    ) {
        val cleanText = text.trim()
        if (cleanText.isEmpty() || cleanText == "(stopped)") return

        val cleanModelText = modelText?.trim()?.takeIf { it.isNotEmpty() && it != "(stopped)" }
        val list = getAssistantHistory(context).toMutableList()
        list.add(StoredMessage(role, cleanText, source, cleanModelText))
        while (list.size > MAX_ASSISTANT_HISTORY) {
            list.removeAt(0)
        }
        val arr = JSONArray()
        for (m in list) {
            arr.put(messageToJson(m))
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
                    add(jsonToMessage(arr.getJSONObject(i)))
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    // Returns ONLY the last [limit] messages produced with the GGUF model (never rule-based AI messages).
    @Synchronized
    fun getModelHistory(
        context: Context,
        isAssistantMode: Boolean,
        sessionId: String?,
        limit: Int = DEFAULT_MODEL_HISTORY_LIMIT
    ): List<Pair<String, String>> {
        val sourceList = if (isAssistantMode) {
            getAssistantHistory(context)
        } else if (!sessionId.isNullOrEmpty()) {
            getSession(context, sessionId)?.messages.orEmpty()
        } else {
            emptyList()
        }
        return sourceList
            .filter { it.source == SOURCE_MODEL }
            .mapNotNull { m ->
                val content = (m.modelText ?: m.text).trim()
                if (content.isEmpty() || content.equals("(stopped)", ignoreCase = true)) {
                    null
                } else {
                    m.role to content
                }
            }
            .takeLast(limit)
    }

    private fun messageToJson(m: StoredMessage): JSONObject {
        val obj = JSONObject()
            .put("role", m.role)
            .put("text", m.text)
            .put("source", m.source)
        if (!m.modelText.isNullOrEmpty()) {
            obj.put("modelText", m.modelText)
        }
        return obj
    }

    private fun jsonToMessage(o: JSONObject): StoredMessage {
        val role = o.getString("role")
        val text = o.getString("text")
        val source = o.optString("source", SOURCE_RULES)
        val modelText = if (o.has("modelText") && !o.isNull("modelText")) {
            o.optString("modelText").takeIf { it.isNotEmpty() }
        } else {
            null
        }
        return StoredMessage(role, text, source, modelText)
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
                            add(jsonToMessage(msgsArr.getJSONObject(j)))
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
                msgsArr.put(messageToJson(m))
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