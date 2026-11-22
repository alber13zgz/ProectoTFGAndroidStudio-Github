package com.alberto.medp2p_poc.ui.patients.detail

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.alberto.medp2p_poc.data.db.AppDatabaseHelper
import com.alberto.medp2p_poc.data.db.AppDatabaseHelper.PautaSuspendida
import com.alberto.medp2p_poc.data.model.DetectorDuplicados
import com.alberto.medp2p_poc.data.model.NotaClinica
import com.alberto.medp2p_poc.data.model.Patient
import com.alberto.medp2p_poc.data.model.Pauta
import com.alberto.medp2p_poc.data.model.TomaHistorial
import com.alberto.medp2p_poc.data.p2p.protocolo.TomaPayload
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json

data class PatientDetailState(
    val patient: Patient? = null,
    val pautasActivas: List<Pauta> = emptyList(),
    val pautasSuspendidas: List<PautaSuspendida> = emptyList(),
    val tomas: List<TomaHistorial> = emptyList(),
    /** Dosis de los últimos 7 días que nadie registró (no desaparecen sin rastro). */
    val omitidas: List<com.alberto.medp2p_poc.data.model.AlertaDosis> = emptyList(),
    val notas: List<NotaClinica> = emptyList(),
    val isLoading: Boolean = true,
    val errorMessage: String? = null
)

/** Ficha de un paciente en el móvil del cuidador: datos, pautas, tomas y notas. */
class PatientDetailViewModel(application: Application) : AndroidViewModel(application) {

    private val dbHelper get() = AppDatabaseHelper.get(getApplication())
    private val json = Json { ignoreUnknownKeys = true }

    private val _state = MutableStateFlow(PatientDetailState())
    val state: StateFlow<PatientDetailState> = _state.asStateFlow()

    private var ownerPeerId: String = ""

    /** Carga (o recarga, sin mostrar el indicador de carga) todos los datos del paciente. */
    fun loadPatientDetail(peerId: String, ownerPeerId: String) {
        this.ownerPeerId = ownerPeerId
        viewModelScope.launch(Dispatchers.IO) {
            val primeraVez = _state.value.patient?.peerId != peerId
            if (primeraVez) _state.value = PatientDetailState(isLoading = true)
            try {
                val patient = dbHelper.obtenerPacientePorPeerId(peerId, ownerPeerId)
                if (patient == null) {
                    _state.value = PatientDetailState(isLoading = false,
                        errorMessage = "Este paciente ya no está vinculado contigo.")
                    return@launch
                }
                _state.value = PatientDetailState(
                    patient           = patient,
                    pautasActivas     = dbHelper.obtenerPautasActivas(peerId),
                    pautasSuspendidas = dbHelper.obtenerPautasSuspendidas(peerId),
                    tomas             = cargarTomas(peerId),
                    omitidas          = dbHelper.obtenerDosisOmitidas(peerId, System.currentTimeMillis(),
                                            7L * 24 * 60 * 60 * 1000),
                    notas             = dbHelper.obtenerNotas(peerId, ownerPeerId),
                    isLoading         = false
                )
            } catch (e: Exception) {
                Log.e("P2P_DETAIL", "Error cargando el detalle: ${e.message}")
                _state.value = _state.value.copy(isLoading = false, errorMessage = "Error al cargar los datos.")
            }
        }
    }

    /**
     * Historial de tomas con el autor de cada una, las anuladas y las posibles
     * dosis duplicadas (p. ej. dos cuidadores sin conexión a la vez).
     */
    private fun cargarTomas(patientPeerId: String): List<TomaHistorial> {
        val tomas = dbHelper.obtenerHistorialTomas(patientPeerId).map { fila ->
            val nombreDeclarado = runCatching {
                json.decodeFromString<TomaPayload>(fila.contenidoFirmado).autorNombre
            }.getOrDefault("")
            TomaHistorial(
                id = fila.id, pautaId = fila.pautaId, medicacion = fila.medicacion, dosis = fila.dosis,
                intervaloHoras = fila.intervaloHoras, timestamp = fila.timestamp,
                autorPeerId = fila.autorPeerId,
                autorNombre = when {
                    fila.autorPeerId == ownerPeerId -> "ti"
                    nombreDeclarado.isNotBlank() -> nombreDeclarado
                    else -> "cuidador …${fila.autorPeerId.takeLast(6)}"
                },
                temperatura = fila.temperatura, sintomas = fila.sintomas, notas = fila.notas,
                firmada = fila.firma.isNotEmpty(),
                dosisProgramada = fila.dosisProgramada,
                anulada = fila.anulada, motivoAnulacion = fila.motivoAnulacion
            )
        }
        return DetectorDuplicados.marcar(tomas)
    }
}
