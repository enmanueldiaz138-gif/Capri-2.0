
package com.capri.assistant.context

/**
 * CAPRI CONTEXT MANAGER 2.1
 *
 * Administra el contexto temporal de CAPRI.
 * No implementa memoria permanente.
 *
 * Mantiene un límite para controlar el consumo de RAM.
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

    private const val MAX_ENTRIES = 40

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

        // Mantener un límite de memoria.
        if (entries.size > MAX_ENTRIES) {
            entries.removeAt(0)
        }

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

    /**
     * Devuelve las entradas más recientes,
     * de la más reciente a la más antigua.
     *
     * Contrato común con CapriExperience.getRecent().
     */
    @Synchronized
    fun getRecent(
        limit: Int = 10
    ): List<CapriContextEntry> =
        entries
            .takeLast(limit.coerceAtLeast(0))
            .asReversed()

    /**
     * Consulta entradas consideradas importantes.
     */
    @Synchronized
    fun getImportant(
        minimumImportance: Int = 7
    ): List<CapriContextEntry> =
        entries.filter {
            it.importance >= minimumImportance.coerceIn(1, 10)
        }

    @Synchronized
    fun getEntryCount(): Int =
        entries.size

    @Synchronized
    fun getMaximumEntries(): Int =
        MAX_ENTRIES

    @Synchronized
    fun clear() {
        entries.clear()
    }
}
