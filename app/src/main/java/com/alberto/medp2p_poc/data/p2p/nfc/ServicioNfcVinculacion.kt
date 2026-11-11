package com.alberto.medp2p_poc.data.p2p.nfc

import android.nfc.cardemulation.HostApduService
import android.os.Bundle
import android.util.Log

/**
 * PACIENTE: responde por NFC (HCE) con su código de vinculación. Solo hay
 * código mientras el diálogo «Compartir mi código» está abierto; el resto
 * del tiempo responde «no disponible» y no revela nada.
 */
class ServicioNfcVinculacion : HostApduService() {

    companion object {
        /** Lo pone la pantalla del paciente al abrir el diálogo y lo borra al cerrarlo. */
        @Volatile var codigoActual: String? = null
    }

    override fun processCommandApdu(commandApdu: ByteArray, extras: Bundle?): ByteArray {
        val respuesta = ApduVinculacion.responder(commandApdu, codigoActual)
        Log.i("P2P_NFC", if (codigoActual != null && ApduVinculacion.esSelectDeEstaApp(commandApdu))
            "Código de vinculación enviado por NFC" else "Petición NFC sin código disponible")
        return respuesta
    }

    override fun onDeactivated(reason: Int) = Unit
}
