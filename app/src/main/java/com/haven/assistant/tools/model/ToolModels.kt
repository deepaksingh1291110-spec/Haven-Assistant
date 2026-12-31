package com.haven.assistant.tools.model

/** Who gave the command. It decides which actions are allowed. */
enum class SpeakerTier { OWNER, FRIEND, UNKNOWN }

/** One action to run, found by the rules or by the model. */
data class Command(
    val action: String,
    val target: String = "",
    val params: Map<String, String> = emptyMap(),
    val layer: String = "rules",
)

/** A message reply that waits for the user to approve it. */
data class DraftReply(
    val app: String,
    val sender: String,
    val text: String,
)

/** The outcome of running a command. */
data class ToolResult(
    val ok: Boolean,
    val thinking: String,
    val answer: String,
    val draftReply: DraftReply? = null,
    val unknown: Boolean = false,
    val action: String = "",
    val modelJson: String = "",
    val skipModelFollowup: Boolean = false,
    /** The model gets this result but may only answer, not call another tool. */
    val finalAnswer: Boolean = false,
)
