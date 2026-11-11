package com.alberto.medp2p_poc.data.p2p.nfc

// ══════════════════════════════════════════════════════════════════════
// Vinculación por NFC entre dos móviles (alternativa al QR).
//
// Android Beam, que permitía enviar datos de un móvil a otro, se eliminó en
// Android 10. Por eso se usa Host Card Emulation (HCE): el móvil del paciente
// se comporta como una tarjeta sin contacto (ISO 7816-4 sobre ISO-DEP) y el
// del cuidador la lee en modo lector.
//
// Intercambio (un único comando):
//   cuidador → paciente:  SELECT por AID   00 A4 04 00 | Lc | AID | 00
//   paciente → cuidador:  <código de vinculación UTF-8> 90 00
//                         6A 82 si el paciente no está mostrando su código
//
// Transporta exactamente el mismo código de un solo uso que el QR (caduca a
// los 15 min) y solo mientras el paciente tiene abierto el diálogo de
// vinculación. El alcance del NFC (unos 4 cm) mantiene la garantía del QR:
// hay que estar físicamente junto al paciente.
// ══════════════════════════════════════════════════════════════════════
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
