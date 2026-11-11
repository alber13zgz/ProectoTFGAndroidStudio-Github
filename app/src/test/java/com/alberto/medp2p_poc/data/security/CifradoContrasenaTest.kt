package com.alberto.medp2p_poc.data.security

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

// Protección de los secretos con la contraseña (la capa del Keystore se prueba en el móvil)
class CifradoContrasenaTest {

    // Pocas iteraciones para que el test sea rápido; en la app son 600 000
    private val iter = 1_000
    private val sal = CifradoContrasena.nuevaSal()
    private val dek = CifradoContrasena.nuevaClave()

    @Test
    fun contrasenaCorrecta_abreLaClaveDeDatos() {
        val sellada = CifradoContrasena.sellar(CifradoContrasena.derivarClave("correcta1".toCharArray(), sal, iter), dek, "dek")
        val kek = CifradoContrasena.derivarClave("correcta1".toCharArray(), sal, iter)
        assertArrayEquals(dek, CifradoContrasena.abrir(kek, sellada, "dek"))
    }

    // No hay hash que comparar: con otra contraseña la etiqueta GCM no cuadra
    @Test
    fun contrasenaIncorrecta_noAbre() {
        val sellada = CifradoContrasena.sellar(CifradoContrasena.derivarClave("correcta1".toCharArray(), sal, iter), dek, "dek")
        val mala = CifradoContrasena.derivarClave("incorrecta".toCharArray(), sal, iter)
        assertThrows(Exception::class.java) { CifradoContrasena.abrir(mala, sellada, "dek") }
    }

    // Otra sal da otra clave: dos usuarios con la misma contraseña no comparten KEK
    @Test
    fun salDistinta_claveDistinta() {
        val a = CifradoContrasena.derivarClave("misma".toCharArray(), CifradoContrasena.nuevaSal(), iter)
        val b = CifradoContrasena.derivarClave("misma".toCharArray(), CifradoContrasena.nuevaSal(), iter)
        assertFalse(a.contentEquals(b))
    }

    // El AAD impide usar un secreto en lugar de otro (p. ej. la clave de la BD como identidad)
    @Test
    fun aadDistinto_noAbre() {
        val sellado = CifradoContrasena.sellar(dek, "secreto".toByteArray(), "clave_bd")
        assertThrows(Exception::class.java) { CifradoContrasena.abrir(dek, sellado, "identidad") }
        val alterado = sellado.copyOf().also { it[20] = (it[20].toInt() xor 1).toByte() }
        assertThrows(Exception::class.java) { CifradoContrasena.abrir(dek, alterado, "clave_bd") }
    }
}
