package com.alberto.medp2p_poc.data.security

import android.content.Context
import android.util.Log
import com.alberto.medp2p_poc.data.p2p.CryptoUtils
import io.libp2p.core.crypto.PrivKey
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

// ──────────────────────────────────────────────────────────────────────
// Acceso a las claves criptográficas del dispositivo. Todas viven cifradas
// en CajaFuerte (contraseña + Android Keystore); esta clase solo ofrece
// las operaciones que necesita el resto de la app:
//   - identidad Ed25519 (firma; de ella sale el PeerId),
//   - claves de cifrado X25519 por épocas (renovación manual y política de
//     conservación de las anteriores, PoliticaRetencion).
// Requiere la sesión abierta (login con contraseña).
// ──────────────────────────────────────────────────────────────────────
class KeyVaultManager(context: Context) {

    private val ctx = context.applicationContext

    companion object {
        private const val TAG = "P2P_SECURITY"
        private val ENC_KEY_LOCK = Any()
        private val json = Json { ignoreUnknownKeys = true }
    }

    /** Clave privada de identidad, o null si la sesión no está abierta. */
    fun retrievePrivateKey(): PrivKey? = runCatching { CajaFuerte.identidad(ctx) }
        .onFailure { Log.e(TAG, "Identidad no disponible: ${it.message}") }
        .getOrNull()

    // ══ CLAVES DE CIFRADO X25519 (rotables por época) ═══════════════

    @Serializable
    private data class StoredEncKey(val epoch: Int, val priv: String, val pub: String, val createdAt: Long)

    /** Clave de cifrado pública propia de una época (la privada nunca sale de la caja fuerte). */
    data class EncKey(val epoch: Int, val publicKey: String, val createdAt: Long)

    private fun leer(): List<StoredEncKey> =
        CajaFuerte.leerClavesCifrado(ctx)?.let { json.decodeFromString<List<StoredEncKey>>(it) } ?: emptyList()

    private fun guardar(claves: List<StoredEncKey>) = CajaFuerte.guardarClavesCifrado(ctx, json.encodeToString(claves))

    private fun nuevaClave(epoch: Int): StoredEncKey {
        val (priv, pub) = CryptoUtils.generarParX25519()
        val stored = StoredEncKey(epoch, CryptoUtils.toB64Url(priv), CryptoUtils.toB64Url(pub), System.currentTimeMillis())
        priv.fill(0)
        return stored
    }

    private fun StoredEncKey.publica() = EncKey(epoch, pub, createdAt)

    /** Clave de cifrado vigente (la de mayor época); la crea si no existe. */
    fun getOrCreateEncryptionKey(): EncKey = synchronized(ENC_KEY_LOCK) {
        val claves = leer()
        claves.maxByOrNull { it.epoch }?.let { return it.publica() }
        val primera = nuevaClave(epoch = 1)
        guardar(listOf(primera))
        Log.d(TAG, "Clave de cifrado X25519 creada (época 1).")
        primera.publica()
    }

    /** Renueva la clave de cifrado: nueva época. Las anteriores se conservan hasta purgarlas. */
    fun rotateEncryptionKey(): EncKey = synchronized(ENC_KEY_LOCK) {
        val claves = leer()
        val nueva = nuevaClave(epoch = (claves.maxOfOrNull { it.epoch } ?: 0) + 1)
        guardar(claves + nueva)
        Log.i(TAG, "Clave de cifrado renovada → época ${nueva.epoch}.")
        nueva.publica()
    }

    /** Clave privada X25519 de una época, o null si no existe o ya se purgó. */
    fun getEncryptionPrivateKey(epoch: Int): ByteArray? = synchronized(ENC_KEY_LOCK) {
        leer().firstOrNull { it.epoch == epoch }?.let { CryptoUtils.fromB64Url(it.priv) }
    }

    /**
     * Borra las claves privadas antiguas según la política de retención.
     * [minConfirmado]: menor época propia que algún par vinculado conoce
     * (null si no hay pares). La vigente nunca se borra.
     */
    fun purgeEncryptionKeys(minConfirmado: Int?, ahora: Long = System.currentTimeMillis()) = synchronized(ENC_KEY_LOCK) {
        val claves = leer()
        val borrar = PoliticaRetencion.epocasABorrar(
            claves.map { PoliticaRetencion.Epoca(it.epoch, it.createdAt) }, minConfirmado, ahora)
        if (borrar.isNotEmpty()) {
            guardar(claves.filter { it.epoch !in borrar })
            Log.i(TAG, "Claves de cifrado de las épocas $borrar eliminadas (fin de su periodo de retención).")
        }
    }
}
