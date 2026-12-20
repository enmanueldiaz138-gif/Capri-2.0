
package com.capri.assistant.activity

/**
 * CAPRI ACTIVITY 2.1
 *
 * Administra las tareas y sus estados.
 * No ejecuta procesos automáticamente.
 *
 * Máquina de estados estricta:
 * - PENDING  → RUNNING | COMPLETED | FAILED | CANCELLED
 * - RUNNING  → PAUSED | COMPLETED | FAILED
 * - PAUSED   → RUNNING | COMPLETED | FAILED | CANCELLED
 * - COMPLETED / FAILED / CANCELLED → terminales.
 *
 * Las actualizaciones se hacen por identificador: los datos de
 * una tarea nunca se sobrescriben con copias antiguas.
 */

enum class CapriTaskStatus {
    PENDING,
    RUNNING,
    PAUSED,
    COMPLETED,
    FAILED,
    CANCELLED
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
     * Transiciones válidas del ciclo de vida de una tarea.
     */
    private fun isValidTransition(
        from: CapriTaskStatus,
        to: CapriTaskStatus
    ): Boolean = when (from) {

        CapriTaskStatus.PENDING ->
            to == CapriTaskStatus.RUNNING ||
                to == CapriTaskStatus.COMPLETED ||
                to == CapriTaskStatus.FAILED ||
                to == CapriTaskStatus.CANCELLED

        CapriTaskStatus.RUNNING ->
            to == CapriTaskStatus.PAUSED ||
                to == CapriTaskStatus.COMPLETED ||
                to == CapriTaskStatus.FAILED

        CapriTaskStatus.PAUSED ->
            to == CapriTaskStatus.RUNNING ||
                to == CapriTaskStatus.COMPLETED ||
                to == CapriTaskStatus.FAILED ||
                to == CapriTaskStatus.CANCELLED

        // Estados terminales: sin salidas.
        CapriTaskStatus.COMPLETED,
        CapriTaskStatus.FAILED,
        CapriTaskStatus.CANCELLED -> false
    }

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
                        it.status == CapriTaskStatus.FAILED ||
                        it.status == CapriTaskStatus.CANCELLED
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
     * Actualiza únicamente el estado de una tarea,
     * identificada por su id.
     *
     * Rechaza transiciones inválidas y nunca sobrescribe
     * la descripción, la importancia ni otras propiedades
     * con datos de copias antiguas.
     */
    @Synchronized
    fun updateStatus(
        id: String,
        newStatus: CapriTaskStatus
    ): CapriActivityTask? {

        if (id.isBlank()) return null

        val index = tasks.indexOfFirst { it.id == id }

        if (index == -1) return null

        val current = tasks[index]

        if (!isValidTransition(current.status, newStatus)) {
            return null
        }

        val updated = current.copy(status = newStatus)

        tasks[index] = updated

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

        return updateStatus(id, CapriTaskStatus.RUNNING)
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

        return updateStatus(id, CapriTaskStatus.PAUSED)
    }

    @Synchronized
    fun completeTask(id: String): CapriActivityTask? =
        updateStatus(id, CapriTaskStatus.COMPLETED)

    @Synchronized
    fun failTask(id: String): CapriActivityTask? =
        updateStatus(id, CapriTaskStatus.FAILED)

    /**
     * STOP: cancela una tarea que todavía no se ha
     * ejecutado (PENDIENTE) o que está en pausa.
     *
     * Una tarea en ejecución no se cancela en caliente:
     * debe pausarse primero.
     */
    @Synchronized
    fun cancelTask(id: String): CapriActivityTask? {

        val task = getTask(id) ?: return null

        if (task.status != CapriTaskStatus.PENDING &&
            task.status != CapriTaskStatus.PAUSED
        ) {
            return null
        }

        return updateStatus(id, CapriTaskStatus.CANCELLED)
    }

    /**
     * STOP: cancela todas las acciones pendientes que
     * todavía no se hayan ejecutado.
     *
     * Devuelve el número de tareas canceladas.
     */
    @Synchronized
    fun stopPendingTasks(): Int {

        val pendingIds = tasks
            .filter { it.status == CapriTaskStatus.PENDING }
            .map { it.id }

        var cancelled = 0

        for (id in pendingIds) {
            if (updateStatus(id, CapriTaskStatus.CANCELLED) != null) {
                cancelled++
            }
        }

        return cancelled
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

    @Synchronized
    fun getCancelledTasks(): List<CapriActivityTask> =
        tasks.filter {
            it.status == CapriTaskStatus.CANCELLED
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
                it.status == CapriTaskStatus.FAILED ||
                it.status == CapriTaskStatus.CANCELLED
        }
    }

    @Synchronized
    fun clearAll() {
        tasks.clear()
    }
}
