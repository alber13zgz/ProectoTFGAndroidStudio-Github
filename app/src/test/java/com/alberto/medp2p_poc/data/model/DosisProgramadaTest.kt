package com.alberto.medp2p_poc.data.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DosisProgramadaTest {

    private val h = 3_600_000L
    private val inicio = 1_000 * h
    private val pauta = Pauta(id = "p1", pacientePeerId = "pac", autorPeerId = "c1",
        medicacion = "Ibuprofeno", dosis = "400 mg", intervaloHoras = 8,
        fechaInicio = inicio, fechaFin = inicio + 72 * h)

    // Dos cuidadores que registran en momentos distintos de la misma franja obtienen el mismo identificador
    @Test
    fun mismaFranja_mismaDosis() {
        assertEquals(inicio + 8 * h, DosisProgramada.actual(pauta, inicio + 8 * h + 10 * 60_000))
        assertEquals(inicio + 8 * h, DosisProgramada.actual(pauta, inicio + 14 * h + 59 * 60_000))
    }

    // Se admite registrar hasta una hora antes de la hora prevista
    @Test
    fun tomaAdelantada_cuentaParaLaSiguienteDosis() {
        assertEquals(inicio + 8 * h, DosisProgramada.actual(pauta, inicio + 7 * h + 30 * 60_000))
        assertEquals(inicio, DosisProgramada.actual(pauta, inicio + 6 * h))
    }

    @Test
    fun fueraDeLaPauta_noHayDosis() {
        assertNull(DosisProgramada.actual(pauta, inicio - 2 * h))
        assertNull(DosisProgramada.actual(pauta, inicio + 73 * h))
    }

    // Antes, una pauta "cada 8 h" quedaba como hecha todo el día tras la primera toma
    @Test
    fun cadaDosisDelDiaEsDistinta() {
        val dosis = listOf(1, 9, 17).map { DosisProgramada.actual(pauta, inicio + it * h) }
        assertEquals(listOf(inicio, inicio + 8 * h, inicio + 16 * h), dosis)
    }

    // Recordatorios: las horas previstas dentro de un intervalo, sin salirse de la pauta
    @Test
    fun entre_devuelveLasDosisDelIntervalo() {
        assertEquals(listOf(inicio + 8 * h, inicio + 16 * h), DosisProgramada.entre(pauta, inicio + 1, inicio + 16 * h))
        assertEquals(listOf(inicio), DosisProgramada.entre(pauta, inicio - 5 * h, inicio + 2 * h))
        assertEquals(emptyList<Long>(), DosisProgramada.entre(pauta, inicio + 80 * h, inicio + 90 * h))
        assertEquals(10, DosisProgramada.entre(pauta, 0, Long.MAX_VALUE / 2).size)   // 72 h / 8 h + 1
    }

    // Dosis omitidas: las anteriores a la que toca ahora, dentro de la ventana; nunca la actual
    @Test
    fun anteriores_sonLasDosisPasadasSinLaActual() {
        val ahora = inicio + 17 * h                       // toca la dosis de las 16 h
        assertEquals(listOf(inicio, inicio + 8 * h), DosisProgramada.anteriores(pauta, ahora, 24 * h))
        assertEquals(listOf(inicio + 8 * h), DosisProgramada.anteriores(pauta, ahora, 10 * h))
    }

    // Si se adelanta la siguiente dosis (tolerancia), la anterior sigue contando como pasada
    @Test
    fun anteriores_conLaSiguienteAdelantada() {
        val ahora = inicio + 7 * h + 30 * 60_000          // ya cuenta como la dosis de las 8 h
        assertEquals(listOf(inicio), DosisProgramada.anteriores(pauta, ahora, 24 * h))
    }

    // Una pauta terminada: todas sus dosis de la ventana son anteriores
    @Test
    fun anteriores_pautaTerminada() {
        val ahora = inicio + 80 * h
        assertEquals(listOf(inicio + 64 * h, inicio + 72 * h), DosisProgramada.anteriores(pauta, ahora, 20 * h))
    }
}
