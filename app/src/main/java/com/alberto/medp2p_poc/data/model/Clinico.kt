package com.alberto.medp2p_poc.data.model

import kotlinx.serialization.Serializable
import java.util.UUID

// ══════════════════════════════════════════════════════════════════════
// Modelo clínico de la aplicación. Vocabulario único en todo el código,
// la base de datos y el protocolo:
//   - paciente: persona que recibe la medicación.
//   - cuidador: familiar o persona de su entorno que la administra.
//   - pauta:    tratamiento (medicamento, dosis, cada cuántas horas, hasta cuándo).
//   - toma:     una dosis administrada, asociada a la dosis prevista de su pauta.
//   - evento:   cambio posterior sobre una pauta o una toma (suspender o
//               anular). Nunca se borra ni se modifica nada: se añade un evento.
// ══════════════════════════════════════════════════════════════════════

@Serializable
data class Pauta(
    val id: String = UUID.randomUUID().toString(),
    val pacientePeerId: String,
    val autorPeerId: String,     // cuidador que la creó (y la firmó)
    val medicacion: String,
    val dosis: String,
    val intervaloHoras: Int,
    val fechaInicio: Long,
    val fechaFin: Long
)

@Serializable
data class RegistroToma(
    val id: String = UUID.randomUUID().toString(),
    val pautaId: String,
    val pacientePeerId: String,
    val autorPeerId: String,     // cuidador que la administró (y la firmó)
    val timestamp: Long = System.currentTimeMillis(),
    val temperatura: Float? = null,
    val sintomas: String? = null,
    val notas: String? = null,
    val dosisProgramada: Long = 0L   // hora prevista de la dosis: identificador común de la toma
)

/** Tipos de evento sobre registros ya existentes (append-only). */
object TipoEvento {
    const val SUSPENDER_PAUTA = "SUSPENDER_PAUTA"
    const val ANULAR_TOMA = "ANULAR_TOMA"
}

@Serializable
data class EventoClinico(
    val id: String = UUID.randomUUID().toString(),
    val tipo: String,             // TipoEvento
    val objetivoId: String,       // id de la pauta o de la toma afectada
    val pacientePeerId: String,
    val autorPeerId: String,
    val timestamp: Long = System.currentTimeMillis(),
    val motivo: String = ""
)

/** Nota clínica libre entre dispositivos vinculados. */
@Serializable
data class NotaClinica(
    val id: String = UUID.randomUUID().toString(),
    val pacientePeerId: String,
    val texto: String,
    val timestamp: Long = System.currentTimeMillis(),
    val esMia: Boolean = false,
    val autorNombre: String = ""
)
