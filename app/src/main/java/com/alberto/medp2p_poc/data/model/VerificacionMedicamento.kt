package com.alberto.medp2p_poc.data.model

import java.text.Normalizer

// ══════════════════════════════════════════════════════════════════════
// Verificación del fármaco al administrar.
//
// Antes de registrar una toma, el cuidador puede escanear la caja que tiene
// en la mano. El código se resuelve igual que al crear la pauta (caché local
// y API CIMA) y su nombre se compara con el medicamento de la pauta. CIMA
// devuelve el nombre comercial completo ("PARACETAMOL CINFA 500 mg
// comprimidos EFG") y la pauta suele tener solo el principio activo o la
// marca, así que basta con que una palabra significativa coincida.
// ══════════════════════════════════════════════════════════════════════
object VerificacionMedicamento {

    private val vacias = setOf("comprimidos", "comprimido", "capsulas", "capsula", "sobres", "solucion",
        "oral", "recubiertos", "pelicula", "efervescentes", "mg", "ml", "efg", "con", "para")

    private fun palabras(texto: String): Set<String> =
        Normalizer.normalize(texto.lowercase(), Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")              // sin tildes
            .split(Regex("[^a-z0-9]+"))
            .filter { it.length >= 4 && it !in vacias && !it.all(Char::isDigit) }
            .toSet()

    /** true si el nombre de la caja escaneada corresponde al medicamento de la pauta. */
    fun coincide(medicamentoPauta: String, nombreEscaneado: String): Boolean {
        val pauta = palabras(medicamentoPauta)
        val caja = palabras(nombreEscaneado)
        if (pauta.isEmpty() || caja.isEmpty()) return false
        return pauta.any { p -> caja.any { c -> c.startsWith(p) || p.startsWith(c) } }
    }
}
