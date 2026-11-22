package com.alberto.medp2p_poc.data.p2p.protocolo

import com.alberto.medp2p_poc.data.p2p.CryptoUtils
import com.alberto.medp2p_poc.data.p2p.EncryptionKeyBundle
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

// ══════════════════════════════════════════════════════════════════════
// PROTOCOLO /medp2p/registro/1.0.0 — formato del sobre, versión 4.
//
// En claro solo viaja lo que el relay necesita para enrutar y el receptor
// para validar antes de descifrar: versión, identificador, fecha, emisor y
// destino. El TIPO de mensaje va dentro de la parte cifrada, y el contenido
// se rellena hasta un múltiplo de 1 KB, de modo que el relay no puede saber
// si un sobre es una toma, una pauta o una vinculación, ni deducirlo por
// su tamaño exacto.
// ══════════════════════════════════════════════════════════════════════

/** Tipos de mensaje (viajan cifrados dentro de [ContenidoSobre]). */
object TipoMensaje {
    const val VINCULAR_CUIDADOR    = "VINCULAR_CUIDADOR"     // cuidador → paciente
    const val DESVINCULAR_CUIDADOR = "DESVINCULAR_CUIDADOR"  // cuidador → paciente: el cuidador se da de baja
    const val DESVINCULAR_PACIENTE = "DESVINCULAR_PACIENTE"  // paciente → cuidador: el paciente lo desvincula
    const val NUEVA_PAUTA          = "NUEVA_PAUTA"
    const val REGISTRO_TOMA        = "REGISTRO_TOMA"
    const val SUSPENDER_PAUTA      = "SUSPENDER_PAUTA"
    const val ANULAR_TOMA          = "ANULAR_TOMA"
    const val NOTA_CLINICA         = "NOTA_CLINICA"
    const val ACTUALIZAR_CLAVE     = "ACTUALIZAR_CLAVE"
    const val PING                 = "PING"
    const val PERFIL_PACIENTE      = "PERFIL_PACIENTE"       // paciente → cuidadores: sus alergias
    const val RESPUESTA_VINCULACION = "RESPUESTA_VINCULACION" // paciente → cuidador: acepta o rechaza
    const val INVENTARIO           = "INVENTARIO"            // reconciliación: identificadores que tengo

    /** Registros clínicos firmados por su autor y replicados por el paciente. */
    val REGISTROS = setOf(NUEVA_PAUTA, REGISTRO_TOMA, SUSPENDER_PAUTA, ANULAR_TOMA)
}

/** Respuestas: acuses firmados por el destinatario o PEER_OFFLINE del relay. */
object Respuesta {
    const val ACK = "ACK"
    const val REJECTED = "REJECTED"
    const val STALE_KEY = "STALE_KEY"       // cifrado con una clave del receptor ya retirada
    const val PEER_OFFLINE = "PEER_OFFLINE" // lo genera el relay: destinatario desconectado
    const val SIN_CLAVE = "SIN_CLAVE"       // local: no hay clave de cifrado del destinatario
    const val ERROR = "ERROR"               // local: fallo de red o respuesta no verificable
}

@Serializable
data class P2PEnvelope(
    val version: Int,          // versión del formato de sobre (firmada)
    val msgId: String,         // UUID único → detección de repeticiones
    val timestamp: Long,       // hora de emisión (ms) → ventana de validez
    val destPeerId: String,    // texto plano — el relay lo lee para enrutar
    val senderPeerId: String,  // texto plano — autenticado por la firma
    val payload: String,       // ContenidoSobre cifrado (X25519 + HKDF + AES-256-GCM)
    val signature: String      // Ed25519 del emisor sobre todos los campos anteriores
)

/** Acuse de recibo firmado por el RECEPTOR: el relay no puede fabricarlo. */
@Serializable
data class P2PReceipt(
    val version: Int,
    val status: String,          // ACK | REJECTED | STALE_KEY
    val msgId: String,           // sobre al que responde
    val receiverPeerId: String,  // quien firma el acuse
    val signature: String        // Ed25519 del receptor (incluye también al emisor original)
)

/** Lo que va cifrado dentro del sobre. */
@Serializable
data class ContenidoSobre(
    val tipo: String,       // TipoMensaje
    val cuerpo: String,     // JSON del contenido propio de cada tipo
    val relleno: String = ""
)

// ── Contenido de cada tipo de mensaje ───────────────────────────────

@Serializable
data class VincularCuidadorPayload(
    val cuidadorPeerId: String,
    val cuidadorNombre: String,
    val codigoVinculacion: String,             // código de un solo uso leído del QR del paciente
    val claveCifrado: EncryptionKeyBundle,     // clave de cifrado del cuidador, firmada
    val epocaPacienteVista: Int                // época de la clave del paciente leída en el QR
)

@Serializable
data class PautaPayload(
    val id: String,
    val pacientePeerId: String,
    val autorPeerId: String,
    val medicacion: String,
    val dosis: String,
    val intervaloHoras: Int,
    val fechaInicio: Long,
    val fechaFin: Long
)

@Serializable
data class TomaPayload(
    val id: String,
    val pautaId: String,
    val pacientePeerId: String,
    val autorPeerId: String,
    val timestamp: Long,
    val temperatura: Float? = null,
    val sintomas: String? = null,
    val notas: String? = null,
    val autorNombre: String = "",      // para el historial de los demás cuidadores
    val dosisProgramada: Long = 0L     // hora prevista de la dosis: identificador común de la toma
)

@Serializable
data class EventoPayload(
    val id: String,
    val tipo: String,                  // SUSPENDER_PAUTA | ANULAR_TOMA
    val objetivoId: String,
    val pacientePeerId: String,
    val autorPeerId: String,
    val timestamp: Long,
    val motivo: String = "",
    val autorNombre: String = ""
)

/** Quien envía se da de baja (o da de baja al otro) de la relación. */
@Serializable
data class DesvincularPayload(val peerId: String)

/**
 * Datos del perfil del paciente que necesitan sus cuidadores (las alergias).
 * Lo envía solo el propio paciente, que es quien las mantiene; el sobre va
 * firmado por su identidad, así que nadie más puede cambiarlas.
 */
/**
 * Reconciliación al reconectar: identificadores de los registros (pautas, tomas
 * y eventos) de [pacientePeerId] que tiene el emisor desde [desde]. El otro
 * extremo le envía los que le faltan, así se recupera cualquier mensaje perdido,
 * rechazado o caducado.
 */
@Serializable
data class InventarioPayload(val pacientePeerId: String, val desde: Long, val ids: List<String>)

/** El paciente acepta o rechaza en su móvil la solicitud de vinculación de un cuidador. */
@Serializable
data class RespuestaVinculacionPayload(val pacientePeerId: String, val aceptada: Boolean)

@Serializable
data class PerfilPacientePayload(val pacientePeerId: String, val alergias: String, val timestamp: Long)

@Serializable
data class NotaPayload(
    val id: String,
    val pacientePeerId: String,
    val texto: String,
    val timestamp: Long,
    val autorNombre: String
)

// ── Utilidades del formato ──────────────────────────────────────────

object Sobres {

    const val VERSION = 4
    /** Tamaño de bloque del relleno: el contenido cifrado ocupa siempre un múltiplo de esto. */
    const val BLOQUE_RELLENO = 1024

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /** Bytes firmados del sobre: todos los campos salvo la firma. */
    fun bytesFirmados(e: P2PEnvelope): ByteArray =
        CryptoUtils.lengthPrefixed("medp2p-sig", e.version.toString(), e.msgId,
            e.timestamp.toString(), e.senderPeerId, e.destPeerId, e.payload)

    /** Bytes firmados del acuse; incluyen al emisor original para que no se pueda reutilizar. */
    fun bytesAcuse(version: Int, status: String, msgId: String,
                   receiverPeerId: String, originalSenderPeerId: String): ByteArray =
        CryptoUtils.lengthPrefixed("medp2p-receipt", version.toString(), status, msgId,
            receiverPeerId, originalSenderPeerId)

    /** Serializa el contenido rellenándolo hasta un múltiplo de [BLOQUE_RELLENO] bytes. */
    fun empaquetar(tipo: String, cuerpo: String): String {
        val base = json.encodeToString(ContenidoSobre(tipo, cuerpo))
        val tamBase = base.toByteArray(Charsets.UTF_8).size
        val objetivo = ((tamBase / BLOQUE_RELLENO) + 1) * BLOQUE_RELLENO
        val falta = (objetivo - tamBase).coerceAtLeast(0)
        return json.encodeToString(ContenidoSobre(tipo, cuerpo, "0".repeat(falta)))
    }

    fun desempaquetar(texto: String): ContenidoSobre = json.decodeFromString(texto)
}
