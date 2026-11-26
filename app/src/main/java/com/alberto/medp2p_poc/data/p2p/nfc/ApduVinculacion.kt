package com.alberto.medp2p_poc.data.p2p.nfc

// Vinculación por NFC con Host Card Emulation: el móvil del paciente actúa como
// tarjeta y responde al SELECT del cuidador (AID propio) con el mismo código de
// un solo uso del QR, o con 6A 82 si no lo está mostrando.
object ApduVinculacion {

    /** AID propietario (empieza por F0, rango reservado a aplicaciones privadas): "F0" + "MEDP2P". */
    val AID: ByteArray = byteArrayOf(0xF0.toByte(), 0x4D, 0x45, 0x44, 0x50, 0x32, 0x50)
    const val AID_HEX = "F04D4544503250"

    private val OK = byteArrayOf(0x90.toByte(), 0x00)
    val NO_DISPONIBLE = byteArrayOf(0x6A, 0x82.toByte())        // file or application not found
    val COMANDO_DESCONOCIDO = byteArrayOf(0x6D, 0x00)            // instruction not supported

    /** Comando SELECT que envía el lector (móvil del cuidador). */
    fun comandoSelect(): ByteArray =
        byteArrayOf(0x00, 0xA4.toByte(), 0x04, 0x00, AID.size.toByte()) + AID + byteArrayOf(0x00)

    fun esSelectDeEstaApp(apdu: ByteArray): Boolean {
        if (apdu.size < 5 + AID.size) return false
        val cabecera = apdu[0] == 0x00.toByte() && apdu[1] == 0xA4.toByte() && apdu[2] == 0x04.toByte()
        val lc = apdu[4].toInt() and 0xFF
        return cabecera && lc == AID.size && apdu.copyOfRange(5, 5 + lc).contentEquals(AID)
    }

    /** Respuesta del móvil del paciente a un comando recibido. */
    fun responder(apdu: ByteArray, codigoActual: String?): ByteArray = when {
        !esSelectDeEstaApp(apdu) -> COMANDO_DESCONOCIDO
        codigoActual == null -> NO_DISPONIBLE
        else -> codigoActual.toByteArray(Charsets.UTF_8) + OK
    }

    /** El lector extrae el código de la respuesta, o null si no la hay o el estado no es 90 00. */
    fun leerRespuesta(respuesta: ByteArray?): String? {
        if (respuesta == null || respuesta.size <= 2) return null
        val estado = respuesta.copyOfRange(respuesta.size - 2, respuesta.size)
        if (!estado.contentEquals(OK)) return null
        return String(respuesta, 0, respuesta.size - 2, Charsets.UTF_8)
    }
}
