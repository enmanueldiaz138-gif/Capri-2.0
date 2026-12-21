package com.capri.assistant.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * PRUEBAS DE PLAY INTEGRITY — RECUPERACIÓN DEL PROVEEDOR (Etapa 9.7,
 * corrección de auditoría B).
 *
 * El proveedor `StandardIntegrityTokenProvider` puede expirar. Cuando
 * Google indica que el proveedor es inválido, la cadena debe:
 * descartar el proveedor anterior, preparar uno nuevo y reintentar la
 * solicitud del token UNA sola vez. Si la recuperación o el reintento
 * fallan → null (la app sigue con LOCAL_ENGINE). Nunca reintentos
 * ilimitados; los errores generales de red o desconocidos NO
 * disparan recuperación.
 *
 * Dependencias simuladas inyectadas: los fakes implementan NUESTRA
 * interfaz [OperacionesProveedor], nunca los tipos de Google.
 */
class RecuperacionProveedorTest {

    /**
     * Operaciones simuladas con guion de llamadas y respuestas
     * programadas (deterministas, sin hilos ni esperas).
     */
    private class OpsFake : OperacionesProveedor {
        val guion = mutableListOf<String>()
        private val pedirRespuestas = ArrayDeque<IntentoToken>()
        private val prepararRespuestas = ArrayDeque<Boolean>()
        private val descartarRespuestas = ArrayDeque<Boolean>()
        var excepcionPedir: RuntimeException? = null

        fun conPedir(vararg respuestas: IntentoToken): OpsFake {
            respuestas.forEach { pedirRespuestas.add(it) }
            return this
        }

        fun conPreparar(vararg respuestas: Boolean): OpsFake {
            respuestas.forEach { prepararRespuestas.add(it) }
            return this
        }

        fun conDescartar(vararg respuestas: Boolean): OpsFake {
            respuestas.forEach { descartarRespuestas.add(it) }
            return this
        }

        override fun preparar(): Boolean {
            guion.add("preparar")
            return if (prepararRespuestas.isNotEmpty()) prepararRespuestas.removeFirst() else true
        }

        override fun descartar(): Boolean {
            guion.add("descartar")
            return if (descartarRespuestas.isNotEmpty()) descartarRespuestas.removeFirst() else true
        }

        override fun pedirToken(requestHash: String): IntentoToken {
            guion.add("pedir")
            excepcionPedir?.let { throw it }
            return if (pedirRespuestas.isNotEmpty()) {
                pedirRespuestas.removeFirst()
            } else {
                IntentoToken.Ok("token-por-defecto")
            }
        }
    }

    @Test
    fun proveedorValidoDevuelveElTokenSinRecuperacion() {
        val ops = OpsFake().conPedir(IntentoToken.Ok("tok-valido"))
        val fuente = RecuperacionProveedor(ops)

        assertEquals("tok-valido", fuente.tokenFor("hash-1"))
        assertEquals(listOf("pedir"), ops.guion)
    }

    @Test
    fun proveedorExpiradoSeDescartaPreparaNuevoYReintentaUnaVez() {
        val ops = OpsFake().conPedir(
            IntentoToken.ProveedorInvalido,
            IntentoToken.Ok("tok-nuevo")
        )
        val fuente = RecuperacionProveedor(ops)

        assertEquals("tok-nuevo", fuente.tokenFor("hash-1"))
        // Flujo completo de recuperación, UN reintento.
        assertEquals(listOf("pedir", "descartar", "preparar", "pedir"), ops.guion)
    }

    @Test
    fun recuperacionFallidaDevuelveNullSinReintentos() {
        val ops = OpsFake()
            .conPedir(IntentoToken.ProveedorInvalido)
            .conPreparar(false) // no se pudo preparar el proveedor nuevo
        val fuente = RecuperacionProveedor(ops)

        assertNull(fuente.tokenFor("hash-1"))
        // Sin proveedor nuevo no hay reintento: una sola petición.
        assertEquals(listOf("pedir", "descartar", "preparar"), ops.guion)
    }

    @Test
    fun segundoIntentoFallidoNoGeneraMasReintentos() {
        val ops = OpsFake().conPedir(
            IntentoToken.ProveedorInvalido,
            IntentoToken.ProveedorInvalido // el reintento TAMBIÉN falla
        )
        val fuente = RecuperacionProveedor(ops)

        assertNull(fuente.tokenFor("hash-1"))
        // UNA sola recuperación y UN reintento: jamás un bucle.
        assertEquals(listOf("pedir", "descartar", "preparar", "pedir"), ops.guion)
    }

    @Test
    fun errorNoRelacionadoConLaExpiracionNoProvocaRecuperacion() {
        val ops = OpsFake().conPedir(IntentoToken.Error) // red, timeout…
        val fuente = RecuperacionProveedor(ops)

        assertNull(fuente.tokenFor("hash-1"))
        // Sin descartar ni preparar: los errores generales no se
        // convierten en reintentos.
        assertEquals(listOf("pedir"), ops.guion)
    }

    @Test
    fun excepcionDesconocidaNoProvocaReintentos() {
        val ops = OpsFake()
        ops.excepcionPedir = RuntimeException("fallo desconocido")
        val fuente = RecuperacionProveedor(ops)

        assertNull(fuente.tokenFor("hash-1"))
        assertEquals(listOf("pedir"), ops.guion)
    }

    @Test
    fun proveedorYaReemplazadoPorOtroHiloSeReutilizaSinPrepararDeMas() {
        // Si otro hilo ya descartó y reemplazó el proveedor
        // (descartar() == false), este reintento usa el proveedor
        // nuevo directamente: NO se prepara otro de más.
        val ops = OpsFake()
            .conPedir(IntentoToken.ProveedorInvalido, IntentoToken.Ok("tok-nuevo"))
            .conDescartar(false) // otro hilo ya lo descartó
        val fuente = RecuperacionProveedor(ops)

        assertEquals("tok-nuevo", fuente.tokenFor("hash-1"))
        assertEquals(listOf("pedir", "descartar", "pedir"), ops.guion)
    }
}
