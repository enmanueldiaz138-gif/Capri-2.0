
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
     * Coordina las tareas respetando la prioridad
     * de las interacciones del usuario.
     */

    fun coordinate(
        incoming: CapriTaskRequest,
        background: CapriTaskRequest?
    ): CapriCoreDecision {

        if (incoming.type == CapriTaskType.USER_INTERACTION) {

            val pauseBackground = background != null &&
                background.type != CapriTaskType.USER_INTERACTION &&
                background.canPause

            return CapriCoreDecision(
                handleIncomingTask = true,
                pauseBackgroundTask = pauseBackground,
                explanation = "La interacción del usuario tiene prioridad."
            )
        }

        return CapriCoreDecision(
            handleIncomingTask = true,
            pauseBackgroundTask = false,
            explanation = "La tarea puede continuar según los recursos disponibles."
        )
    }
}

