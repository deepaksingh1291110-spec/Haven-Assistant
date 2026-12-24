package com.haven.assistant.tasks.data

/** A reminder or automation saved by [TaskStore]. */
data class Task(
    val id: String,
    val title: String,
    val hour: Int,
    val minute: Int,
    /** One of the `TaskStore.REPEAT_*` values. */
    val repeat: String = TaskStore.REPEAT_NONE,
    /** [java.util.Calendar] day numbers (Sunday = 1). Used only by weekly tasks. */
    val days: List<Int> = emptyList(),
    /** Fire time of a task that does not repeat. */
    val onceAtMillis: Long = 0L,
    val done: Boolean = false,
    val snoozeUntilMillis: Long = 0L,
    val createdBy: String = "owner",
    val createdAt: Long = System.currentTimeMillis(),
    /** Assistant command to run when the task fires. It must pass the safety gate. */
    val actionCommand: String = "",
    /** One of the `TaskStore.TRIGGER_*` values. */
    val triggerType: String = TaskStore.TRIGGER_TIME,
)
