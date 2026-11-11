package com.alberto.medp2p_poc.data.security

import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

// ══════════════════════════════════════════════════════════════════════
// Protección de los secretos con la contraseña del usuario.
//
// De la contraseña se deriva una clave (KEK) con PBKDF2-HMAC-SHA256 y
// 600 000 iteraciones (valor recomendado por OWASP para esta función).
// La KEK cifra con AES-256-GCM la clave de datos (DEK) del dispositivo,
// que a su vez cifra las claves privadas y la clave de la base de datos.
//
// No se guarda ningún hash de la contraseña: si la contraseña es incorrecta,
// la etiqueta GCM no cuadra y la DEK no se puede abrir.
//
// Esta parte no depende de Android (se prueba con JUnit); la capa del
// Android Keystore se añade encima en CajaFuerte.
// ══════════════════════════════════════════════════════════════════════
object CifradoContrasena {

    const val ITERACIONES = 600_000
    private const val LONGITUD_CLAVE_BITS = 256
    private const val LONGITUD_SAL = 16
    private const val LONGITUD_IV = 12
    private const val TAG_BITS = 128
    private val random = SecureRandom()

    fun nuevaSal(): ByteArray = ByteArray(LONGITUD_SAL).also { random.nextBytes(it) }

    fun nuevaClave(): ByteArray = ByteArray(LONGITUD_CLAVE_BITS / 8).also { random.nextBytes(it) }

    /** KEK = PBKDF2-HMAC-SHA256(contraseña, sal, iteraciones). */
    fun derivarClave(contrasena: CharArray, sal: ByteArray, iteraciones: Int = ITERACIONES): ByteArray {
        val spec = PBEKeySpec(contrasena, sal, iteraciones, LONGITUD_CLAVE_BITS)
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    /** AES-256-GCM: devuelve [IV 12 B | cifrado + etiqueta]. [aad] vincula el dato a su uso. */
    fun sellar(clave: ByteArray, datos: ByteArray, aad: String): ByteArray {
        val iv = ByteArray(LONGITUD_IV).also { random.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(clave, "AES"), GCMParameterSpec(TAG_BITS, iv))
        cipher.updateAAD(aad.toByteArray(Charsets.UTF_8))
        return iv + cipher.doFinal(datos)
    }

    /** Inversa de [sellar]. Lanza excepción si la clave es incorrecta o el dato se ha alterado. */
    fun abrir(clave: ByteArray, sellado: ByteArray, aad: String): ByteArray {
        require(sellado.size > LONGITUD_IV) { "Dato cifrado truncado" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(clave, "AES"),
            GCMParameterSpec(TAG_BITS, sellado, 0, LONGITUD_IV))
        cipher.updateAAD(aad.toByteArray(Charsets.UTF_8))
        return cipher.doFinal(sellado, LONGITUD_IV, sellado.size - LONGITUD_IV)
    }
}
