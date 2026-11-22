package com.alberto.medp2p_poc.data.model

import java.util.UUID

// ──────────────────────────────────────────────────────────────────────
// Paciente en el directorio del cuidador (tabla paciente_vinculado). El
// peerId identifica su dispositivo y no se muestra en la interfaz.
// avatarColorIndex da a cada paciente un color fijo sin guardar imágenes.
// ──────────────────────────────────────────────────────────────────────

data class Patient(
    val id: String = UUID.randomUUID().toString(),
    val fullName: String,
    val peerId: String,
    val allergies: String = "",
    val notes: String = "",
    val linkedAt: Long = System.currentTimeMillis(),
    val lastSyncAt: Long? = null,
    val isFavorite: Boolean = false,
    val avatarColorIndex: Int = 0,
    val photoUri: String = "",
    /** El paciente todavía no ha aceptado la vinculación en su móvil. */
    val pendiente: Boolean = false
) {
    /** Iniciales para el avatar circular (máx. 2 caracteres). */
    val initials: String
        get() = fullName
            .split(" ")
            .take(2)
            .mapNotNull { it.firstOrNull()?.uppercase() }
            .joinToString("")
            .ifEmpty { "?" }
}