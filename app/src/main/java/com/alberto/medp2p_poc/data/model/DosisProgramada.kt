package com.alberto.medp2p_poc.data.model

// ══════════════════════════════════════════════════════════════════════
// Identificador común de la toma programada.
//
// Cada pauta define una serie de dosis previstas: fechaInicio + k · intervalo.
// Una toma se asocia a la hora prevista de su dosis (dosisProgramada), que
// todos los dispositivos calculan igual a partir de la pauta. Así, si dos
// cuidadores registran la misma dosis, ambas tomas comparten el par
// (pautaId, dosisProgramada) y el conflicto se detecta de forma exacta.
//
// Se admite registrar una dosis un poco antes de su hora (tolerancia: una
// hora o un cuarto del intervalo, lo que sea menor).
// ══════════════════════════════════════════════════════════════════════
object DosisProgramada {

    private const val HORA_MS = 3_600_000L
    private const val TOLERANCIA_MAX_MS = HORA_MS

    fun intervaloMs(pauta: Pauta): Long = pauta.intervaloHoras.coerceAtLeast(1) * HORA_MS

    private fun toleranciaMs(intervaloMs: Long): Long = minOf(TOLERANCIA_MAX_MS, intervaloMs / 4)

    /**
     * Hora prevista de la dosis que corresponde al instante [t], o null si
     * en ese momento la pauta no está vigente.
     */
    fun actual(pauta: Pauta, t: Long): Long? {
        val intervalo = intervaloMs(pauta)
        val desplazado = t - pauta.fechaInicio + toleranciaMs(intervalo)
        if (desplazado < 0 || t > pauta.fechaFin) return null
        val dosis = pauta.fechaInicio + Math.floorDiv(desplazado, intervalo) * intervalo
        return if (dosis > pauta.fechaFin) null else dosis
    }

    /** Horas previstas de las dosis de la pauta en el intervalo [desde, hasta]. */
    fun entre(pauta: Pauta, desde: Long, hasta: Long): List<Long> {
        val intervalo = intervaloMs(pauta)
        val inicio = maxOf(desde, pauta.fechaInicio)
        val fin = minOf(hasta, pauta.fechaFin)
        if (inicio > fin) return emptyList()
        var k = Math.floorDiv(inicio - pauta.fechaInicio + intervalo - 1, intervalo)
        val dosis = mutableListOf<Long>()
        while (true) {
            val t = pauta.fechaInicio + k * intervalo
            if (t > fin) break
            dosis += t
            k++
        }
        return dosis
    }

    /**
     * Dosis anteriores a la que toca ahora dentro de las últimas [ventanaMs]:
     * las candidatas a "omitidas" si no tienen ninguna toma registrada. Así una
     * dosis olvidada no desaparece sin rastro cuando llega la siguiente.
     */
    fun anteriores(pauta: Pauta, ahora: Long, ventanaMs: Long): List<Long> {
        val limite = actual(pauta, ahora) ?: (ahora + 1)
        return entre(pauta, ahora - ventanaMs, ahora).filter { it < limite }
    }
}

/**
 * Dosis prevista pendiente de administrar (una alerta del panel). [omitida]:
 * dosis anterior a la actual que nadie registró (se puede registrar tarde).
 */
data class AlertaDosis(val pauta: Pauta, val dosisProgramada: Long, val omitida: Boolean = false)

/** Misma dosis prevista registrada más de una vez: posible sobredosificación. */
data class ConflictoDosis(
    val pautaId: String,
    val pacientePeerId: String,
    val medicacion: String,
    val dosisProgramada: Long,
    val veces: Int
)
