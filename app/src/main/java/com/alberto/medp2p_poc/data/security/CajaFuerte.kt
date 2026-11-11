package com.alberto.medp2p_poc.data.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import com.alberto.medp2p_poc.data.model.UserRole
import io.libp2p.core.PeerId
import io.libp2p.core.crypto.KeyType
import io.libp2p.core.crypto.PrivKey
import io.libp2p.core.crypto.generateKeyPair
import io.libp2p.core.crypto.unmarshalPrivateKey
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

// ══════════════════════════════════════════════════════════════════════
// Caja fuerte de la aplicación: guarda las claves privadas y la clave de
// la base de datos con dos capas de cifrado.
//
//   1. Contraseña del usuario → KEK (PBKDF2, 600 000 iteraciones) que cifra
//      la clave de datos (DEK). Sin la contraseña no se puede abrir nada.
//   2. Clave AES-256 del Android Keystore (no extraíble, respaldada por
//      hardware cuando el móvil lo permite) que cifra lo anterior. Copiar
//      los ficheros de la app a otro dispositivo no sirve para atacar la
//      contraseña por fuerza bruta.
//
// La DEK solo está en memoria mientras la sesión está abierta (tras el
// login) y se borra al cerrar sesión. La DEK cifra:
//   - la clave de identidad Ed25519 (de la que sale el PeerId),
//   - las claves de cifrado X25519 de cada época,
//   - la clave de la base de datos SQLCipher.
//
// Sustituye a EncryptedSharedPreferences (androidx.security-crypto), que
// Google declaró obsoleta en 2025 recomendando usar el Keystore directamente.
// ══════════════════════════════════════════════════════════════════════
object CajaFuerte {

    private const val TAG = "P2P_SECURITY"
    private const val PREFS = "medp2p_boveda"
    private const val ALIAS_KEYSTORE = "medp2p_boveda_keystore"

    private const val K_PERFIL = "perfil"            // datos públicos del perfil (solo Keystore)
    private const val K_SAL = "kdf_sal"
    private const val K_ITERACIONES = "kdf_iteraciones"
    private const val K_DEK = "clave_datos"          // Keystore( KEK( DEK ) )
    private const val K_IDENTIDAD = "identidad"      // DEK( clave privada Ed25519 )
    private const val K_CLAVES_CIFRADO = "claves_cifrado"  // DEK( JSON con las claves X25519 )
    private const val K_CLAVE_BD = "clave_bd"        // DEK( clave de SQLCipher )

    // Restos de la versión anterior (EncryptedSharedPreferences + BD sin contraseña)
    private const val PREFS_ANTIGUAS = "medp2p_key_vault"
    private const val BD_ANTIGUA = "medp2p_offline.db"

    private val json = Json { ignoreUnknownKeys = true }
    private val bloqueo = Any()

    @Volatile private var dek: ByteArray? = null

    @Serializable
    data class PerfilPublico(val peerId: String, val nombre: String, val rol: UserRole)

    class CajaBloqueadaException : IllegalStateException("La sesión no está abierta: introduce la contraseña")

    val desbloqueada: Boolean get() = dek != null

    // ── Perfil y sesión ──────────────────────────────────────────────

    fun perfil(ctx: Context): PerfilPublico? {
        val blob = prefs(ctx).getString(K_PERFIL, null) ?: return null
        return runCatching {
            json.decodeFromString<PerfilPublico>(String(abrirKeystore(b64(blob), K_PERFIL), Charsets.UTF_8))
        }.onFailure { Log.e(TAG, "Perfil ilegible: ${it.message}") }.getOrNull()
    }

    /** Crea la identidad, la clave de datos y la de la base de datos, y deja la sesión abierta. */
    fun crear(ctx: Context, nombre: String, rol: UserRole, contrasena: CharArray): PerfilPublico = synchronized(bloqueo) {
        val (privKey, pubKey) = generateKeyPair(KeyType.ED25519)
        val perfil = PerfilPublico(PeerId.fromPubKey(pubKey).toBase58(), nombre, rol)

        val sal = CifradoContrasena.nuevaSal()
        val kek = CifradoContrasena.derivarClave(contrasena, sal)
        val nuevaDek = CifradoContrasena.nuevaClave()
        val claveBd = CifradoContrasena.nuevaClave().joinToString("") { "%02x".format(it) }

        val ok = prefs(ctx).edit()
            .putString(K_PERFIL, b64(sellarKeystore(json.encodeToString(perfil).toByteArray(), K_PERFIL)))
            .putString(K_SAL, b64(sal))
            .putInt(K_ITERACIONES, CifradoContrasena.ITERACIONES)
            .putString(K_DEK, b64(sellarKeystore(CifradoContrasena.sellar(kek, nuevaDek, K_DEK), K_DEK)))
            .putString(K_IDENTIDAD, b64(CifradoContrasena.sellar(nuevaDek, privKey.bytes(), K_IDENTIDAD)))
            .putString(K_CLAVE_BD, b64(CifradoContrasena.sellar(nuevaDek, claveBd.toByteArray(), K_CLAVE_BD)))
            .commit()
        kek.fill(0)
        check(ok) { "No se pudo guardar la caja fuerte" }
        dek = nuevaDek
        Log.i(TAG, "Caja fuerte creada. PeerId=${perfil.peerId}")
        perfil
    }

    /** Abre la sesión. Devuelve false si la contraseña no es correcta. */
    fun desbloquear(ctx: Context, contrasena: CharArray): Boolean = synchronized(bloqueo) {
        val p = prefs(ctx)
        val sal = p.getString(K_SAL, null)?.let(::b64) ?: return false
        val sellada = p.getString(K_DEK, null)?.let(::b64) ?: return false
        val iteraciones = p.getInt(K_ITERACIONES, CifradoContrasena.ITERACIONES)
        val kek = CifradoContrasena.derivarClave(contrasena, sal, iteraciones)
        return try {
            dek = CifradoContrasena.abrir(kek, abrirKeystore(sellada, K_DEK), K_DEK)
            true
        } catch (e: Exception) {
            false   // etiqueta GCM incorrecta: contraseña equivocada
        } finally {
            kek.fill(0)
        }
    }

    /** Cierra la sesión: la clave de datos deja de estar en memoria. */
    fun bloquear() = synchronized(bloqueo) {
        dek?.fill(0)
        dek = null
    }

    fun actualizarNombre(ctx: Context, nombre: String) {
        val actual = perfil(ctx) ?: return
        val nuevo = actual.copy(nombre = nombre)
        prefs(ctx).edit()
            .putString(K_PERFIL, b64(sellarKeystore(json.encodeToString(nuevo).toByteArray(), K_PERFIL)))
            .apply()
    }

    /** Borra el perfil y todas las claves (la base de datos queda ilegible y se elimina aparte). */
    fun borrar(ctx: Context) = synchronized(bloqueo) {
        bloquear()
        prefs(ctx).edit().clear().commit()
        runCatching { keyStore().deleteEntry(ALIAS_KEYSTORE) }
        Log.w(TAG, "Caja fuerte borrada.")
    }

    /**
     * Elimina los datos de la versión anterior de la app, cuyas claves no
     * dependían de la contraseña y no se pueden migrar a este esquema.
     * Devuelve true si había algo que borrar.
     */
    fun limpiarVersionAnterior(ctx: Context): Boolean {
        val habia = ctx.getDatabasePath(BD_ANTIGUA).exists() ||
            java.io.File(ctx.applicationInfo.dataDir, "shared_prefs/$PREFS_ANTIGUAS.xml").exists()
        if (habia) {
            ctx.deleteDatabase(BD_ANTIGUA)
            ctx.deleteSharedPreferences(PREFS_ANTIGUAS)
            Log.w(TAG, "Datos de la versión anterior eliminados (esquema de claves incompatible).")
        }
        return habia
    }

    // ── Secretos (requieren la sesión abierta) ───────────────────────

    fun identidad(ctx: Context): PrivKey =
        unmarshalPrivateKey(leerSecreto(ctx, K_IDENTIDAD) ?: error("No hay identidad"))

    fun claveBaseDatos(ctx: Context): String =
        String(leerSecreto(ctx, K_CLAVE_BD) ?: error("No hay clave de base de datos"), Charsets.UTF_8)

    fun leerClavesCifrado(ctx: Context): String? =
        leerSecreto(ctx, K_CLAVES_CIFRADO)?.let { String(it, Charsets.UTF_8) }

    fun guardarClavesCifrado(ctx: Context, contenido: String) {
        val clave = dek ?: throw CajaBloqueadaException()
        val ok = prefs(ctx).edit()
            .putString(K_CLAVES_CIFRADO, b64(CifradoContrasena.sellar(clave, contenido.toByteArray(), K_CLAVES_CIFRADO)))
            .commit()
        check(ok) { "No se pudieron guardar las claves de cifrado" }
    }

    private fun leerSecreto(ctx: Context, nombre: String): ByteArray? {
        val clave = dek ?: throw CajaBloqueadaException()
        val blob = prefs(ctx).getString(nombre, null) ?: return null
        return CifradoContrasena.abrir(clave, b64(blob), nombre)
    }

    // ── Android Keystore ─────────────────────────────────────────────

    private fun keyStore(): KeyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun claveKeystore(): SecretKey {
        (keyStore().getEntry(ALIAS_KEYSTORE, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generador = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generador.init(
            KeyGenParameterSpec.Builder(ALIAS_KEYSTORE, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generador.generateKey()
    }

    private fun sellarKeystore(datos: ByteArray, aad: String): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, claveKeystore())
        cipher.updateAAD(aad.toByteArray(Charsets.UTF_8))
        return cipher.iv + cipher.doFinal(datos)
    }

    private fun abrirKeystore(sellado: ByteArray, aad: String): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, claveKeystore(), GCMParameterSpec(128, sellado, 0, 12))
        cipher.updateAAD(aad.toByteArray(Charsets.UTF_8))
        return cipher.doFinal(sellado, 12, sellado.size - 12)
    }

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun b64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)
    private fun b64(texto: String): ByteArray = Base64.getDecoder().decode(texto)
}
