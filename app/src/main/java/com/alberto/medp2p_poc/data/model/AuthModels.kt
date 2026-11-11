package com.alberto.medp2p_poc.data.model

// Perfil del usuario de este dispositivo. Solo hay uno por instalación.

enum class UserRole(val displayLabel: String) {
    CUIDADOR("Cuidador"),
    PACIENTE("Paciente");
}

data class UserSession(
    val peerId: String,
    val displayName: String,
    val role: UserRole,
    val photoUri: String = "",
    val lastLoginAt: Long = System.currentTimeMillis(),
    val authenticatedAt: Long = System.currentTimeMillis()
)
