package com.alberto.medp2p_poc.data.p2p

import io.libp2p.core.PeerId
import java.security.SecureRandom

// Código de vinculación del QR: "<PeerId>#<token>#<época>#<clave X25519>".
// El token (128 bits, un solo uso, caduca a los 15 min) demuestra que quien pide
// la vinculación ha visto el QR en persona; la clave de cifrado llega por ese
// mismo canal físico, sin pasar por el relay.
object PairingCode {

    const val VALIDEZ_MS = 15L * 60 * 1000
    private const val TOKEN_BYTES = 16
    private const val SEPARADOR = '#'
    private val TOKEN_REGEX = Regex("^[A-Za-z0-9_-]{22}$")   // 16 bytes en Base64url sin relleno
    private val CLAVE_REGEX = Regex("^[A-Za-z0-9_-]{43}$")   // 32 bytes en Base64url sin relleno
    private val EPOCH_REGEX = Regex("^[1-9][0-9]{0,8}$")
    private val random = SecureRandom()

    data class Parsed(val peerId: String, val token: String, val keyEpoch: Int, val keyPub: String)

    fun generarToken(): String {
        val bytes = ByteArray(TOKEN_BYTES).also { random.nextBytes(it) }
        return CryptoUtils.toB64Url(bytes)
    }

    fun codificar(peerId: String, token: String, keyEpoch: Int, keyPub: String): String =
        listOf(peerId, token, keyEpoch.toString(), keyPub).joinToString(SEPARADOR.toString())

    /** Devuelve null si el texto no es un código de vinculación válido. */
    fun parse(raw: String): Parsed? {
        val partes = raw.trim().split(SEPARADOR)
        if (partes.size != 4) return null
        val (peerId, token, epoch, keyPub) = partes
        if (!TOKEN_REGEX.matches(token) || !EPOCH_REGEX.matches(epoch) || !CLAVE_REGEX.matches(keyPub)) return null
        return try {
            PeerId.fromBase58(peerId)
            Parsed(peerId, token, epoch.toInt(), keyPub)
        } catch (e: Exception) {
            null
        }
    }
}
