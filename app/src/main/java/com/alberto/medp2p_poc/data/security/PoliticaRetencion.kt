package com.alberto.medp2p_poc.data.security

// Cuánto se conservan las claves de cifrado anteriores tras renovar: hasta que todos
// los vínculos confirman la nueva y pasa GRACIA_MS, o como máximo MAX_RETENCION_MS.
// Si luego llega un mensaje cifrado con una clave borrada se responde STALE_KEY.
// La clave vigente nunca se borra.
object PoliticaRetencion {

    const val GRACIA_MS = 7L * 24 * 60 * 60 * 1000
    const val MAX_RETENCION_MS = 30L * 24 * 60 * 60 * 1000

    data class Epoca(val epoch: Int, val createdAt: Long)

    /**
     * Épocas que se pueden borrar. [minConfirmado] es la menor época propia que
     * algún par vinculado conoce (null si no hay pares).
     */
    fun epocasABorrar(claves: List<Epoca>, minConfirmado: Int?, ahora: Long): Set<Int> {
        val ordenadas = claves.sortedBy { it.epoch }
        val vigente = ordenadas.lastOrNull()?.epoch ?: return emptySet()
        val confirmadoPorTodos = minConfirmado ?: vigente
        return ordenadas.zipWithNext().mapNotNull { (clave, siguiente) ->
            val desdeRenovacion = ahora - siguiente.createdAt
            val borrar = desdeRenovacion >= MAX_RETENCION_MS ||
                (clave.epoch < confirmadoPorTodos && desdeRenovacion >= GRACIA_MS)
            if (borrar && clave.epoch != vigente) clave.epoch else null
        }.toSet()
    }
}
