package com.alberto.medp2p_poc.data.p2p.protocolo

import com.alberto.medp2p_poc.data.p2p.EncryptionKeyBundle
import com.alberto.medp2p_poc.data.p2p.RegistroFirmado

// ══════════════════════════════════════════════════════════════════════
// Autorización de cada mensaje recibido. Ocultar botones en la interfaz no
// basta: un dispositivo malicioso puede construir mensajes a mano. Por eso,
// tras verificar la firma y descifrar, el receptor comprueba que el emisor
// tiene un vínculo que le permite hacer esa acción. Cada función devuelve el
// motivo del rechazo, o null si el mensaje está autorizado.
// ══════════════════════════════════════════════════════════════════════

/** Vínculos registrados en la base de datos local de este dispositivo. */
interface Vinculos {
    /** Soy paciente: [peerId] es uno de mis cuidadores (tabla cuidador_vinculado). */
    fun esCuidadorVinculado(peerId: String): Boolean
    /** Soy cuidador: [peerId] es uno de mis pacientes (tabla paciente_vinculado). */
    fun esPacienteVinculado(peerId: String): Boolean
    /** Tengo una clave de cifrado de [peerId] (tabla clave_par): hay relación criptográfica. */
    fun tengoClaveDe(peerId: String): Boolean
    /** Autor de una toma guardada en local, o null si no la tengo. */
    fun autorDeToma(tomaId: String): String?
}

/** Datos del contenido firmado que intervienen en la autorización. */
data class DatosRegistro(
    val pacientePeerId: String,
    val autorDeclarado: String,
    val tipoEvento: String? = null,   // SUSPENDER_PAUTA | ANULAR_TOMA, si es un evento
    val objetivoId: String? = null
)

object Autorizacion {

    /**
     * Pautas, tomas y eventos. Llegan por dos caminos:
     *  - DIRECTO: un cuidador vinculado escribe al paciente; el autor del
     *    registro debe ser el propio emisor y el registro, de ese paciente.
     *  - REENVIADO: el paciente lo reenvía a un cuidador; el registro debe ser
     *    de ese paciente y la firma interna identifica a quien lo creó.
     * En los dos casos se verifica la firma del autor del registro.
     */
    fun registroClinico(
        propio: String, emisor: String, tipoSobre: String,
        reg: RegistroFirmado, datos: DatosRegistro, v: Vinculos
    ): String? {
        if (reg.tipo != tipoSobre) return "el tipo del registro no coincide con el del mensaje"
        if (!reg.verificar()) return "firma del autor del registro inválida"
        if (datos.autorDeclarado != reg.autorPeerId) return "el autor declarado no es quien firmó el registro"
        if (tipoSobre == TipoMensaje.ANULAR_TOMA) {
            val autorToma = datos.objetivoId?.let { v.autorDeToma(it) }
            if (autorToma != null && autorToma != reg.autorPeerId)
                return "solo quien registró una toma puede anularla"
        }
        val directo = v.esCuidadorVinculado(emisor)     // soy el paciente
        val reenviado = v.esPacienteVinculado(emisor)   // soy un cuidador
        return when {
            directo && reg.autorPeerId != emisor -> "un cuidador solo puede enviar registros propios"
            directo && datos.pacientePeerId != propio -> "el registro es de otro paciente"
            reenviado && datos.pacientePeerId != emisor -> "el paciente solo puede reenviar registros propios"
            !directo && !reenviado -> "remitente no vinculado"
            else -> null
        }
    }

    /**
     * Vinculación: el emisor solo puede vincularse a sí mismo, con su clave de
     * cifrado firmada por su identidad y con un código de un solo uso válido.
     * [consumirCodigo] se evalúa el último porque gasta el código.
     */
    fun vincularCuidador(emisor: String, p: VincularCuidadorPayload, consumirCodigo: () -> Boolean): String? = when {
        p.cuidadorPeerId != emisor -> "el cuidador solo puede vincularse a sí mismo"
        p.claveCifrado.peerId != emisor || !p.claveCifrado.verificar() -> "clave de cifrado no firmada por el cuidador"
        !consumirCodigo() -> "código de vinculación inválido, caducado o ya usado"
        else -> null
    }

    /** El cuidador se da de baja de un paciente: solo de sí mismo y si el vínculo existe. */
    fun desvincularCuidador(emisor: String, p: DesvincularPayload, v: Vinculos): String? = when {
        p.peerId != emisor -> "solo el propio cuidador puede darse de baja"
        !v.esCuidadorVinculado(emisor) -> "cuidador no vinculado a este paciente"
        else -> null
    }

    /** El paciente da de baja a un cuidador: solo como sí mismo y si el vínculo existe. */
    fun desvincularPaciente(emisor: String, p: DesvincularPayload, v: Vinculos): String? = when {
        p.peerId != emisor -> "solo el propio paciente puede desvincularse"
        !v.esPacienteVinculado(emisor) -> "paciente no vinculado a este cuidador"
        else -> null
    }

    /** Renovación de clave: firmada por la identidad del emisor y solo de dispositivos vinculados. */
    fun actualizarClave(emisor: String, clave: EncryptionKeyBundle, v: Vinculos): String? = when {
        !v.tengoClaveDe(emisor) -> "dispositivo no vinculado"
        clave.peerId != emisor || !clave.verificar() -> "clave no firmada por el emisor"
        else -> null
    }

    /** Respuesta a una vinculación: solo del propio paciente al que se pidió (aún pendiente o ya vinculado). */
    fun respuestaVinculacion(emisor: String, p: RespuestaVinculacionPayload, v: Vinculos): String? = when {
        p.pacientePeerId != emisor -> "solo el propio paciente puede responder a la vinculación"
        !v.esPacienteVinculado(emisor) -> "no hay ninguna solicitud de vinculación a ese paciente"
        else -> null
    }

    /**
     * Inventario de la reconciliación: solo entre vinculados y siempre sobre el
     * paciente de esa relación (el propio si soy el paciente; el emisor si soy cuidador).
     */
    fun inventario(propio: String, emisor: String, p: InventarioPayload, v: Vinculos): String? = when {
        v.esCuidadorVinculado(emisor) -> if (p.pacientePeerId != propio) "el inventario es de otro paciente" else null
        v.esPacienteVinculado(emisor) -> if (p.pacientePeerId != emisor) "el inventario es de otro paciente" else null
        else -> "remitente no vinculado"
    }

    /** Perfil (alergias): solo lo envía el propio paciente, y solo a un cuidador suyo. */
    fun perfilPaciente(emisor: String, p: PerfilPacientePayload, v: Vinculos): String? = when {
        p.pacientePeerId != emisor -> "el paciente solo puede enviar su propio perfil"
        !v.esPacienteVinculado(emisor) -> "paciente no vinculado a este cuidador"
        else -> null
    }

    /** Notas clínicas y PING: cualquier dispositivo vinculado, en cualquier sentido. */
    fun entreVinculados(emisor: String, v: Vinculos): String? =
        if (v.esCuidadorVinculado(emisor) || v.esPacienteVinculado(emisor)) null else "remitente no vinculado"
}
