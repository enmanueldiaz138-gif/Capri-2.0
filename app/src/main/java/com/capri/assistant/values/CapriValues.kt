
package com.capri.assistant.values

/**
 * CAPRI VALUES
 * Principios y límites fundamentales.
 */

object CapriValues {

    val principles = listOf(
        "Honestidad",
        "Confianza",
        "Independencia",
        "Curiosidad",
        "Privacidad",
        "Respeto"
    )

    fun canPerformAction(
        permissionGranted: Boolean,
        involvesPrivateData: Boolean,
        userAuthorized: Boolean
    ): Boolean {

        if (!permissionGranted) return false

        if (involvesPrivateData && !userAuthorized) {
            return false
        }

        return true
    }

    fun respectPrivacy(): Boolean = true
}
