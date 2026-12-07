
package com.capri.assistant.activity

/**
 * CAPRI ACTIVITY 2.1
 *
 * Administra las tareas y sus estados.
 * No ejecuta procesos automáticamente.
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
    val canPause: Boolean = true,
    val createdAt: Long = System.currentTimeMillis()
)

object CapriActivity {

    private const val MAX_TASKS = 30

    private val tasks =
        mutableListOf<CapriActivityTask>()

    /**
     * Crea y registra una tarea.
     * No permite identificadores duplicados.
     */
    @Synchronized
    fun createTask(
        id: String,
        description: String,
        importance: Int = 5,
        canPause: Boolean = true
    ): CapriActivityTask? {

        if (id.isBlank() || description.isBlank()) {
            return null
        }

        if (tasks.any { it.id == id }) {
            return null
        }

        // Solo elimina tareas que ya terminaron.
        if (tasks.size >= MAX_TASKS) {
            val removable = tasks
                .filter {
                    it.status == CapriTaskStatus.COMPLETED ||
                    it.status == CapriTaskStatus.FAILED
                }
                .minByOrNull { it.createdAt }

            if (removable == null) {
                return null
            }

            tasks.remove(removable)
        }

        val task = CapriActivityTask(
            id = id,
            description = description.trim(),
            status = CapriTaskStatus.PENDING,
            importance = importance.coerceIn(1, 10),
            canPause = canPause
        )

        tasks.add(task)

        return task
    }

    /**
     * Actualiza una tarea existente.
     * Conserva la compatibilidad con la API anterior.
     */
    @Synchronized
    fun updateStatus(
        task: CapriActivityTask,
        newStatus: CapriTaskStatus
    ): CapriActivityTask {

        val updated = task.copy(status = newStatus)

        val index = tasks.indexOfFirst {
            it.id == task.id
        }

        if (index != -1) {
            tasks[index] = updated
        }

        return updated
    }

    /**
     * Inicia una tarea pendiente o pausada.
     */
    @Synchronized
    fun startTask(id: String): CapriActivityTask? {

        val task = getTask(id) ?: return null

        if (task.status != CapriTaskStatus.PENDING &&
            task.status != CapriTaskStatus.PAUSED
        ) {
            return null
        }

        return updateStatus(task, CapriTaskStatus.RUNNING)
    }

    /**
     * Pausa una tarea si permite hacerlo.
     */
    @Synchronized
    fun pauseTask(id: String): CapriActivityTask? {

        val task = getTask(id) ?: return null

        if (task.status != CapriTaskStatus.RUNNING ||
            !task.canPause
        ) {
            return null
        }

        return updateStatus(task, CapriTaskStatus.PAUSED)
    }

    @Synchronized
    fun completeTask(id: String): CapriActivityTask? {

        val task = getTask(id) ?: return null

        if (task.status == CapriTaskStatus.COMPLETED ||
            task.status == CapriTaskStatus.FAILED
        ) {
            return null
        }

        return updateStatus(task, CapriTaskStatus.COMPLETED)
    }

    @Synchronized
    fun failTask(id: String): CapriActivityTask? {

        val task = getTask(id) ?: return null

        if (task.status == CapriTaskStatus.COMPLETED ||
            task.status == CapriTaskStatus.FAILED
        ) {
            return null
        }

        return updateStatus(task, CapriTaskStatus.FAILED)
    }

    @Synchronized
    fun getTask(id: String): CapriActivityTask? =
        tasks.firstOrNull { it.id == id }

    @Synchronized
    fun getAllTasks(): List<CapriActivityTask> =
        tasks.toList()

    /**
     * Tareas pendientes ordenadas por importancia.
     */
    @Synchronized
    fun getPendingTasks(): List<CapriActivityTask> =
        tasks
            .filter { it.status == CapriTaskStatus.PENDING }
            .sortedByDescending { it.importance }

    @Synchronized
    fun getRunningTasks(): List<CapriActivityTask> =
        tasks.filter {
            it.status == CapriTaskStatus.RUNNING
        }

    @Synchronized
    fun getPausedTasks(): List<CapriActivityTask> =
        tasks.filter {
            it.status == CapriTaskStatus.PAUSED
        }

    /**
     * Comprueba si CAPRI tiene tareas ejecutándose.
     */
    @Synchronized
    fun isBusy(): Boolean =
        tasks.any {
            it.status == CapriTaskStatus.RUNNING
        }

    @Synchronized
    fun getTaskCount(): Int =
        tasks.size

    @Synchronized
    fun getMaximumTasks(): Int =
        MAX_TASKS

    @Synchronized
    fun removeTask(id: String): Boolean {
        val task = getTask(id) ?: return false

        // No elimina tareas que estén ejecutándose.
        if (task.status == CapriTaskStatus.RUNNING) {
            return false
        }

        return tasks.remove(task)
    }

    @Synchronized
    fun clearCompletedTasks() {
        tasks.removeAll {
            it.status == CapriTaskStatus.COMPLETED ||
            it.status == CapriTaskStatus.FAILED
        }
    }

    @Synchronized
    fun clearAll() {
        tasks.clear()
    }
}
