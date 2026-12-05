
package com.capri.assistant.activity

/**
 * CAPRI ACTIVITY
 * Gestiona el estado de las tareas.
 */

enum class CapriTaskStatus {
    PENDING,
    RUNNING,
    PAUSED,
    COMPLETED,
    FAILED
}

data class CapriActivityTask(
    val id: String,
    val description: String,
    val status: CapriTaskStatus,
    val importance: Int = 5,
    val canPause: Boolean = true
)

object CapriActivity {

    fun createTask(
        id: String,
        description: String,
        importance: Int = 5,
        canPause: Boolean = true
    ): CapriActivityTask? {

        if (id.isBlank() || description.isBlank()) {
            return null
        }

        return CapriActivityTask(
            id = id,
            description = description,
            status = CapriTaskStatus.PENDING,
            importance = importance.coerceIn(1, 10),
            canPause = canPause
        )
    }

    fun updateStatus(
        task: CapriActivityTask,
        newStatus: CapriTaskStatus
    ): CapriActivityTask {
        return task.copy(status = newStatus)
    }
}
