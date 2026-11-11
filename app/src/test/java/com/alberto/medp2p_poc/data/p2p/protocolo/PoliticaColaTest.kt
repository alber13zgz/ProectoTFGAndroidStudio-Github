package com.alberto.medp2p_poc.data.p2p.protocolo

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// Cola de envío offline-first: qué se reintenta, qué se descarta y en qué orden
class PoliticaColaTest {

    private fun m(id: String, dest: String, t: Long) = MensajePendiente(id, dest, TipoMensaje.REGISTRO_TOMA, "{}", t)

    @Test
    fun clasificacionDeRespuestas() {
        assertEquals(ResultadoEnvio.ENTREGADO, PoliticaCola.clasificar(Respuesta.ACK))
        assertEquals(ResultadoEnvio.RECHAZADO, PoliticaCola.clasificar(Respuesta.REJECTED))
        assertEquals(ResultadoEnvio.RECHAZADO, PoliticaCola.clasificar(Respuesta.SIN_CLAVE))
        // Se reintentan: destino desconectado, clave renovada, red caída o acuse no verificable
        listOf(Respuesta.PEER_OFFLINE, Respuesta.STALE_KEY, Respuesta.ERROR).forEach {
            assertEquals(ResultadoEnvio.PENDIENTE, PoliticaCola.clasificar(it))
        }
    }

    // Si un destino no está disponible, sus siguientes mensajes esperan (no llegan desordenados),
    // pero los de otros destinos se siguen enviando
    @Test
    fun ordenPorDestino() = runBlocking {
        val enviados = mutableListOf<String>()
        val resultados = mutableMapOf<String, ResultadoEnvio>()
        val pendientes = listOf(m("p2", "B", 2), m("p1", "A", 1), m("p3", "A", 3), m("p4", "B", 4))
        val entregados = PoliticaCola.vaciar(pendientes,
            enviar = { enviados += it.msgId; if (it.destPeerId == "A") Respuesta.PEER_OFFLINE else Respuesta.ACK },
            anotar = { msg, r, _ -> resultados[msg.msgId] = r })
        assertEquals(listOf("p1", "p2", "p4"), enviados)        // p3 no se intenta: A está desconectado
        assertEquals(2, entregados)
        assertEquals(ResultadoEnvio.PENDIENTE, resultados["p1"])
        assertFalse("p3" in resultados)
    }

    // Un mensaje se da por caducado un día antes de que el receptor lo rechazara (30 días)
    @Test
    fun caducidad() {
        val dia = 24L * 3_600_000
        val ahora = 100 * dia
        assertFalse(PoliticaCola.caducado(ahora - 28 * dia, ahora))
        assertTrue(PoliticaCola.caducado(ahora - 29 * dia - 1, ahora))
    }
}
