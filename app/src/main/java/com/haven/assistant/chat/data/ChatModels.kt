package com.haven.assistant.chat.data

/** One message saved by [ChatStore]. */
data class StoredMessage(
    /** "user" or "assistant". */
    val role: String,
    /** What the screen shows. */
    val text: String,
    /** One of the `ChatStore.SOURCE_*` values. Only model turns are sent back to the model. */
    val source: String = ChatStore.SOURCE_RULES,
    /** The text to send back to the model, without thinking. Null means use [text]. */
    val modelText: String? = null,
)

/** One saved chat thread. */
data class ChatSession(
    val id: String,
    val title: String,
    val updatedAt: Long,
    val messages: List<StoredMessage>,
)
