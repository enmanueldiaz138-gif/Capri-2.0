package com.capri.assistant.context

/**
 * CAPRI CONTEXT MANAGER 2.0
 *
 * Organiza el contexto temporal de las conversaciones.
 * No implementa memoria permanente.
 */

enum class ContextType {
    USER_MESSAGE,
    CAPRI_RESPONSE,
    TOPIC,
    EVENT,
    PREFERENCE,
    DISCOVERY
}

data class CapriContextEntry(
    val id: String,
    val content: String,
    val type: ContextType,
    val importance: Int = 5
)

object CapriContextManager {

    private val entries =
        mutableListOf<CapriContextEntry>()

    @Synchronized
    fun register(
        id: String,
        content: String,
        type: ContextType,
        importance: Int = 5
    ): CapriContextEntry? {

        if (id.isBlank() || content.isBlank()) {
            return null
        }

        if (entries.any { it.id == id }) {
            return null
        }

        val entry = CapriContextEntry(
            id = id,
            content = content,
            type = type,
            importance = importance.coerceIn(1, 10)
        )

        entries.add(entry)
        return entry
    }

    @Synchronized
    fun getAll(): List<CapriContextEntry> =
        entries.toList()

    @Synchronized
    fun getByType(
        type: ContextType
    ): List<CapriContextEntry> =
        entries.filter { it.type == type }

    @Synchronized
    fun getRecent(
        limit: Int = 10
    ): List<CapriContextEntry> =
        entries.takeLast(limit.coerceAtLeast(0))

    @Synchronized
    fun clear() {
        entries.clear()
    }
}
