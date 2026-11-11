package com.alberto.medp2p_poc.data.p2p.protocolo

import com.alberto.medp2p_poc.data.p2p.CryptoUtils
import io.libp2p.core.PeerId
import io.libp2p.core.crypto.KeyType
import io.libp2p.core.crypto.PrivKey
import io.libp2p.core.crypto.generateKeyPair
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// Formato del sobre v4 y primera etapa de la recepción (ValidadorSobres)
class SobresTest {

    private fun identidad(): Pair<PrivKey, String> {
        val (priv, pub) = generateKeyPair(KeyType.ED25519)
        return priv to PeerId.fromPubKey(pub).toBase58()
    }

    private val ahora = 1_800_000_000_000L
    private val emisor = identidad()
    private val receptor = identidad()
    private val parCifrado = CryptoUtils.generarParX25519()
    private val privCifrado = parCifrado.first
    private val pubCifrado = parCifrado.second

    private fun sobre(tipo: String = TipoMensaje.REGISTRO_TOMA, cuerpo: String = "{}",
                      ts: Long = ahora, firmante: PrivKey = emisor.first, dest: String = receptor.second): P2PEnvelope {
        val sinFirma = P2PEnvelope(Sobres.VERSION, "msg-1", ts, dest, emisor.second,
            CryptoUtils.encrypt(Sobres.empaquetar(tipo, cuerpo), pubCifrado, 1,
                CryptoUtils.buildAad(emisor.second, dest)), "")
        return sinFirma.copy(signature = CryptoUtils.sign(firmante, Sobres.bytesFirmados(sinFirma)))
    }

    // El tipo viaja cifrado: el relay no lo ve, pero el receptor lo recupera
    @Test
    fun tipoOculto_seRecuperaAlDescifrar() {
        val env = sobre(TipoMensaje.ANULAR_TOMA, """{"id":"t1"}""")
        assertFalse(env.payload.contains(TipoMensaje.ANULAR_TOMA))
        val contenido = Sobres.desempaquetar(CryptoUtils.decrypt(env.payload, { privCifrado.copyOf() },
            CryptoUtils.buildAad(env.senderPeerId, env.destPeerId)))
        assertEquals(TipoMensaje.ANULAR_TOMA, contenido.tipo)
        assertEquals("""{"id":"t1"}""", contenido.cuerpo)
    }

    // Relleno: mensajes de tipos y tamaños distintos ocupan lo mismo (múltiplos de 1 KB)
    @Test
    fun relleno_igualaElTamano() {
        val ping = Sobres.empaquetar(TipoMensaje.PING, "{}")
        val toma = Sobres.empaquetar(TipoMensaje.REGISTRO_TOMA, "x".repeat(600))
        assertEquals(0, ping.toByteArray().size % Sobres.BLOQUE_RELLENO)
        assertEquals(ping.toByteArray().size, toma.toByteArray().size)
        assertEquals(2048, Sobres.empaquetar(TipoMensaje.NUEVA_PAUTA, "y".repeat(1500)).toByteArray().size)
    }

    @Test
    fun sobreCorrecto_esValido() {
        assertNull(ValidadorSobres.validar(sobre(), receptor.second, ahora))
    }

    // Repetición tardía y relojes adelantados
    @Test
    fun ventanaTemporal() {
        assertNotNull(ValidadorSobres.validar(sobre(ts = ahora + 6 * 60_000), receptor.second, ahora))
        assertNull(ValidadorSobres.validar(sobre(ts = ahora + 4 * 60_000), receptor.second, ahora))
        assertNotNull(ValidadorSobres.validar(sobre(ts = ahora - 31L * 24 * 3_600_000), receptor.second, ahora))
    }

    // Suplantación: el sobre lo firma otra identidad distinta del senderPeerId
    @Test
    fun firmaDeOtraIdentidad_seRechaza() {
        val intruso = identidad()
        assertNotNull(ValidadorSobres.validar(sobre(firmante = intruso.first), receptor.second, ahora))
    }

    // El relay no puede cambiar el contenido ni el destino sin invalidar la firma
    @Test
    fun manipulacion_seRechaza() {
        val env = sobre()
        assertNotNull(ValidadorSobres.validar(env.copy(payload = env.payload.reversed()), receptor.second, ahora))
        assertNotNull(ValidadorSobres.validar(env.copy(timestamp = env.timestamp - 1), receptor.second, ahora))
        assertNotNull(ValidadorSobres.validar(sobre(dest = identidad().second), receptor.second, ahora))
    }

    // Acuses: solo vale el firmado por el destinatario para ESE mensaje
    @Test
    fun acuseFirmado_soloDelDestinatarioYDelMensaje() {
        val env = sobre()
        fun acuse(firmante: PrivKey, quien: String, msgId: String = env.msgId) = P2PReceipt(Sobres.VERSION,
            Respuesta.ACK, msgId, quien, CryptoUtils.sign(firmante,
                Sobres.bytesAcuse(Sobres.VERSION, Respuesta.ACK, msgId, quien, env.senderPeerId)))
        assertTrue(ValidadorSobres.acuseValido(acuse(receptor.first, receptor.second), env))
        val relay = identidad()
        assertFalse(ValidadorSobres.acuseValido(acuse(relay.first, relay.second), env))       // ACK falso del relay
        assertFalse(ValidadorSobres.acuseValido(acuse(receptor.first, receptor.second, "otro"), env))
    }
}
