package com.alberto.medp2p_poc.data.p2p.protocolo

// ══════════════════════════════════════════════════════════════════════
// Política de la cola de envío (tabla cola_envio). Todo mensaje se guarda
// en local ANTES de enviarse y se reintenta hasta recibir un acuse firmado.
//
//   - ACK firmado            → ENTREGADO (no se vuelve a enviar).
//   - REJECTED / sin clave   → RECHAZADO (no tiene sentido reintentarlo).
//   - PEER_OFFLINE, STALE_KEY, error de red o respuesta sin verificar
//                            → sigue PENDIENTE y se reintenta más tarde.
//
// Los mensajes se envían en el orden en que se crearon. Si un destinatario
// no está disponible, se saltan sus siguientes mensajes en esa vuelta para
// que no le lleguen desordenados (por ejemplo, una toma antes que su pauta).
// Un mensaje con más de 29 días se da por caducado: el receptor lo
// rechazaría igualmente al pasar de los 30 días de validez.
// ══════════════════════════════════════════════════════════════════════

data class MensajePendiente(
    val msgId: String,
    val destPeerId: String,
    val tipo: String,
    val contenido: String,
    val creadoEn: Long
)

enum class ResultadoEnvio { ENTREGADO, RECHAZADO, PENDIENTE }

object PoliticaCola {

    const val MARGEN_CADUCIDAD_MS = 24L * 60 * 60 * 1000

    fun caducado(creadoEn: Long, ahora: Long): Boolean =
        creadoEn < ahora - ValidadorSobres.MAX_ANTIGUEDAD_MS + MARGEN_CADUCIDAD_MS

    fun clasificar(respuesta: String): ResultadoEnvio = when (respuesta) {
        Respuesta.ACK -> ResultadoEnvio.ENTREGADO
        Respuesta.REJECTED, Respuesta.SIN_CLAVE -> ResultadoEnvio.RECHAZADO
        else -> ResultadoEnvio.PENDIENTE
    }

    /**
     * Intenta enviar los pendientes en orden. [enviar] devuelve la respuesta
     * (Respuesta.*) y [anotar] recibe el resultado de cada mensaje intentado.
     * Devuelve cuántos se entregaron.
     */
    suspend fun vaciar(
        pendientes: List<MensajePendiente>,
        enviar: suspend (MensajePendiente) -> String,
        anotar: (MensajePendiente, ResultadoEnvio, String) -> Unit
    ): Int {
        val noDisponibles = mutableSetOf<String>()
        var entregados = 0
        for (m in pendientes.sortedBy { it.creadoEn }) {
            if (m.destPeerId in noDisponibles) continue
            val respuesta = enviar(m)
            val resultado = clasificar(respuesta)
            if (resultado == ResultadoEnvio.PENDIENTE) noDisponibles += m.destPeerId
            if (resultado == ResultadoEnvio.ENTREGADO) entregados++
            anotar(m, resultado, respuesta)
        }
        return entregados
    }
}
