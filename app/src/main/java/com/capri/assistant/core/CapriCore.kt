
package com.capri.assistant.core

/**
 * CAPRI CORE
 * Núcleo coordinador de CAPRI 2.0.
 */

enum class CapriTaskType {
    USER_INTERACTION,
    BACKGROUND_RESEARCH,
    PROJECT_PREPARATION,
    MAINTENANCE
}

data class CapriTaskRequest(
    val type: CapriTaskType,
    val importance: Int = 0,
    val canPause: Boolean = true
)

data class CapriCoreDecision(
    val handleIncomingTask: Boolean,
    val pauseBackgroundTask: Boolean,
    val explanation: String
)

class CapriCore {

    /**
     * Calcula la prioridad de una tarea.
     * La interacción del usuario siempre tiene prioridad máxima.
     */
    private fun calculatePriority(task: CapriTaskRequest): Int {
        val importance = task.importance.coerceIn(0, 10)

        val basePriority = when (task.type) {
            CapriTaskType.USER_INTERACTION -> 100
            CapriTaskType.BACKGROUND_RESEARCH -> 50
            CapriTaskType.PROJECT_PREPARATION -> 40
            CapriTaskType.MAINTENANCE -> 30
        }

        return basePriority + importance
    }

    /**
     * Coordina tareas respetando prioridades y pausas.
     */
    fun coordinate(
        incoming: CapriTaskRequest,
        background: CapriTaskRequest?
    ): CapriCoreDecision {

        if (background == null) {
            return CapriCoreDecision(
                handleIncomingTask = true,
                pauseBackgroundTask = false,
                explanation = "No hay tareas en segundo plano que coordinar."
            )
        }

        val incomingPriority = calculatePriority(incoming)
        val backgroundPriority = calculatePriority(background)

        val shouldPause =
            background.type != CapriTaskType.USER_INTERACTION &&
            background.canPause &&
            incomingPriority > backgroundPriority

        val explanation = when {
            shouldPause ->
                "La tarea entrante tiene mayor prioridad. Se solicita pausar la tarea secundaria."

            incomingPriority > backgroundPriority &&
                !background.canPause ->
                "La tarea entrante tiene mayor prioridad, pero la tarea secundaria no puede pausarse."

            else ->
                "Las prioridades permiten que la tarea secundaria continúe."
        }

        return CapriCoreDecision(
            handleIncomingTask = true,
            pauseBackgroundTask = shouldPause,
            explanation = explanation
        )
    }
}
