package com.alberto.medp2p_poc.data.p2p.protocolo

import com.alberto.medp2p_poc.data.p2p.EncryptionKeyBundle
import com.alberto.medp2p_poc.data.p2p.RegistroFirmado
import io.libp2p.core.PeerId
import io.libp2p.core.crypto.KeyType
import io.libp2p.core.crypto.PrivKey
import io.libp2p.core.crypto.generateKeyPair
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

// Autorización de cada mensaje: un dispositivo malicioso puede construir mensajes a mano
class AutorizacionTest {

    private class Id { val priv: PrivKey; val peer: String
        init { val (k, pub) = generateKeyPair(KeyType.ED25519); priv = k; peer = PeerId.fromPubKey(pub).toBase58() } }

    private val paciente = Id()
    private val cuidadorA = Id()
    private val cuidadorB = Id()
    private val extrano = Id()

    /** Vínculos vistos desde el móvil del paciente (A y B vinculados). */
    private fun enPaciente(autorToma: String? = null) = object : Vinculos {
        override fun esCuidadorVinculado(peerId: String) = peerId == cuidadorA.peer || peerId == cuidadorB.peer
        override fun esPacienteVinculado(peerId: String) = false
        override fun tengoClaveDe(peerId: String) = esCuidadorVinculado(peerId)
        override fun autorDeToma(tomaId: String) = autorToma
    }

    /** Vínculos vistos desde el móvil del cuidador B (su paciente es [paciente]). */
    private val enCuidadorB = object : Vinculos {
        override fun esCuidadorVinculado(peerId: String) = false
        override fun esPacienteVinculado(peerId: String) = peerId == paciente.peer
        override fun tengoClaveDe(peerId: String) = peerId == paciente.peer
        override fun autorDeToma(tomaId: String): String? = null
    }

    private fun registro(autor: Id, tipo: String = TipoMensaje.REGISTRO_TOMA) =
        RegistroFirmado.crear(autor.priv, tipo, autor.peer, """{"x":1}""")

    @Test
    fun cuidadorVinculado_registraTomaPropia() {
        assertNull(Autorizacion.registroClinico(paciente.peer, cuidadorA.peer, TipoMensaje.REGISTRO_TOMA,
            registro(cuidadorA), DatosRegistro(paciente.peer, cuidadorA.peer), enPaciente()))
    }

    @Test
    fun noVinculado_seRechaza() {
        assertNotNull(Autorizacion.registroClinico(paciente.peer, extrano.peer, TipoMensaje.REGISTRO_TOMA,
            registro(extrano), DatosRegistro(paciente.peer, extrano.peer), enPaciente()))
    }

    // A no puede hacerse pasar por B (aunque la firma de B fuera válida, A no es su autor)
    @Test
    fun cuidadorNoPuedeEnviarRegistrosDeOtro() {
        assertNotNull(Autorizacion.registroClinico(paciente.peer, cuidadorA.peer, TipoMensaje.REGISTRO_TOMA,
            registro(cuidadorB), DatosRegistro(paciente.peer, cuidadorB.peer), enPaciente()))
    }

    // El autor declarado dentro del contenido debe ser quien firmó
    @Test
    fun autorDeclaradoFalso_seRechaza() {
        assertNotNull(Autorizacion.registroClinico(paciente.peer, cuidadorA.peer, TipoMensaje.REGISTRO_TOMA,
            registro(cuidadorA), DatosRegistro(paciente.peer, cuidadorB.peer), enPaciente()))
    }

    @Test
    fun registroDeOtroPaciente_seRechaza() {
        assertNotNull(Autorizacion.registroClinico(paciente.peer, cuidadorA.peer, TipoMensaje.REGISTRO_TOMA,
            registro(cuidadorA), DatosRegistro(extrano.peer, cuidadorA.peer), enPaciente()))
    }

    // El tipo firmado no se puede cambiar (una toma no se convierte en una pauta)
    @Test
    fun tipoDistintoAlFirmado_seRechaza() {
        assertNotNull(Autorizacion.registroClinico(paciente.peer, cuidadorA.peer, TipoMensaje.NUEVA_PAUTA,
            registro(cuidadorA), DatosRegistro(paciente.peer, cuidadorA.peer), enPaciente()))
    }

    // Reenvío en estrella: el paciente reenvía a B una toma firmada por A
    @Test
    fun pacienteReenviaRegistroDeOtroCuidador() {
        assertNull(Autorizacion.registroClinico(cuidadorB.peer, paciente.peer, TipoMensaje.REGISTRO_TOMA,
            registro(cuidadorA), DatosRegistro(paciente.peer, cuidadorA.peer), enCuidadorB))
        // pero no registros de otro paciente
        assertNotNull(Autorizacion.registroClinico(cuidadorB.peer, paciente.peer, TipoMensaje.REGISTRO_TOMA,
            registro(cuidadorA), DatosRegistro(extrano.peer, cuidadorA.peer), enCuidadorB))
    }

    // Solo quien registró una toma puede anularla
    @Test
    fun anularTomaAjena_seRechaza() {
        val anulacion = registro(cuidadorB, TipoMensaje.ANULAR_TOMA)
        val datos = DatosRegistro(paciente.peer, cuidadorB.peer, TipoMensaje.ANULAR_TOMA, "toma-1")
        assertNotNull(Autorizacion.registroClinico(paciente.peer, cuidadorB.peer, TipoMensaje.ANULAR_TOMA,
            anulacion, datos, enPaciente(autorToma = cuidadorA.peer)))
        assertNull(Autorizacion.registroClinico(paciente.peer, cuidadorB.peer, TipoMensaje.ANULAR_TOMA,
            anulacion, datos, enPaciente(autorToma = cuidadorB.peer)))
    }

    // Vinculación: código de un solo uso y clave firmada por el propio cuidador
    @Test
    fun vinculacion() {
        val clave = EncryptionKeyBundle.crear(cuidadorA.priv, cuidadorA.peer, 1, "cGs", 0L)
        val p = VincularCuidadorPayload(cuidadorA.peer, "Ana", "codigo", clave, 1)
        assertNull(Autorizacion.vincularCuidador(cuidadorA.peer, p) { true })
        assertNotNull(Autorizacion.vincularCuidador(cuidadorA.peer, p) { false })          // código gastado o caducado
        assertNotNull(Autorizacion.vincularCuidador(extrano.peer, p) { true })            // vincula a otro
        val claveAjena = EncryptionKeyBundle.crear(extrano.priv, extrano.peer, 1, "cGs", 0L)
        assertNotNull(Autorizacion.vincularCuidador(cuidadorA.peer, p.copy(claveCifrado = claveAjena)) { true })
    }

    // El código no se gasta si el mensaje ya es inválido por otro motivo
    @Test
    fun vinculacionInvalida_noConsumeElCodigo() {
        val clave = EncryptionKeyBundle.crear(cuidadorA.priv, cuidadorA.peer, 1, "cGs", 0L)
        var consumido = false
        Autorizacion.vincularCuidador(extrano.peer, VincularCuidadorPayload(cuidadorA.peer, "Ana", "c", clave, 1)) {
            consumido = true; true
        }
        assert(!consumido)
    }

    @Test
    fun desvinculaciones_soloDeSiMismo() {
        assertNull(Autorizacion.desvincularCuidador(cuidadorA.peer, DesvincularPayload(cuidadorA.peer), enPaciente()))
        assertNotNull(Autorizacion.desvincularCuidador(cuidadorA.peer, DesvincularPayload(cuidadorB.peer), enPaciente()))
        assertNotNull(Autorizacion.desvincularCuidador(extrano.peer, DesvincularPayload(extrano.peer), enPaciente()))
        assertNull(Autorizacion.desvincularPaciente(paciente.peer, DesvincularPayload(paciente.peer), enCuidadorB))
        assertNotNull(Autorizacion.desvincularPaciente(extrano.peer, DesvincularPayload(extrano.peer), enCuidadorB))
    }

    @Test
    fun renovacionDeClave_firmadaPorElEmisorVinculado() {
        val buena = EncryptionKeyBundle.crear(cuidadorA.priv, cuidadorA.peer, 2, "cGs", 0L)
        assertNull(Autorizacion.actualizarClave(cuidadorA.peer, buena, enPaciente()))
        val ajena = EncryptionKeyBundle.crear(cuidadorB.priv, cuidadorB.peer, 2, "cGs", 0L)
        assertNotNull(Autorizacion.actualizarClave(cuidadorA.peer, ajena, enPaciente()))
        val deExtrano = EncryptionKeyBundle.crear(extrano.priv, extrano.peer, 2, "cGs", 0L)
        assertNotNull(Autorizacion.actualizarClave(extrano.peer, deExtrano, enPaciente()))
    }

    // Reconciliación: el inventario siempre es del paciente de esa relación y solo entre vinculados
    @Test
    fun inventario_soloDelPacienteDeLaRelacion() {
        // soy el paciente: un cuidador mío me envía el inventario de mis registros
        assertNull(Autorizacion.inventario(paciente.peer, cuidadorA.peer,
            InventarioPayload(paciente.peer, 0L, emptyList()), enPaciente()))
        assertNotNull(Autorizacion.inventario(paciente.peer, cuidadorA.peer,
            InventarioPayload(extrano.peer, 0L, emptyList()), enPaciente()))
        // soy un cuidador: mi paciente me envía su inventario
        assertNull(Autorizacion.inventario(cuidadorB.peer, paciente.peer,
            InventarioPayload(paciente.peer, 0L, emptyList()), enCuidadorB))
        assertNotNull(Autorizacion.inventario(cuidadorB.peer, paciente.peer,
            InventarioPayload(extrano.peer, 0L, emptyList()), enCuidadorB))
        // un desconocido no puede pedir nada
        assertNotNull(Autorizacion.inventario(paciente.peer, extrano.peer,
            InventarioPayload(paciente.peer, 0L, emptyList()), enPaciente()))
    }

    // Confirmación de la vinculación: solo responde el paciente al que se le pidió
    @Test
    fun respuestaVinculacion_soloElPacienteSolicitado() {
        assertNull(Autorizacion.respuestaVinculacion(paciente.peer,
            RespuestaVinculacionPayload(paciente.peer, true), enCuidadorB))
        assertNotNull(Autorizacion.respuestaVinculacion(extrano.peer,
            RespuestaVinculacionPayload(paciente.peer, true), enCuidadorB))
        assertNotNull(Autorizacion.respuestaVinculacion(extrano.peer,
            RespuestaVinculacionPayload(extrano.peer, true), enCuidadorB))
    }

    // Alergias: solo el propio paciente publica su perfil, y solo a un cuidador suyo
    @Test
    fun perfilPaciente_soloElPropioPaciente() {
        assertNull(Autorizacion.perfilPaciente(paciente.peer,
            PerfilPacientePayload(paciente.peer, "Penicilina", 0L), enCuidadorB))
        // otro dispositivo no puede cambiar las alergias del paciente
        assertNotNull(Autorizacion.perfilPaciente(extrano.peer,
            PerfilPacientePayload(paciente.peer, "", 0L), enCuidadorB))
        // ni el paciente las de otro, ni un paciente que no es mío
        assertNotNull(Autorizacion.perfilPaciente(paciente.peer,
            PerfilPacientePayload(extrano.peer, "", 0L), enCuidadorB))
        assertNotNull(Autorizacion.perfilPaciente(extrano.peer,
            PerfilPacientePayload(extrano.peer, "", 0L), enCuidadorB))
    }
}
