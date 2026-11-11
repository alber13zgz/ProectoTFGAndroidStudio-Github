package com.alberto.medp2p_poc.data.p2p.protocolo

import com.alberto.medp2p_poc.data.p2p.CryptoUtils

// ══════════════════════════════════════════════════════════════════════
// Primera etapa de la recepción: autenticidad y vigencia del sobre, antes
// de descifrar nada. Rechaza:
//   - versiones de formato distintas,
//   - sobres dirigidos a otro dispositivo o con remitente igual al receptor,
//   - marcas de tiempo más de 5 minutos en el futuro o de más de 30 días,
//   - firmas Ed25519 que no corresponden al senderPeerId.
// Después, el registro de mensajes recibidos detecta las repeticiones.
// ══════════════════════════════════════════════════════════════════════
object ValidadorSobres {

    /** Tolerancia a relojes desincronizados entre móviles. */
    const val MAX_DESFASE_MS = 5L * 60 * 1000
    /** Ventana de validez: amplia porque un sobre puede pasar días en una cola sin conexión. */
    const val MAX_ANTIGUEDAD_MS = 30L * 24 * 60 * 60 * 1000

    /** Devuelve el motivo de rechazo, o null si el sobre es auténtico y vigente. */
    fun validar(env: P2PEnvelope, propioPeerId: String, ahora: Long): String? = when {
        env.version != Sobres.VERSION              -> "versión ${env.version} no soportada"
        env.destPeerId != propioPeerId             -> "destino distinto de este dispositivo"
        env.senderPeerId == propioPeerId           -> "remitente igual al receptor"
        env.msgId.isBlank() || env.msgId.length > 64 -> "identificador de mensaje inválido"
        env.timestamp > ahora + MAX_DESFASE_MS     -> "marca de tiempo en el futuro"
        env.timestamp < ahora - MAX_ANTIGUEDAD_MS  -> "mensaje caducado"
        !CryptoUtils.verifySignature(env.senderPeerId, Sobres.bytesFirmados(env), env.signature) ->
            "firma Ed25519 inválida o no corresponde al senderPeerId"
        else -> null
    }

    /** Comprueba un acuse: solo vale si lo firma el destinatario esperado para ESTE mensaje. */
    fun acuseValido(acuse: P2PReceipt, enviado: P2PEnvelope): Boolean =
        acuse.version == Sobres.VERSION &&
            acuse.msgId == enviado.msgId &&
            acuse.receiverPeerId == enviado.destPeerId &&
            CryptoUtils.verifySignature(
                enviado.destPeerId,
                Sobres.bytesAcuse(acuse.version, acuse.status, acuse.msgId, acuse.receiverPeerId, enviado.senderPeerId),
                acuse.signature
            )
}

/** Registro de identificadores ya procesados (tabla mensaje_recibido). */
interface RegistroRecibidos {
    /** Guarda el msgId; devuelve false si ya estaba (el mensaje es una repetición). */
    fun registrar(msgId: String, emisor: String, ahora: Long): Boolean
    /** Libera un msgId cuyo procesamiento falló, para reevaluar un reenvío legítimo. */
    fun olvidar(msgId: String)
}
