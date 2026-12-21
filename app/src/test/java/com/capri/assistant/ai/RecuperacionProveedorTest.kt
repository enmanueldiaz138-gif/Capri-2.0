package com.capri.assistant.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.atomic.AtomicInteger

/**
 * PRUEBAS DE PLAY INTEGRITY — RECUPERACIÓN DEL PROVEEDOR (Etapa 9.7,
 * corrección de auditoría B y corrección de la carrera de
 * concurrencia de `ultimoProveedorFallido`).
 *
 * El proveedor `StandardIntegrityTokenProvider` puede expirar. Cada
 * fallo `ProveedorInvalido` viaja asociado a la IDENTIDAD del
 * proveedor que lo produjo; solo esa instancia puede descartarse, y
 * solo si todavía es la vigente. Así, un fallo tardío de una
 * generación anterior jamás sobrescribe el estado ni impide
 * descartar a un proveedor nuevo que también falló.
 *
 * Sigue garantizado: UN reintento por solicitud máximo, sin
 * reintentos ilimitados, sin recuperación ante errores generales, y
 * fallback LOCAL_ENGINE (null) cuando la recuperación no es posible.
 *
 * Dependencias simuladas inyectadas: los fakes implementan NUESTRA
 * interfaz [OperacionesProveedor], nunca los tipos de Google.
 */
class RecuperacionProveedorTest {

    /**
     * Simulación determinista del proveedor: un proveedor "vigente"
     * con identidad, generaciones nuevas al preparar, y descarte
     * SOLO de la identidad exacta que falló si aún es la vigente
     * (misma semántica que la cadena real). Guion de llamadas para
     * verificar los pasos exactos.
     */
    private open class OpsFake : OperacionesProveedor {
        val guion = mutableListOf<String>()
        val descartados = mutableListOf<Any>()
        var proveedorVigente: Any = "P1"
        var preparaciones: Int = 0
            private set
        private var contadorGeneraciones = 1
        private val pedirRespuestas = ArrayDeque<IntentoToken>()
        private val prepararRespuestas = ArrayDeque<Boolean>()
        var excepcionPedir: RuntimeException? = null

        fun conPedir(vararg respuestas: IntentoToken): OpsFake {
            respuestas.forEach { pedirRespuestas.add(it) }
            return this
        }

        fun conPreparar(vararg respuestas: Boolean): OpsFake {
            respuestas.forEach { prepararRespuestas.add(it) }
            return this
        }

        override fun preparar(): Boolean {
            guion.add("preparar")
            val ok = if (prepararRespuestas.isNotEmpty()) prepararRespuestas.removeFirst() else true
            if (ok) {
                contadorGeneraciones += 1
                proveedorVigente = "P$contadorGeneraciones"
                preparaciones += 1
            }
            return ok
        }

        override fun descartar(identidad: Any): Boolean {
            guion.add("descartar")
            // SÓLO el proveedor exacto que falló, y sólo si todavía
            // es el vigente (la semántica que corrige la carrera). En
            // la cadena real la identidad es la instancia exacta del
            // proveedor (comparación por referencia); aquí las
            // generaciones son tokens de valor y se comparan por
            // igualdad, que modela la misma semántica.
            return if (identidad == proveedorVigente) {
                descartados.add(identidad)
                proveedorVigente = VACIO
                true
            } else {
                false
            }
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

        private companion object {
            /** Centinela: sin proveedor vigente. */
            val VACIO: Any = Any()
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
            IntentoToken.ProveedorInvalido("P1"),
            IntentoToken.Ok("tok-nuevo")
        )
        val fuente = RecuperacionProveedor(ops)

        assertEquals("tok-nuevo", fuente.tokenFor("hash-1"))
        // Flujo completo de recuperación, UN reintento.
        assertEquals(listOf("pedir", "descartar", "preparar", "pedir"), ops.guion)
        assertEquals(listOf("P1"), ops.descartados)
    }

    @Test
    fun recuperacionFallidaDevuelveNullSinReintentos() {
        val ops = OpsFake()
            .conPedir(IntentoToken.ProveedorInvalido("P1"))
            .conPreparar(false) // no se pudo preparar el proveedor nuevo
        val fuente = RecuperacionProveedor(ops)

        assertNull(fuente.tokenFor("hash-1"))
        // Sin proveedor nuevo no hay reintento: una sola petición.
        assertEquals(listOf("pedir", "descartar", "preparar"), ops.guion)
    }

    @Test
    fun segundoIntentoFallidoNoGeneraMasReintentos() {
        val ops = OpsFake().conPedir(
            IntentoToken.ProveedorInvalido("P1"),
            IntentoToken.ProveedorInvalido("P2") // el reintento TAMBIÉN falla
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

    // ── Carrera de concurrencia: identidad exacta del proveedor ────

    @Test
    fun falloTardioDeUnProveedorAntiguoNoDescartaElNuevo() {
        // Otro hilo ya sustituyó P1 por P2. El fallo de una solicitud
        // que volaba con P1 llega TARDE: no debe retirar a P2.
        val ops = OpsFake()
        ops.proveedorVigente = "P2"
        val fuente = RecuperacionProveedor(ops)

        val resultado = ops
            .conPedir(
                IntentoToken.ProveedorInvalido("P1"), // fallo tardío de P1
                IntentoToken.Ok("tok-con-P2")
            )
            .let { fuente.tokenFor("hash-1") }

        assertEquals("tok-con-P2", resultado)
        // NUNCA se descarta un proveedor nuevo por un fallo antiguo…
        assertEquals(emptyList<Any>(), ops.descartados)
        assertEquals("P2", ops.proveedorVigente)
        // …y no hubo preparación extra: [pedir, descartar(falso), pedir].
        assertEquals(listOf("pedir", "descartar", "pedir"), ops.guion)
        assertEquals(0, ops.preparaciones)
    }

    @Test
    fun dosGeneracionesQueFallanCadaUnaSeTrataPorSuIdentidad() {
        // Generación P1 falla → se recupera a P2, que TAMBIÉN falla:
        // como máximo un reintento por solicitud → null.
        val ops = OpsFake()
        val fuente = RecuperacionProveedor(ops)

        ops.conPedir(
            IntentoToken.ProveedorInvalido("P1"),
            IntentoToken.ProveedorInvalido("P2")
        )
        assertNull(fuente.tokenFor("hash-1"))
        assertEquals(listOf("pedir", "descartar", "preparar", "pedir"), ops.guion)
        assertEquals(listOf("P1"), ops.descartados)

        // Nueva solicitud: falla la generación vigente P2. Pese al
        // fallo anterior de P1, P2 se descarta correctamente (cada
        // fallo viaja con SU identidad) y la recuperación a P3
        // funciona.
        ops.guion.clear()
        ops.conPedir(
            IntentoToken.ProveedorInvalido("P2"),
            IntentoToken.Ok("tok-con-P3")
        )
        assertEquals("tok-con-P3", fuente.tokenFor("hash-2"))
        assertEquals(listOf("pedir", "descartar", "preparar", "pedir"), ops.guion)
        assertEquals(listOf("P1", "P2"), ops.descartados)
        assertEquals(2, ops.preparaciones)
    }

    @Test
    fun falloTardioDeP1NoImpideDescartarElVigenteP2QueTambienFallo() {
        // REGRESIÓN de la carrera: dos solicitudes caen con
        // generaciones distintas. La solicitud lenta (P1) falla
        // tarde, cuando el vigente P2 también está inválido. El fallo
        // antiguo NO debe impedir que la otra solicitud descarte P2.
        val ops = OpsFake()
        ops.proveedorVigente = "P2"
        val fuente = RecuperacionProveedor(ops)

        // Solicitud lenta: su reintento usa el vigente P2, que
        // también falla → null (un solo reintento, sin bucles).
        ops.conPedir(
            IntentoToken.ProveedorInvalido("P1"), // fallo tardío
            IntentoToken.ProveedorInvalido("P2")  // el reintento con el vigente
        )
        assertNull(fuente.tokenFor("hash-lento"))
        assertEquals(listOf("pedir", "descartar", "pedir"), ops.guion)
        assertEquals(emptyList<Any>(), ops.descartados)

        // Solicitud rápida: falla con la identidad del vigente P2 y
        // DEBE poder descartarlo (con el marcador compartido antiguo
        // esto fallaba y P2 nunca se retiraba).
        ops.guion.clear()
        ops.conPedir(
            IntentoToken.ProveedorInvalido("P2"),
            IntentoToken.Ok("tok-con-P3")
        )
        assertEquals("tok-con-P3", fuente.tokenFor("hash-rapido"))
        assertEquals(listOf("pedir", "descartar", "preparar", "pedir"), ops.guion)
        assertEquals(listOf("P2"), ops.descartados)
    }

    @Test
    fun dosSolicitudesConcurrentesConElMismoProveedorPreparanUnSoloProveedorNuevo() {
        // Ambas solicitudes caen con el MISMO proveedor P1 (forzado
        // con una barrera: determinista, sin esperas por tiempo). La
        // recuperación se serializa: P1 se descarta UNA vez y solo se
        // prepara UN proveedor nuevo; ambas obtienen token.
        val barrera = CyclicBarrier(2)
        val ops = OpsConcurrenteFake(barrera)
        val fuente = RecuperacionProveedor(ops)
        val resultados = arrayOfNulls<String>(2)

        val hilos = (0..1).map { indice ->
            Thread({
                resultados[indice] = fuente.tokenFor("hash-$indice")
            }, "capri-integridad-$indice").apply {
                isDaemon = true
                start()
            }
        }
        hilos.forEach { it.join(5_000) }

        assertNotNull("la solicitud 0 debía obtener token", resultados[0])
        assertNotNull("la solicitud 1 debía obtener token", resultados[1])
        // P1 se descartó UNA sola vez…
        assertEquals(listOf<Any>("P1"), ops.descartados)
        // …y solo se preparó UN proveedor nuevo (sin duplicados).
        assertEquals(1, ops.preparaciones.get())
        // Sin reintentos ilimitados: 2 fallos + 2 reintentos, nada más.
        assertEquals(4, ops.peticiones.get())
    }

    /**
     * Fake concurrente: las primeras DOS peticiones se sincronizan en
     * la barrera y fallan con la identidad del proveedor vigente
     * (P1); el resto devuelve token. Hilos seguros.
     */
    private class OpsConcurrenteFake(
        private val barrera: CyclicBarrier
    ) : OperacionesProveedor {
        val descartados = mutableListOf<Any>()
        val preparaciones = AtomicInteger(0)
        val peticiones = AtomicInteger(0)
        private var vigente: Any? = "P1"

        override fun preparar(): Boolean {
            synchronized(this) {
                if (vigente == null) {
                    vigente = "P${preparaciones.incrementAndGet() + 1}"
                }
            }
            return true
        }

        override fun descartar(identidad: Any): Boolean {
            synchronized(this) {
                return if (identidad == vigente) {
                    descartados.add(identidad)
                    vigente = null
                    true
                } else {
                    false
                }
            }
        }

        override fun pedirToken(requestHash: String): IntentoToken {
            val numero = peticiones.incrementAndGet()
            return if (numero <= 2) {
                // Fuerza el intercalado: ambas caen con P1.
                barrera.await(5, java.util.concurrent.TimeUnit.SECONDS)
                IntentoToken.ProveedorInvalido("P1")
            } else {
                IntentoToken.Ok("tok-$numero")
            }
        }
    }
}
