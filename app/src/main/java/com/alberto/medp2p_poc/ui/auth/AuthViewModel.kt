package com.alberto.medp2p_poc.ui.auth

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.alberto.medp2p_poc.data.db.AppDatabaseHelper
import com.alberto.medp2p_poc.data.medidas.RegistroMedidas
import com.alberto.medp2p_poc.data.model.UserRole
import com.alberto.medp2p_poc.data.model.UserSession
import com.alberto.medp2p_poc.data.security.CajaFuerte
import com.alberto.medp2p_poc.notificaciones.Recordatorios
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed class AuthUiState {
    object CheckingLocalProfile : AuthUiState()
    /** [versionAnteriorBorrada]: se borraron datos de una versión incompatible de la app. */
    data class ShowRegistration(val versionAnteriorBorrada: Boolean = false) : AuthUiState()
    data class ShowLogin(val displayName: String) : AuthUiState()
    data class Processing(val message: String) : AuthUiState()
    data class Authenticated(val session: UserSession) : AuthUiState()
    data class Error(val userMessage: String, val previousState: AuthUiState) : AuthUiState()
}

// ══════════════════════════════════════════════════════════════════════
// Registro, inicio y cierre de sesión. No se guarda ningún hash de la
// contraseña: la contraseña deriva la clave que abre la caja fuerte
// (CajaFuerte), así que es correcta si y solo si la caja se abre.
// ══════════════════════════════════════════════════════════════════════
class AuthViewModel(application: Application) : AndroidViewModel(application) {

    private val _uiState = MutableStateFlow<AuthUiState>(AuthUiState.CheckingLocalProfile)
    val uiState: StateFlow<AuthUiState> = _uiState.asStateFlow()

    private val app get() = getApplication<Application>()

    companion object {
        private const val TAG = "P2P_AUTH"
        private const val MIN_PASSWORD_LENGTH = 8
    }

    init { comprobarPerfil() }

    private fun comprobarPerfil() {
        viewModelScope.launch(Dispatchers.IO) {
            val borrada = CajaFuerte.limpiarVersionAnterior(app)
            val perfil = CajaFuerte.perfil(app)
            _uiState.value = if (perfil != null) AuthUiState.ShowLogin(perfil.nombre)
                             else AuthUiState.ShowRegistration(borrada)
        }
    }

    fun register(displayName: String, password: String, role: UserRole) {
        if (_uiState.value is AuthUiState.Processing) return
        val anterior = _uiState.value as? AuthUiState.ShowRegistration ?: AuthUiState.ShowRegistration()
        validar(displayName, password)?.let {
            _uiState.value = AuthUiState.Error(it, anterior)
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.value = AuthUiState.Processing("Creando tu identidad segura…")
            val clave = password.toCharArray()
            try {
                // Por si quedaban restos de una cuenta anterior
                AppDatabaseHelper.borrar(app)
                val perfil = CajaFuerte.crear(app, displayName.trim(), role, clave)
                AppDatabaseHelper.get(app).insertarPerfil(perfil.peerId, perfil.nombre, perfil.rol.name)
                Log.d(TAG, "✅ Registro completado. PeerId=${perfil.peerId}")
                _uiState.value = AuthUiState.Authenticated(UserSession(perfil.peerId, perfil.nombre, perfil.rol))
            } catch (e: Exception) {
                Log.e(TAG, "❌ Error en registro: ${e.stackTraceToString()}")
                CajaFuerte.borrar(app)
                AppDatabaseHelper.borrar(app)
                _uiState.value = AuthUiState.Error("No se pudo crear tu perfil. Inténtalo de nuevo.", anterior)
            } finally {
                clave.fill('\u0000')
            }
        }
    }

    fun login(password: String) {
        if (_uiState.value is AuthUiState.Processing) return
        val actual = _uiState.value
        if (password.isBlank()) {
            _uiState.value = AuthUiState.Error("Introduce tu contraseña.", actual)
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.value = AuthUiState.Processing("Verificando la contraseña…")
            val clave = password.toCharArray()
            try {
                val perfil = CajaFuerte.perfil(app)
                if (perfil == null) {
                    _uiState.value = AuthUiState.Error("No se encontró ningún perfil. Registra uno nuevo.",
                        AuthUiState.ShowRegistration())
                    return@launch
                }
                if (!CajaFuerte.desbloquear(app, clave)) {
                    _uiState.value = AuthUiState.Error("Contraseña incorrecta. Inténtalo de nuevo.",
                        AuthUiState.ShowLogin(perfil.nombre))
                    return@launch
                }
                val db = AppDatabaseHelper.get(app)
                val local = db.obtenerPerfil(perfil.peerId)
                db.actualizarUltimoAcceso(perfil.peerId)
                val session = UserSession(
                    peerId      = perfil.peerId,
                    displayName = local?.nombre ?: perfil.nombre,
                    role        = perfil.rol,
                    photoUri    = local?.fotoUri.orEmpty(),
                    lastLoginAt = local?.ultimoAcceso?.takeIf { it > 0 } ?: System.currentTimeMillis()
                )
                Log.d(TAG, "✅ Sesión iniciada: ${session.displayName}")
                _uiState.value = AuthUiState.Authenticated(session)
            } catch (e: Exception) {
                Log.e(TAG, "❌ Error en login: ${e.message}")
                CajaFuerte.bloquear()
                _uiState.value = AuthUiState.Error("Error al abrir tus datos.", actual)
            } finally {
                clave.fill('\u0000')
            }
        }
    }

    /** Cierra la sesión sin borrar nada: las claves dejan de estar en memoria. */
    fun logout() {
        CajaFuerte.bloquear()
        comprobarPerfil()
        Log.d(TAG, "Sesión cerrada.")
    }

    /**
     * Borra la cuenta de este dispositivo: caja fuerte (identidad y claves),
     * base de datos, recordatorios y mediciones. No se puede deshacer.
     */
    fun borrarCuentaLocal() {
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.value = AuthUiState.Processing("Eliminando los datos de este dispositivo…")
            runCatching {
                // Primero la caja fuerte: sin su clave nada puede volver a abrir la base de datos
                CajaFuerte.borrar(app)
                AppDatabaseHelper.borrar(app)
                Recordatorios.cancelar(app)
                RegistroMedidas.borrar(app)
            }.onFailure { Log.e(TAG, "Error borrando la cuenta: ${it.message}") }
            _uiState.value = AuthUiState.ShowRegistration()
        }
    }

    fun dismissError() {
        val current = _uiState.value
        if (current is AuthUiState.Error) _uiState.value = current.previousState
    }

    private fun validar(name: String, password: String): String? = when {
        name.isBlank() -> "Introduce tu nombre completo."
        name.trim().length < 2 -> "El nombre debe tener al menos 2 caracteres."
        password.length < MIN_PASSWORD_LENGTH -> "La contraseña debe tener al menos $MIN_PASSWORD_LENGTH caracteres."
        else -> null
    }
}
