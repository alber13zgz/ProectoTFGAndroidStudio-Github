package com.alberto.medp2p_poc.data.p2p.nfc

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

// Intercambio NFC (HCE) entre el móvil del cuidador (lector) y el del paciente (tarjeta)
class ApduVinculacionTest {

    private val codigo = "12D3KooWExample#tokentokentokentokento#1#clave"

    @Test
    fun pacienteMostrandoCodigo_loEnvia() {
        val respuesta = ApduVinculacion.responder(ApduVinculacion.comandoSelect(), codigo)
        assertEquals(codigo, ApduVinculacion.leerRespuesta(respuesta))
    }

    // Con el diálogo cerrado no se revela nada
    @Test
    fun sinDialogoAbierto_noHayCodigo() {
        val respuesta = ApduVinculacion.responder(ApduVinculacion.comandoSelect(), null)
        assertArrayEquals(ApduVinculacion.NO_DISPONIBLE, respuesta)
        assertNull(ApduVinculacion.leerRespuesta(respuesta))
    }

    // Un lector que pregunta por otra aplicación (otro AID) no obtiene el código
    @Test
    fun otroAid_seRechaza() {
        val otro = byteArrayOf(0x00, 0xA4.toByte(), 0x04, 0x00, 0x07, 0xA0.toByte(), 0, 0, 0, 0x03, 0x10, 0x10, 0x00)
        assertArrayEquals(ApduVinculacion.COMANDO_DESCONOCIDO, ApduVinculacion.responder(otro, codigo))
        assertArrayEquals(ApduVinculacion.COMANDO_DESCONOCIDO, ApduVinculacion.responder(byteArrayOf(0x00), codigo))
    }

    @Test
    fun respuestaVaciaOConError_esNull() {
        assertNull(ApduVinculacion.leerRespuesta(null))
        assertNull(ApduVinculacion.leerRespuesta(byteArrayOf(0x90.toByte(), 0x00)))
        assertNull(ApduVinculacion.leerRespuesta("abc".toByteArray() + byteArrayOf(0x6A, 0x82.toByte())))
    }

    // El código completo cabe en una respuesta APDU corta (máximo 256 bytes)
    @Test
    fun codigoRealCabeEnUnaRespuesta() {
        val real = "12D3KooWGYM8gTNoodKe3YqBAoxanGLJS44YsA118iD2juHtuXhV#" + "A".repeat(22) + "#123#" + "B".repeat(43)
        assert(ApduVinculacion.responder(ApduVinculacion.comandoSelect(), real).size <= 256)
    }
}
