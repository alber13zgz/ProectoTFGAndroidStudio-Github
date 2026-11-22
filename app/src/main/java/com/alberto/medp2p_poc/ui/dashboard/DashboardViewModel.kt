package com.alberto.medp2p_poc.ui.dashboard

import android.app.Application
import android.content.Context
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.alberto.medp2p_poc.data.db.AppDatabaseHelper
import com.alberto.medp2p_poc.data.db.AppDatabaseHelper.CuidadorVinculado
import com.alberto.medp2p_poc.data.medidas.RegistroMedidas
import com.alberto.medp2p_poc.data.model.AlertaDosis
import com.alberto.medp2p_poc.data.model.ConflictoDosis
import com.alberto.medp2p_poc.data.model.EventoClinico
import com.alberto.medp2p_poc.data.model.Patient
import com.alberto.medp2p_poc.data.model.Pauta
import com.alberto.medp2p_poc.data.model.RegistroToma
import com.alberto.medp2p_poc.data.model.TipoEvento
import com.alberto.medp2p_poc.data.model.UserRole
import com.alberto.medp2p_poc.data.model.UserSession
import com.alberto.medp2p_poc.data.p2p.P2PMessagingService
import com.alberto.medp2p_poc.notificaciones.ServicioSincronizacion
import com.alberto.medp2p_poc.data.p2p.PairingCode
import com.alberto.medp2p_poc.data.p2p.protocolo.TomaPayload
import com.alberto.medp2p_poc.data.security.KeyVaultManager
import com.alberto.medp2p_poc.notificaciones.Recordatorios
import io.libp2p.core.Host
import io.libp2p.core.crypto.PrivKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File

sealed class ConnectionStatus {
    object Disconnected : ConnectionStatus()
    object Connecting   : ConnectionStatus()
    object Connected    : ConnectionStatus()
    data class Error(val hint: String) : ConnectionStatus()
}

/** Resultado de una acción para mostrarlo en la interfaz (vinculación, avisos…). */
data class LinkResult(val ok: Boolean, val message: String)

/** Intento de registrar una dosis que ya consta como administrada (se pide confirmación). */
data class DosisYaRegistrada(
    val alerta: AlertaDosis,
    val quien: String,
    val cuando: Long,
    val temperatura: Float?,
    val sintomas: String?,
    val notas: String?
)

data class DashboardData(
    val connectionStatus: ConnectionStatus = ConnectionStatus.Disconnected,
    val patientCount: Int = 0,
    val pendingNotifications: Int = 0,
    val lastSyncTimestamp: Long? = null,
    val lastLoginAt: Long? = null,
    val displayName: String = "",
    val photoUri: String = "",
    val role: UserRole = UserRole.CUIDADOR,
    val ownerPeerId: String = ""
)

class DashboardViewModel(application: Application) : AndroidViewModel(application) {

    companion object {
        private const val TAG = "P2P_NETWORK"
        private const val VENTANA_CONFLICTOS_MS = 48L * 3_600_000
        private const val VENTANA_RECORDATORIOS_MS = 48L * 3_600_000
    }

    private val _dashboard = MutableStateFlow(DashboardData())
    val dashboard: StateFlow<DashboardData> = _dashboard.asStateFlow()

    /** PACIENTE: sus cuidadores vinculados. */
    private val _cuidadores = MutableStateFlow<List<CuidadorVinculado>>(emptyList())
    val cuidadoresVinculados: StateFlow<List<CuidadorVinculado>> = _cuidadores.asStateFlow()

    /** CUIDADOR: dosis previstas que tocan ahora y aún no se han registrado. */
    private val _alertasPendientes = MutableStateFlow<List<AlertaDosis>>(emptyList())
    val alertasPendientes: StateFlow<List<AlertaDosis>> = _alertasPendientes.asStateFlow()

    /** Dosis previstas registradas dos veces en las últimas 48 h (posible sobredosificación). */
    private val _conflictosDosis = MutableStateFlow<List<ConflictoDosis>>(emptyList())
    val conflictosDosis: StateFlow<List<ConflictoDosis>> = _conflictosDosis.asStateFlow()

    /** Al registrar una toma de una dosis que ya consta como dada: la interfaz pide confirmación. */
    private val _dosisYaRegistrada = MutableSharedFlow<DosisYaRegistrada>(extraBufferCapacity = 2)
    val dosisYaRegistrada: SharedFlow<DosisYaRegistrada> = _dosisYaRegistrada

    /** PACIENTE: sus pautas vigentes. */
    private val _pautasPropias = MutableStateFlow<List<Pauta>>(emptyList())
    val pautasPacienteActivas: StateFlow<List<Pauta>> = _pautasPropias.asStateFlow()

    /** CUIDADOR: sus pacientes (para el formulario de pautas y el panel). */
    private val _pacientes = MutableStateFlow<List<Patient>>(emptyList())
    val pacientes: StateFlow<List<Patient>> = _pacientes.asStateFlow()

    /** Resultados y avisos para mostrar en cualquier pantalla. */
    private val _linkEvents = MutableSharedFlow<LinkResult>(extraBufferCapacity = 8)
    val linkEvents: SharedFlow<LinkResult> = _linkEvents

    /** PACIENTE: solicitudes de vinculación que tiene que aceptar o rechazar. */
    private val _solicitudes = MutableStateFlow<List<P2PMessagingService.SolicitudVinculacion>>(emptyList())
    val solicitudesVinculacion: StateFlow<List<P2PMessagingService.SolicitudVinculacion>> = _solicitudes.asStateFlow()

    /** Cambia cada vez que llegan o se envían datos: las pantallas abiertas recargan. */
    private val _cambios = MutableStateFlow(0L)
    val cambios: StateFlow<Long> = _cambios.asStateFlow()

    var activeHost: Host? = null
        private set

    private var storedPrivateKey: PrivKey? = null
    private val dbHelper get() = AppDatabaseHelper.get(getApplication())
    private lateinit var messagingService: P2PMessagingService
    private val json = Json { ignoreUnknownKeys = true }

    val currentOwnerPeerId: String get() = _dashboard.value.ownerPeerId
    private val esCuidador: Boolean get() = _dashboard.value.role == UserRole.CUIDADOR

    // ══════════════════════════════════════════════════════════════
    // Arranque
    // ══════════════════════════════════════════════════════════════

    fun initialize(session: UserSession) {
        storedPrivateKey = KeyVaultManager(getApplication()).retrievePrivateKey()
        _dashboard.value = _dashboard.value.copy(
            displayName = session.displayName,
            role        = session.role,
            photoUri    = session.photoUri,
            ownerPeerId = session.peerId,
            lastLoginAt = session.lastLoginAt
        )
        // Reutiliza el nodo si sigue en marcha (se cerró la pantalla, no la sesión)
        messagingService = P2PMessagingService.obtener(getApplication(), dbHelper, session.peerId)
        ServicioSincronizacion.iniciar(getApplication())

        viewModelScope.launch {
            messagingService.syncEvents.collect { timestamp ->
                _dashboard.value = _dashboard.value.copy(lastSyncTimestamp = timestamp)
                recargar()
            }
        }
        viewModelScope.launch {
            messagingService.avisos.collect { _linkEvents.emit(LinkResult(true, it)) }
        }
        viewModelScope.launch {
            messagingService.solicitudesVinculacion.collect { _solicitudes.value = it }
        }
        // Reconexión automática: el servicio reintenta el relay en segundo plano
        viewModelScope.launch {
            messagingService.relayConectado.collect { conectado ->
                val actual = _dashboard.value.connectionStatus
                if (conectado) {
                    activeHost = messagingService.currentHost
                    if (actual !is ConnectionStatus.Connected)
                        _dashboard.value = _dashboard.value.copy(connectionStatus = ConnectionStatus.Connected)
                } else if (actual is ConnectionStatus.Connected) {
                    _dashboard.value = _dashboard.value.copy(connectionStatus = ConnectionStatus.Error(
                        "Sin conexión. Los cambios se guardan y se enviarán al recuperarla."))
                }
            }
        }

        recargar()
        startP2PNode()
    }

    /** Recarga todo lo que muestran los paneles y reprograma los recordatorios. */
    private fun recargar() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val owner = currentOwnerPeerId
                val ahora = System.currentTimeMillis()
                if (esCuidador) {
                    val pacientes = dbHelper.obtenerPacientes(owner)
                    _pacientes.value = pacientes
                    _dashboard.value = _dashboard.value.copy(patientCount = pacientes.size)
                    _alertasPendientes.value = dbHelper.obtenerAlertasPendientes(owner, ahora)
                    _conflictosDosis.value = dbHelper.obtenerConflictosDosis(owner, ahora - VENTANA_CONFLICTOS_MS)
                } else {
                    _cuidadores.value = dbHelper.obtenerCuidadoresVinculados(owner)
                    _pautasPropias.value = dbHelper.obtenerPautasActivas(owner, ahora)
                }
                _dashboard.value = _dashboard.value.copy(pendingNotifications = dbHelper.contarMensajesPendientes(owner))
                Recordatorios.programar(getApplication(),
                    dbHelper.proximasDosis(owner, esCuidador, ahora, ahora + VENTANA_RECORDATORIOS_MS), esCuidador)
                _cambios.value = ahora
            } catch (e: Exception) {
                Log.e(TAG, "Error recargando datos: ${e.message}")
            }
        }
    }

    fun refreshCounters() = recargar()

    private fun startP2PNode() {
        viewModelScope.launch(Dispatchers.IO) {
            _dashboard.value = _dashboard.value.copy(connectionStatus = ConnectionStatus.Connecting)
            try {
                // Sin la identidad real no se puede firmar: se falla claramente
                val privKey = checkNotNull(storedPrivateKey) { "Identidad criptográfica no disponible" }
                val node = messagingService.start(privKey, currentOwnerPeerId)
                activeHost = node
                _dashboard.value = _dashboard.value.copy(
                    connectionStatus = ConnectionStatus.Connected,
                    lastSyncTimestamp = System.currentTimeMillis())
            } catch (e: Exception) {
                Log.e(TAG, "❌ Error arrancando el nodo: ${e.message}")
                _dashboard.value = _dashboard.value.copy(connectionStatus = ConnectionStatus.Error(
                    "Sin conexión con el servidor. La app funciona en modo local y enviará los cambios al reconectar."))
            }
        }
    }

    fun retryConnection() {
        if (_dashboard.value.connectionStatus is ConnectionStatus.Connecting) return
        startP2PNode()
    }

    // ══════════════════════════════════════════════════════════════
    // Vinculación
    // ══════════════════════════════════════════════════════════════

    /**
     * PACIENTE: genera un código de vinculación de un solo uso (válido 15 min)
     * para mostrarlo en el QR. Cada apertura del diálogo crea uno nuevo.
     */
    suspend fun generarCodigoVinculacion(): String = withContext(Dispatchers.IO) {
        val owner = currentOwnerPeerId
        val token = PairingCode.generarToken()
        val clave = messagingService.claveCifradoActual()
        dbHelper.guardarCodigoVinculacion(owner, token, System.currentTimeMillis() + PairingCode.VALIDEZ_MS)
        PairingCode.codificar(owner, token, clave.epoch, clave.publicKey)
    }

    /**
     * CUIDADOR: vincula un paciente a partir del código leído de su QR. El
     * paciente solo queda guardado si devuelve un ACK firmado (aceptó el código).
     */
    fun linkPatient(fullName: String, pairingCode: String, allergies: String = "") {
        viewModelScope.launch(Dispatchers.IO) {
            val owner = currentOwnerPeerId
            val code = PairingCode.parse(pairingCode)
            if (code == null) {
                _linkEvents.emit(LinkResult(false, "Código no válido. Escanea el QR del paciente o copia su código completo."))
                return@launch
            }
            val node = activeHost
            if (node == null) {
                _linkEvents.emit(LinkResult(false, "Sin conexión: la vinculación necesita red."))
                return@launch
            }
            // Queda pendiente hasta que el paciente acepte la vinculación en su móvil
            val patient = Patient(
                fullName = fullName.trim(), peerId = code.peerId, allergies = allergies.trim(),
                avatarColorIndex = (fullName.hashCode() and 0x7FFFFFFF) % 8,
                lastSyncAt = System.currentTimeMillis(), pendiente = true)
            val yaExistia = dbHelper.obtenerPacientePorPeerId(code.peerId, owner) != null
            try {
                // Se guarda ANTES de enviar: al aceptar, el paciente envía enseguida su
                // historial firmado y este dispositivo debe reconocerlo ya como paciente
                if (!yaExistia) dbHelper.insertarPaciente(patient, owner)
                val aceptado = messagingService.vincularPaciente(node, code.peerId, _dashboard.value.displayName,
                    code.token, code.keyEpoch, code.keyPub)
                if (!aceptado) {
                    if (!yaExistia) dbHelper.eliminarPaciente(patient.id, revocarClave = false)
                    _linkEvents.emit(LinkResult(false,
                        "No se pudo enviar la solicitud: el paciente debe tener la app abierta y el código no puede estar caducado ni usado."))
                    return@launch
                }
                recargar()
                _linkEvents.emit(LinkResult(true,
                    if (yaExistia) "Solicitud enviada a ${patient.fullName}."
                    else "Solicitud enviada a ${patient.fullName}: tiene que aceptarla en su móvil."))
            } catch (e: Exception) {
                Log.e(TAG, "Error vinculando paciente: ${e.message}")
                if (!yaExistia) runCatching { dbHelper.eliminarPaciente(patient.id, revocarClave = false) }
                _linkEvents.emit(LinkResult(false, "Error al vincular el paciente."))
            }
        }
    }

    /** PACIENTE: acepta o rechaza en su móvil la solicitud de vinculación de un cuidador. */
    fun responderVinculacion(cuidadorPeerId: String, aceptar: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            messagingService.responderVinculacion(cuidadorPeerId, aceptar)
            recargar()
        }
    }

    /**
     * CUIDADOR: deja de atender a un paciente. Se borra ya del directorio local y
     * se encola el aviso para que el paciente revoque su autorización; si no está
     * conectado, le llega al volver. La clave del paciente se borra al confirmarse.
     */
    fun desvincularPaciente(patientId: String, patientPeerId: String, onDone: () -> Unit = {}) {
        viewModelScope.launch(Dispatchers.IO) {
            messagingService.darseDeBajaDePaciente(patientPeerId)
            dbHelper.eliminarPaciente(patientId, revocarClave = false)
            recargar()
            withContext(Dispatchers.Main) { onDone() }
        }
    }

    /**
     * PACIENTE: retira a un cuidador. Desde este momento su dispositivo deja de
     * aceptar sus mensajes y de recibir datos nuevos; el aviso le llega cuando se
     * conecte. Lo que ya tenía en su móvil no se puede borrar a distancia.
     */
    fun desvincularCuidador(cuidadorPeerId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            messagingService.desvincularCuidador(cuidadorPeerId)
            recargar()
        }
    }

    /**
     * Renueva ahora la clave de cifrado y la distribuye a los pares conectados;
     * los demás la recibirán cuando vuelvan a conectarse.
     */
    fun rotarClaveCifrado(onResult: (String) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val node = activeHost
            val mensaje = if (node == null) {
                "Sin conexión: la clave solo se puede renovar con conexión."
            } else {
                val pendientes = messagingService.rotarClaveCifrado(node)
                val epoch = messagingService.claveCifradoActual().epoch
                if (pendientes == 0) "Clave renovada (época $epoch) y confirmada por todos tus vínculos."
                else "Clave renovada (época $epoch). $pendientes vínculo(s) la recibirán al conectarse."
            }
            withContext(Dispatchers.Main) { onResult(mensaje) }
        }
    }

    // ══════════════════════════════════════════════════════════════
    // Pautas, tomas y eventos
    // ══════════════════════════════════════════════════════════════

    fun crearPauta(patientPeerId: String, medicacion: String, dosis: String,
                   intervaloHoras: Int, fechaInicio: Long, fechaFin: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            // El paciente rechazaría la pauta si todavía no ha aceptado la vinculación
            val paciente = dbHelper.obtenerPacientePorPeerId(patientPeerId, currentOwnerPeerId)
            if (paciente?.pendiente == true) {
                _linkEvents.emit(LinkResult(false,
                    "${paciente.fullName} todavía no ha aceptado la vinculación en su móvil."))
                return@launch
            }
            val pauta = Pauta(pacientePeerId = patientPeerId, autorPeerId = currentOwnerPeerId,
                medicacion = medicacion.trim(), dosis = dosis.trim(), intervaloHoras = intervaloHoras,
                fechaInicio = fechaInicio, fechaFin = fechaFin)
            // Offline-first: se guarda y se encola aunque no haya conexión
            messagingService.registrarPauta(pauta)
            recargar()
        }
    }

    /**
     * Registra la toma de una dosis prevista. Si esa dosis ya consta como
     * administrada (por este u otro cuidador) no se registra: se emite
     * [dosisYaRegistrada] para que la interfaz pida confirmación, y solo con
     * [forzar] = true se guarda (quedando marcada como conflicto para todos).
     */
    fun registrarSuministro(alerta: AlertaDosis, temperatura: Float? = null, sintomas: String? = null,
                            notas: String? = null, forzar: Boolean = false) {
        viewModelScope.launch(Dispatchers.IO) {
            val owner = currentOwnerPeerId
            val pauta = alerta.pauta
            val previa = dbHelper.obtenerTomaDeDosis(pauta.id, alerta.dosisProgramada)
            if (previa != null && !forzar) {
                val nombre = if (previa.autorPeerId == owner) "ti" else
                    runCatching { json.decodeFromString<TomaPayload>(previa.contenidoFirmado).autorNombre }
                        .getOrNull()?.takeIf { it.isNotBlank() } ?: "otro cuidador"
                _dosisYaRegistrada.emit(DosisYaRegistrada(alerta, nombre, previa.timestamp, temperatura, sintomas, notas))
                return@launch
            }
            val toma = RegistroToma(pautaId = pauta.id, pacientePeerId = pauta.pacientePeerId, autorPeerId = owner,
                temperatura = temperatura, sintomas = sintomas, notas = notas, dosisProgramada = alerta.dosisProgramada)
            messagingService.registrarToma(toma, _dashboard.value.displayName)
            recargar()
        }
    }

    /** CUIDADOR: suspende una pauta (deja de generar dosis y recordatorios para todos). */
    fun suspenderPauta(pauta: Pauta, motivo: String) {
        viewModelScope.launch(Dispatchers.IO) {
            messagingService.registrarEvento(EventoClinico(tipo = TipoEvento.SUSPENDER_PAUTA, objetivoId = pauta.id,
                pacientePeerId = pauta.pacientePeerId, autorPeerId = currentOwnerPeerId, motivo = motivo.trim()),
                _dashboard.value.displayName)
            recargar()
            _linkEvents.emit(LinkResult(true, "Pauta de ${pauta.medicacion} suspendida."))
        }
    }

    /** CUIDADOR: anula una toma que registró por error. Solo su autor puede hacerlo. */
    fun anularToma(tomaId: String, pacientePeerId: String, autorPeerId: String, motivo: String) {
        if (autorPeerId != currentOwnerPeerId) return
        viewModelScope.launch(Dispatchers.IO) {
            messagingService.registrarEvento(EventoClinico(tipo = TipoEvento.ANULAR_TOMA, objetivoId = tomaId,
                pacientePeerId = pacientePeerId, autorPeerId = currentOwnerPeerId, motivo = motivo.trim()),
                _dashboard.value.displayName)
            recargar()
            _linkEvents.emit(LinkResult(true, "Toma anulada. La dosis vuelve a figurar como pendiente."))
        }
    }

    /**
     * Comprueba ahora la conexión con el móvil del paciente (PING) para que la
     * "última sincronización" que se muestra al registrar una toma sea real.
     */
    fun comprobarSincronizacion(patientPeerId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            if (::messagingService.isInitialized) messagingService.comprobarContacto(patientPeerId)
            recargar()
        }
    }

    // ══════════════════════════════════════════════════════════════
    // Notas
    // ══════════════════════════════════════════════════════════════

    /** Envía una nota libre a [destPeerId] sobre el paciente [pacientePeerId]. */
    fun enviarNota(destPeerId: String, pacientePeerId: String, texto: String) {
        if (texto.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            messagingService.enviarNota(destPeerId, pacientePeerId, texto.trim(), _dashboard.value.displayName)
            recargar()
        }
    }

    // ══════════════════════════════════════════════════════════════
    // Perfil
    // ══════════════════════════════════════════════════════════════

    fun updateProfile(newName: String, newPhotoUri: String) {
        if (newName.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                dbHelper.actualizarPerfil(currentOwnerPeerId, newName.trim(), newPhotoUri)
                com.alberto.medp2p_poc.data.security.CajaFuerte.actualizarNombre(getApplication(), newName.trim())
                _dashboard.value = _dashboard.value.copy(displayName = newName.trim(), photoUri = newPhotoUri)
            } catch (e: Exception) {
                Log.e(TAG, "Error actualizando perfil: ${e.message}")
            }
        }
    }

    fun copyPhotoToPrivateDir(context: Context, sourceUriString: String): String = try {
        val sourceUri = android.net.Uri.parse(sourceUriString)
        val destFile = File(context.filesDir, "profile_${currentOwnerPeerId}.jpg")
        context.contentResolver.openInputStream(sourceUri)?.use { input ->
            destFile.outputStream().use { output -> input.copyTo(output) }
        }
        destFile.absolutePath
    } catch (e: Exception) {
        Log.e(TAG, "Error copiando foto: ${e.message}")
        ""
    }

    /** PACIENTE: sus propias alergias (se guardan en su perfil local). */
    suspend fun getOwnAllergies(): String = withContext(Dispatchers.IO) {
        runCatching { dbHelper.obtenerPerfil(currentOwnerPeerId)?.alergias }.getOrNull().orEmpty()
    }

    fun updateOwnAllergies(allergies: String) {
        viewModelScope.launch(Dispatchers.IO) {
            // Se guardan y se envían a los cuidadores (PERFIL_PACIENTE)
            if (::messagingService.isInitialized) messagingService.actualizarAlergiasPropias(allergies.trim())
            else dbHelper.actualizarAlergiasPropias(currentOwnerPeerId, allergies.trim())
        }
    }

    // ══════════════════════════════════════════════════════════════
    // Mediciones (validación)
    // ══════════════════════════════════════════════════════════════

    fun resumenMedidas(): List<RegistroMedidas.Resumen> = RegistroMedidas.resumen(getApplication())
    fun ficheroMedidas(): File = RegistroMedidas.fichero(getApplication())
    fun borrarMedidas() { RegistroMedidas.borrar(getApplication()) }

    /**
     * Serie de [n] PING al primer vínculo (cuidador → su paciente; paciente → su
     * primer cuidador). Devuelve el destino usado, o null si no hay ninguno.
     */
    fun medirSeriePing(n: Int, alAvanzar: (Int) -> Unit, alTerminar: (String) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val owner = currentOwnerPeerId
            val destino = dbHelper.obtenerPacientes(owner).firstOrNull()?.peerId
                ?: dbHelper.obtenerCuidadoresVinculados(owner).firstOrNull()?.peerId
            val texto = if (destino == null || !::messagingService.isInitialized) {
                "No hay ningún dispositivo vinculado al que medir."
            } else {
                val ok = messagingService.medirSeriePing(destino, n) { i ->
                    viewModelScope.launch(Dispatchers.Main) { alAvanzar(i) }
                }
                "$ok de $n PING confirmados."
            }
            withContext(Dispatchers.Main) { alTerminar(texto) }
        }
    }

    // ══════════════════════════════════════════════════════════════
    // Cierre y borrado de la cuenta
    // ══════════════════════════════════════════════════════════════

    override fun onCleared() {
        super.onCleared()
        // El nodo NO se detiene al cerrar la pantalla: sigue en marcha mientras la
        // sesión esté abierta (servicio en primer plano), sobre todo en el móvil
        // del paciente, que reenvía las tomas. Solo se detiene al cerrar sesión.
        activeHost = null
    }

    fun shutdown() {
        P2PMessagingService.detenerActivo()
        ServicioSincronizacion.detener(getApplication())
        activeHost = null
        storedPrivateKey = null
        _dashboard.value = DashboardData()
        _pacientes.value = emptyList()
        _cuidadores.value = emptyList()
        _alertasPendientes.value = emptyList()
        _conflictosDosis.value = emptyList()
        _pautasPropias.value = emptyList()
    }

    /**
     * Avisa a todos los vínculos conectados de que la cuenta deja de existir y
     * después [onComplete] borra los datos locales (AuthViewModel.borrarCuentaLocal).
     */
    fun eliminarCuenta(onComplete: () -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val avisados = runCatching { messagingService.avisarBajaDeCuenta() }.getOrDefault(0)
            Log.i(TAG, "Cuenta eliminada; $avisados vínculo(s) avisados.")
            // Se detiene la red antes de borrar la base de datos, para que nada vuelva a abrirla
            withContext(Dispatchers.Main) { shutdown(); onComplete() }
        }
    }

    // ══════════════════════════════════════════════════════════════
    // Escaneo de medicamentos (caché local + API CIMA de la AEMPS)
    // ══════════════════════════════════════════════════════════════

    /**
     * Nombre del medicamento de un código de barras (EAN). Primero la caché
     * local (sin red); si no está, la API pública CIMA; si falla, null y el
     * cuidador lo escribe a mano. Solo se envía el código, nunca datos del paciente.
     */
    suspend fun procesarCodigoEscaneado(codigoBarras: String): String? = withContext(Dispatchers.IO) {
        dbHelper.obtenerNombreMedicamentoLocal(codigoBarras)?.let { return@withContext it }
        try {
            // El Código Nacional (CN) español de 6 cifras va en las posiciones 7-12 de un EAN-13
            val cn = if (codigoBarras.startsWith("847000") && codigoBarras.length == 13)
                codigoBarras.substring(6, 12) else codigoBarras
            val connection = java.net.URL("https://cima.aemps.es/cima/rest/medicamento?cn=$cn")
                .openConnection() as java.net.HttpURLConnection
            connection.connectTimeout = 3000
            connection.readTimeout = 3000
            if (connection.responseCode == 200) {
                val respuesta = connection.inputStream.bufferedReader().use { it.readText() }
                val nombre = """"nombre"\s*:\s*"([^"]+)"""".toRegex().find(respuesta)?.groupValues?.get(1)
                if (nombre != null) {
                    dbHelper.guardarMedicamentoLocal(codigoBarras, nombre)
                    return@withContext nombre
                }
            }
            null
        } catch (e: Exception) {
            Log.e(TAG, "[SCAN] API CIMA no disponible: ${e.message}")
            null
        }
    }

    fun guardarFarmacoManual(codigoBarras: String, nombreManual: String) {
        viewModelScope.launch(Dispatchers.IO) { dbHelper.guardarMedicamentoLocal(codigoBarras, nombreManual.trim()) }
    }
}
