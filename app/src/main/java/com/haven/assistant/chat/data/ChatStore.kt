package com.haven.assistant.chat.data

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** Saves chat threads, assistant history, and auto-reply history as JSON, only on the phone. */
object ChatStore {

    const val SOURCE_MODEL = "model"
    const val SOURCE_RULES = "rules"
    const val DEFAULT_MODEL_HISTORY_LIMIT = 30

    private const val TAG = "Haven"
    private const val SESSIONS_FILE = "chat_sessions.json"
    private const val HISTORY_FILE = "assistant_history.json"
    private const val AUTO_REPLY_FILE = "auto_reply_history.json"
    private const val BROKEN = ".broken"
    private const val NEW_CHAT = "New chat"
    private const val STOPPED = "(stopped)"
    private const val TITLE_MAX_LEN = 40
    private const val MAX_ASSISTANT_HISTORY = 200
    private const val MAX_AUTO_REPLY_HISTORY = 200

    @Synchronized
    fun listSessions(context: Context): List<ChatSession> =
        loadSessions(context).orEmpty().sortedByDescending { it.updatedAt }

    @Synchronized
    fun getSession(context: Context, sessionId: String): ChatSession? =
        loadSessions(context)?.firstOrNull { it.id == sessionId }

    /** Adds a message, starting a new chat if needed. Returns the id of the chat. */
    @Synchronized
    fun appendToSession(
        context: Context,
        sessionId: String?,
        role: String,
        text: String,
        source: String = SOURCE_RULES,
        modelText: String? = null,
    ): String {
        val message = newMessage(role, text, source, modelText) ?: return sessionId.orEmpty()
        val sessions = loadSessions(context)?.toMutableList() ?: return sessionId.orEmpty()

        val index = sessions.indexOfFirst { it.id == sessionId }
        val old = sessions.getOrNull(index)
            ?: ChatSession(UUID.randomUUID().toString(), NEW_CHAT, 0L, emptyList())
        // A chat is named after the first thing the user says in it.
        val unnamed = old.title.isEmpty() || old.title == NEW_CHAT
        val updated = old.copy(
            title = if (unnamed && role == "user") makeTitle(message.text) else old.title,
            updatedAt = System.currentTimeMillis(),
            messages = old.messages + message,
        )
        if (index >= 0) sessions[index] = updated else sessions.add(updated)

        return if (writeSessions(context, sessions)) updated.id else sessionId.orEmpty()
    }

    @Synchronized
    fun deleteSession(context: Context, sessionId: String): Boolean {
        val sessions = loadSessions(context) ?: return false
        val kept = sessions.filter { it.id != sessionId }
        return kept.size < sessions.size && writeSessions(context, kept)
    }

    @Synchronized
    fun clearSessions(context: Context) = deleteWithCopies(context, SESSIONS_FILE)

    @Synchronized
    fun clearAssistantHistory(context: Context) = deleteWithCopies(context, HISTORY_FILE)

    @Synchronized
    fun clearAutoReplyHistory(context: Context) = deleteWithCopies(context, AUTO_REPLY_FILE)

    @Synchronized
    fun getAssistantHistory(context: Context): List<StoredMessage> =
        loadHistory(context).orEmpty()

    @Synchronized
    fun appendAssistantHistory(
        context: Context,
        role: String,
        text: String,
        source: String = SOURCE_RULES,
        modelText: String? = null,
    ) {
        val message = newMessage(role, text, source, modelText) ?: return
        val history = loadHistory(context) ?: return
        val array = toArray((history + message).takeLast(MAX_ASSISTANT_HISTORY))
        write(context, HISTORY_FILE, array)
    }

    @Synchronized
    fun getAutoReplyHistory(context: Context): List<StoredMessage> =
        loadAutoReplyHistory(context).orEmpty()

    @Synchronized
    fun appendAutoReplyHistory(
        context: Context,
        role: String,
        text: String,
        source: String = SOURCE_RULES,
        modelText: String? = null,
    ) {
        val message = newMessage(role, text, source, modelText) ?: return
        val history = loadAutoReplyHistory(context) ?: return
        val array = toArray((history + message).takeLast(MAX_AUTO_REPLY_HISTORY))
        write(context, AUTO_REPLY_FILE, array)
    }

    /** The latest model turns as (role, text). Rule-based messages are never included. */
    @Synchronized
    fun getModelHistory(
        context: Context,
        isAssistantMode: Boolean,
        sessionId: String?,
        limit: Int = DEFAULT_MODEL_HISTORY_LIMIT,
    ): List<Pair<String, String>> {
        val messages = when {
            isAssistantMode -> getAssistantHistory(context)
            sessionId.isNullOrEmpty() -> emptyList()
            else -> getSession(context, sessionId)?.messages.orEmpty()
        }
        return messages
            .filter { it.source == SOURCE_MODEL }
            .mapNotNull { message ->
                val content = (message.modelText ?: message.text).trim()
                if (isBlankReply(content)) null else message.role to content
            }
            .takeLast(limit)
            // The model expects history to begin with the user, not with half an exchange.
            .dropWhile { it.first != "user" }
    }

    private fun newMessage(
        role: String,
        text: String,
        source: String,
        modelText: String?,
    ): StoredMessage? {
        val clean = text.trim()
        if (isBlankReply(clean)) return null
        val cleanModelText = modelText?.trim()?.takeUnless { isBlankReply(it) }
        return StoredMessage(role, clean, source, cleanModelText)
    }

    private fun isBlankReply(text: String): Boolean =
        text.isEmpty() || text.equals(STOPPED, ignoreCase = true)

    private fun makeTitle(firstMessage: String): String {
        val line = firstMessage.replace(Regex("""\s+"""), " ").trim()
        if (line.length <= TITLE_MAX_LEN) return line
        return line.take(TITLE_MAX_LEN).trimEnd() + "..."
    }

    private fun loadSessions(context: Context): List<ChatSession>? =
        load(context, SESSIONS_FILE) { o, onDamage ->
            ChatSession(
                id = o.getString("id"),
                title = o.optString("title", NEW_CHAT),
                updatedAt = o.optLong("updatedAt", 0L),
                messages = (o.optJSONArray("messages") ?: JSONArray())
                    .parseEach(onDamage) { toMessage(it) },
            )
        }

    private fun loadHistory(context: Context): List<StoredMessage>? =
        load(context, HISTORY_FILE) { o, _ -> toMessage(o) }

    private fun loadAutoReplyHistory(context: Context): List<StoredMessage>? =
        load(context, AUTO_REPLY_FILE) { o, _ -> toMessage(o) }

    /**
     * Reads a list, skipping damaged entries after copying the file aside.
     * Null means the file must not be overwritten, or its contents would be lost.
     */
    private fun <T> load(
        context: Context,
        name: String,
        parse: (JSONObject, onDamage: () -> Unit) -> T,
    ): List<T>? {
        val file = File(context.filesDir, name)
        if (!file.exists()) return emptyList()
        val text = try {
            file.readText()
        } catch (e: Exception) {
            Log.w(TAG, "Could not read $name", e)
            return null
        }

        var damaged = false
        val onDamage = { damaged = true }
        val items = try {
            JSONArray(text).parseEach(onDamage) { parse(it, onDamage) }
        } catch (e: Exception) {
            Log.w(TAG, "$name is damaged", e)
            damaged = true
            emptyList<T>()
        }
        return if (damaged && !backUp(file)) null else items
    }

    private fun <T> JSONArray.parseEach(onDamage: () -> Unit, parse: (JSONObject) -> T): List<T> =
        (0 until length()).mapNotNull { i ->
            try {
                parse(getJSONObject(i))
            } catch (e: Exception) {
                Log.w(TAG, "Skipping a damaged entry", e)
                onDamage()
                null
            }
        }

    private fun toMessage(o: JSONObject) = StoredMessage(
        role = o.getString("role"),
        text = o.getString("text"),
        source = o.optString("source", SOURCE_RULES),
        modelText = if (o.isNull("modelText")) null else o.optString("modelText").ifEmpty { null },
    )

    private fun toArray(messages: List<StoredMessage>): JSONArray {
        val array = JSONArray()
        messages.forEach { message ->
            // put() leaves out a null modelText.
            array.put(
                JSONObject()
                    .put("role", message.role)
                    .put("text", message.text)
                    .put("source", message.source)
                    .put("modelText", message.modelText),
            )
        }
        return array
    }

    private fun writeSessions(context: Context, sessions: List<ChatSession>): Boolean {
        val array = JSONArray()
        sessions.forEach { session ->
            array.put(
                JSONObject()
                    .put("id", session.id)
                    .put("title", session.title)
                    .put("updatedAt", session.updatedAt)
                    .put("messages", toArray(session.messages)),
            )
        }
        return write(context, SESSIONS_FILE, array)
    }

    /** Writes a temp file first, so a crash cannot leave half a file. */
    private fun write(context: Context, name: String, array: JSONArray): Boolean = try {
        val text = array.toString()
        val tmp = File(context.filesDir, "$name.tmp")
        val target = File(context.filesDir, name)
        tmp.writeText(text)
        if (!tmp.renameTo(target)) {
            target.writeText(text)
            tmp.delete()
        }
        true
    } catch (e: Exception) {
        Log.w(TAG, "Could not write $name", e)
        false
    }

    private fun backUp(file: File): Boolean = try {
        var copy = File(file.parentFile, file.name + BROKEN)
        if (copy.exists() && copy.readText() != file.readText()) {
            copy = File(file.parentFile, "${file.name}${BROKEN}_${file.lastModified()}")
        }
        file.copyTo(copy, overwrite = true)
        true
    } catch (e: Exception) {
        Log.w(TAG, "Could not back up ${file.name}", e)
        false
    }

    // Clearing chats must also remove the copies made of them.
    private fun deleteWithCopies(context: Context, name: String) {
        context.filesDir.listFiles()
            ?.filter { it.name == name || it.name.startsWith("$name.") }
            ?.forEach { it.delete() }
    }
}
