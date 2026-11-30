package com.alberto.medp2p_poc.data.model

import java.text.Normalizer

// Verificación del fármaco al administrar.
//
// El código de la caja se resuelve igual que al crear la pauta (caché local y
// API CIMA) y su nombre se compara con el medicamento de la pauta. CIMA devuelve
// el nombre comercial completo ("PARACETAMOL CINFA 500 mg comprimidos EFG"), así
// que se descartan la dosis, la forma farmacéutica y el laboratorio, y todas las
// palabras que quedan en la pauta (principio activo o marca) tienen que estar en
// la caja. Así, "PARACETAMOL CINFA" no acepta una caja de "IBUPROFENO CINFA".
object VerificacionMedicamento {

    // Palabras que no identifican el medicamento: forma farmacéutica, unidades y enlaces
    private val vacias = setOf(
        "comprimidos", "comprimido", "capsulas", "capsula", "duras", "blandas", "sobres", "sobre",
        "solucion", "suspension", "jarabe", "gotas", "oral", "orales", "inyectable", "polvo",
        "recubiertos", "recubierto", "pelicula", "efervescentes", "efervescente", "dispersables",
        "liberacion", "prolongada", "modificada", "gastrorresistentes", "masticables", "bucodispersables",
        "mg", "ml", "mcg", "g", "ui", "efg", "con", "para", "de", "del", "y", "en", "al")

    // Laboratorios habituales: el mismo laboratorio fabrica medicamentos distintos
    private val laboratorios = setOf(
        "cinfa", "normon", "kern", "pharma", "farma", "stada", "teva", "sandoz", "mylan", "viatris",
        "ratiopharm", "aurobindo", "pensa", "apotex", "combix", "cuve", "alter", "tarbis", "zentiva",
        "qualigen", "aristo", "bexal", "almus", "accord", "ranbaxy", "sun", "esteve", "ferrer",
        "uriach", "rovi", "faes", "vir", "davur", "mabo", "medochemie", "krka", "ratio", "edigen",
        "galenicum", "tecnigen", "sabater", "lareq", "pharmagenus", "kabi", "fresenius", "pfizer",
        "bayer", "sanofi", "novartis", "abbott", "angelini", "menarini", "italfarmaco", "chiesi")

    private fun palabras(texto: String): List<String> =
        Normalizer.normalize(texto.lowercase(), Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")                 // sin tildes
            .split(Regex("[^a-z0-9]+"))
            .filter { it.isNotEmpty() && it.any(Char::isLetter) && it !in vacias && it !in laboratorios }

    /** [p] (de la pauta) aparece en [c] (de la caja). Las palabras cortas solo admiten un número detrás (D → D3). */
    private fun encaja(p: String, c: String): Boolean = when {
        p == c -> true
        p.length < 4 -> c.startsWith(p) && c.drop(p.length).all(Char::isDigit)
        else -> c.length >= 4 && (c.startsWith(p) || p.startsWith(c))
    }

    /** true si el nombre de la caja escaneada corresponde al medicamento de la pauta. */
    fun coincide(medicamentoPauta: String, nombreEscaneado: String): Boolean {
        val pauta = palabras(medicamentoPauta)
        val caja = palabras(nombreEscaneado)
        if (pauta.isEmpty() || caja.isEmpty()) return false
        return pauta.all { p -> caja.any { c -> encaja(p, c) } }
    }
}
