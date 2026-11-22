package com.alberto.medp2p_poc.data.p2p

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.util.Log
import com.alberto.medp2p_poc.data.db.AppDatabaseHelper
import com.alberto.medp2p_poc.data.medidas.RegistroMedidas
import com.alberto.medp2p_poc.data.model.EventoClinico
import com.alberto.medp2p_poc.data.model.NotaClinica
import com.alberto.medp2p_poc.data.model.Pauta
import com.alberto.medp2p_poc.data.model.RegistroToma
import com.alberto.medp2p_poc.data.p2p.protocolo.Autorizacion
import com.alberto.medp2p_poc.data.p2p.protocolo.DatosRegistro
import com.alberto.medp2p_poc.data.p2p.protocolo.DesvincularPayload
import com.alberto.medp2p_poc.data.p2p.protocolo.EventoPayload
import com.alberto.medp2p_poc.data.p2p.protocolo.InventarioPayload
import com.alberto.medp2p_poc.data.p2p.protocolo.MensajePendiente
import com.alberto.medp2p_poc.data.p2p.protocolo.NotaPayload
import com.alberto.medp2p_poc.data.p2p.protocolo.P2PEnvelope
import com.alberto.medp2p_poc.data.p2p.protocolo.P2PReceipt
import com.alberto.medp2p_poc.data.p2p.protocolo.PautaPayload
import com.alberto.medp2p_poc.data.p2p.protocolo.PerfilPacientePayload
import com.alberto.medp2p_poc.data.p2p.protocolo.RespuestaVinculacionPayload
import com.alberto.medp2p_poc.data.p2p.protocolo.PoliticaCola
import com.alberto.medp2p_poc.data.p2p.protocolo.Respuesta
import com.alberto.medp2p_poc.data.p2p.protocolo.ResultadoEnvio
import com.alberto.medp2p_poc.data.p2p.protocolo.Sobres
import com.alberto.medp2p_poc.data.p2p.protocolo.TipoMensaje
import com.alberto.medp2p_poc.data.p2p.protocolo.TomaPayload
import com.alberto.medp2p_poc.data.p2p.protocolo.ValidadorSobres
import com.alberto.medp2p_poc.data.p2p.protocolo.VincularCuidadorPayload
import com.alberto.medp2p_poc.data.p2p.protocolo.Vinculos
import com.alberto.medp2p_poc.data.security.KeyVaultManager
import io.libp2p.core.Host
import io.libp2p.core.P2PChannel
import io.libp2p.core.PeerId
import io.libp2p.core.crypto.PrivKey
import io.libp2p.core.dsl.host
import io.libp2p.core.multiformats.Multiaddr
import io.libp2p.core.multistream.ProtocolBinding
import io.libp2p.core.multistream.ProtocolDescriptor
import io.libp2p.core.mux.StreamMuxerProtocol
import io.libp2p.security.noise.NoiseXXSecureChannel
import io.libp2p.transport.tcp.TcpTransport
import io.netty.buffer.Unpooled
import io.netty.channel.ChannelHandlerContext
import io.netty.channel.ChannelInboundHandlerAdapter
import io.netty.handler.codec.LineBasedFrameDecoder
import io.netty.handler.codec.string.StringDecoder
import io.netty.util.CharsetUtil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

// ══════════════════════════════════════════════════════════════════════
// SERVICIO DE MENSAJERÍA P2P — protocolo /medp2p/registro/1.0.0, sobre v4.
//
// ARQUITECTURA: relay de capa de aplicación (servidor en AWS)
//   1. El móvil abre un stream libp2p (TCP + Noise XX + Yamux) con el relay.
//   2. El relay lee destPeerId del sobre y lo reenvía al destino si está
//      conectado; si no, responde PEER_OFFLINE.
//   3. El destino responde con un acuse FIRMADO que el relay devuelve.
//
// SEGURIDAD EXTREMO A EXTREMO (el relay no es de confianza):
//   - Confidencialidad: el contenido (tipo de mensaje + cuerpo + relleno a
//     múltiplos de 1 KB) va cifrado con X25519 efímero + HKDF + AES-256-GCM
//     hacia la clave de cifrado vigente del destinatario. El relay solo ve
//     emisor, destino, hora y un tamaño redondeado.
//   - Autenticidad: sobres y acuses firmados con Ed25519 (identidad del PeerId);
//     pautas, tomas y eventos llevan además la firma de su AUTOR (RegistroFirmado).
//   - Repeticiones: msgId único + ventana temporal + tabla mensaje_recibido.
//   - Autorización: cada tipo exige un vínculo concreto (protocolo.Autorizacion).
//
// CLAVES DE CIFRADO: épocas renovables a mano; ACTUALIZAR_CLAVE firmado a cada
// par hasta su ACK; retención según PoliticaRetencion; STALE_KEY si llega un
// mensaje cifrado con una clave ya retirada; se borran al desvincular.
//
// OFFLINE-FIRST:
//   - Todo se guarda en local y se encola (cola_envio) antes de enviarse; un
//     bucle en segundo plano reconecta y reintenta (PoliticaCola).
//   - Replicación en estrella: el móvil del paciente reenvía cada registro de
//     un cuidador a los demás y envía todo el historial a un cuidador nuevo.
//   - Append-only: nada se sobrescribe; suspender una pauta o anular una toma
//     es un registro nuevo (evento).
// ══════════════════════════════════════════════════════════════════════

class P2PMessagingService(
    private val context: Context,
    private val dbHelper: AppDatabaseHelper
) {
    companion object {
        const val PROTOCOL_ID = "/medp2p/registro/1.0.0"
        private const val RELAY_ADDRESS =
            "/ip4/13.48.59.216/tcp/4001/p2p/12D3KooWGYM8gTNoodKe3YqBAoxanGLJS44YsA118iD2juHtuXhV"
        private const val CONNECT_TIMEOUT_SECONDS = 15L
        private const val MAX_FRAME_LENGTH = 65536
        private const val TAG = "P2P_MSG_SERVICE"
        // Cada cuánto se comprueba la conexión con el relay y se reintenta la cola
        private const val INTERVALO_MANTENIMIENTO_MS = 30_000L
        // Si no hay contacto con el móvil de un paciente desde hace este tiempo, se le hace PING
        private const val PING_PACIENTE_MS = 5L * 60 * 1000
        // Reconciliación: cada cuánto (además de al reconectar), qué periodo y cuántos identificadores
        private const val RECONCILIAR_MS = 15L * 60 * 1000
        private const val VENTANA_RECONCILIACION_MS = 30L * 24 * 60 * 60 * 1000
        private const val MAX_IDS_INVENTARIO = 800

        private const val ESTADO_PENDIENTE = "PENDIENTE"
        private const val ESTADO_ENTREGADO = "ENTREGADO"
        private const val ESTADO_RECHAZADO = "RECHAZADO"

        // Avisos de desvinculación: al confirmarse (o rechazarse) se borra la clave del par
        private val DESVINCULACIONES = setOf(TipoMensaje.DESVINCULAR_CUIDADOR, TipoMensaje.DESVINCULAR_PACIENTE)

        // Un único nodo por proceso: sobrevive a que se cierre la pantalla (el
        // servicio en primer plano mantiene vivo el proceso) y solo se detiene
        // al cerrar sesión. Así el móvil del paciente sigue reenviando.
        @Volatile private var activo: P2PMessagingService? = null

        /** El nodo en marcha de [ownerPeerId] si lo hay; si no, uno nuevo. */
        fun obtener(context: Context, dbHelper: AppDatabaseHelper, ownerPeerId: String): P2PMessagingService =
            synchronized(this) {
                activo?.takeIf { !it.detenido && it.ownerPeerId == ownerPeerId }
                    ?: P2PMessagingService(context.applicationContext, dbHelper).also { nuevo ->
                        activo?.shutdown()
                        activo = nuevo
                    }
            }

        /** Al cerrar sesión o borrar la cuenta. */
        fun detenerActivo() = synchronized(this) {
            activo?.shutdown()
            activo = null
        }
    }

    @Volatile private var detenido = false

    /** Hay datos nuevos (registros recibidos o entregados): la interfaz recarga. */
    private val _syncEvents = MutableSharedFlow<Long>(replay = 0, extraBufferCapacity = 16)
    val syncEvents: SharedFlow<Long> = _syncEvents

    /** Avisos para el usuario (por ejemplo, un paciente que le ha desvinculado). */
    private val _avisos = MutableSharedFlow<String>(replay = 0, extraBufferCapacity = 8)
    val avisos: SharedFlow<String> = _avisos

    /** true mientras hay conexión con el relay (la actualiza el bucle de mantenimiento). */
    private val _relayConectado = MutableStateFlow(false)
    val relayConectado: StateFlow<Boolean> = _relayConectado.asStateFlow()

    /** PACIENTE: solicitudes de vinculación esperando a que las acepte o rechace. */
    data class SolicitudVinculacion(val cuidadorPeerId: String, val nombre: String)
    private val solicitudesPendientes = java.util.concurrent.ConcurrentHashMap<String, VincularCuidadorPayload>()
    private val _solicitudes = MutableStateFlow<List<SolicitudVinculacion>>(emptyList())
    val solicitudesVinculacion: StateFlow<List<SolicitudVinculacion>> = _solicitudes.asStateFlow()

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val keyVault = KeyVaultManager(context.applicationContext)
    private val relayPeerId = PeerId.fromBase58(RELAY_ADDRESS.substringAfterLast("/"))
    private val relayMultiaddr = Multiaddr(RELAY_ADDRESS)
    private val colaMutex = Mutex()
    private val despertar = Channel<Unit>(Channel.CONFLATED)
    private var ownerPeerId: String = ""
    private var ownPrivKey: PrivKey? = null
    private var host: Host? = null
    private var mantenimientoJob: Job? = null
    private var redCallback: ConnectivityManager.NetworkCallback? = null

    /** Nodo libp2p en marcha (aunque el relay aún no esté alcanzable), o null. */
    val currentHost: Host? get() = host

    /** Vínculos según la base de datos local (lo que consulta Autorizacion). */
    private val vinculos = object : Vinculos {
        override fun esCuidadorVinculado(peerId: String) = dbHelper.esCuidadorVinculado(ownerPeerId, peerId)
        override fun esPacienteVinculado(peerId: String) = dbHelper.esPacienteVinculado(ownerPeerId, peerId)
        override fun tengoClaveDe(peerId: String) = dbHelper.obtenerClavePar(ownerPeerId, peerId) != null
        override fun autorDeToma(tomaId: String) = dbHelper.autorDeToma(tomaId)
    }

    // ══════════════════════════════════════════════════════════════
    // Receptor de mensajes entrantes
    // ══════════════════════════════════════════════════════════════
    private fun buildReceiverBinding(): ProtocolBinding<Unit> = object : ProtocolBinding<Unit> {
        override val protocolDescriptor = ProtocolDescriptor(PROTOCOL_ID)

        override fun initChannel(ch: P2PChannel, selectedProtocol: String): CompletableFuture<Unit> {
            ch.pushHandler(LineBasedFrameDecoder(MAX_FRAME_LENGTH))
            ch.pushHandler(StringDecoder(CharsetUtil.UTF_8))
            ch.pushHandler(object : ChannelInboundHandlerAdapter() {
                override fun channelRead(ctx: ChannelHandlerContext, msg: Any) {
                    val texto = msg as String
                    Log.i(TAG, "[RECEPTOR] Sobre recibido (${texto.length} bytes)")
                    val envelope = try {
                        json.decodeFromString<P2PEnvelope>(texto)
                    } catch (e: Exception) {
                        // Incluye sobres de versiones anteriores: ya no se aceptan
                        Log.w(TAG, "[RECEPTOR] ❌ Sobre con formato inválido: ${e.message}")
                        reply(ctx, Respuesta.REJECTED)
                        return
                    }
                    serviceScope.launch { procesarSobre(ctx, envelope) }
                }

                override fun exceptionCaught(ctx: ChannelHandlerContext, cause: Throwable) {
                    Log.e(TAG, "[RECEPTOR] Error de canal: ${cause.message}")
                    ctx.close()
                }
            })
            return CompletableFuture.completedFuture(Unit)
        }
    }

    // ══════════════════════════════════════════════════════════════
    // Claves de cifrado propias
    // ══════════════════════════════════════════════════════════════

    /** Clave de cifrado vigente de este dispositivo (para el QR de vinculación). */
    fun claveCifradoActual(): KeyVaultManager.EncKey = keyVault.getOrCreateEncryptionKey()

    /** Clave de cifrado vigente firmada con la identidad (para enviarla a los pares). */
    private fun bundlePropio(): EncryptionKeyBundle {
        val identity = checkNotNull(ownPrivKey) { "Servicio P2P no iniciado" }
        val actual = keyVault.getOrCreateEncryptionKey()
        return EncryptionKeyBundle.crear(identity, ownerPeerId, actual.epoch, actual.publicKey, actual.createdAt)
    }

    /**
     * Envía ACTUALIZAR_CLAVE a los pares que aún no conocen la clave vigente y
     * purga las claves privadas antiguas que ya ningún par usa. Los pares
     * desconectados se reintentan en la siguiente vuelta del bucle.
     */
    private suspend fun sincronizarClaves(host: Host) {
        val bundle = bundlePropio()
        for (peer in dbHelper.obtenerParesSinConfirmar(ownerPeerId, bundle.epoch)) {
            if (enviar(host, TipoMensaje.ACTUALIZAR_CLAVE, peer, json.encodeToString(bundle))) {
                dbHelper.marcarEpochConfirmado(ownerPeerId, peer, bundle.epoch)
                Log.i(TAG, "[CLAVES] ${peer.take(12)} confirmó la clave de época ${bundle.epoch}")
            }
        }
        keyVault.purgeEncryptionKeys(dbHelper.minEpochConfirmado(ownerPeerId))
    }

    /**
     * Renueva la clave de cifrado (manual, desde el perfil). Devuelve cuántos
     * pares aún no han confirmado la clave nueva.
     */
    suspend fun rotarClaveCifrado(host: Host): Int = withContext(Dispatchers.IO) {
        val nueva = keyVault.rotateEncryptionKey()
        sincronizarClaves(host)
        dbHelper.obtenerParesSinConfirmar(ownerPeerId, nueva.epoch).size
    }

    // ══════════════════════════════════════════════════════════════
    // Construcción del sobre
    // ══════════════════════════════════════════════════════════════

    /**
     * Empaqueta tipo + cuerpo con relleno, lo cifra para la clave vigente del
     * destinatario y firma el sobre. [recipientKey] solo se pasa al vincular (la
     * clave viene del QR). En los reintentos se conservan [msgId] y [timestamp].
     */
    private fun buildEnvelope(
        tipo: String,
        destPeerId: String,
        cuerpo: String,
        recipientKey: Pair<Int, String>? = null,
        msgId: String = UUID.randomUUID().toString(),
        timestamp: Long = System.currentTimeMillis()
    ): P2PEnvelope {
        val identity = checkNotNull(ownPrivKey) { "Servicio P2P no iniciado" }
        val (epoch, pubB64) = recipientKey
            ?: dbHelper.obtenerClavePar(ownerPeerId, destPeerId)
            ?: error("Sin clave de cifrado de ${destPeerId.take(12)}: hay que volver a vincular")
        val unsigned = P2PEnvelope(
            version      = Sobres.VERSION,
            msgId        = msgId,
            timestamp    = timestamp,
            destPeerId   = destPeerId,
            senderPeerId = ownerPeerId,
            payload      = CryptoUtils.encrypt(
                Sobres.empaquetar(tipo, cuerpo), CryptoUtils.fromB64Url(pubB64), epoch,
                CryptoUtils.buildAad(ownerPeerId, destPeerId)
            ),
            signature    = ""
        )
        return unsigned.copy(signature = CryptoUtils.sign(identity, Sobres.bytesFirmados(unsigned)))
    }

    /** Envío directo (sin cola) para mensajes interactivos. Nunca lanza: cualquier fallo → false. */
    private suspend fun enviar(
        host: Host, tipo: String, destPeerId: String, cuerpo: String,
        recipientKey: Pair<Int, String>? = null
    ): Boolean {
        val envelope = try {
            buildEnvelope(tipo, destPeerId, cuerpo, recipientKey)
        } catch (e: Exception) {
            Log.e(TAG, "[SEND] ❌ No se pudo preparar $tipo: ${e.message}")
            return false
        }
        return enviarSobre(host, envelope, tipo) == Respuesta.ACK
    }

    // ══════════════════════════════════════════════════════════════
    // Recepción: autenticidad → repeticiones → descifrado
    //            → autorización → persistencia → acuse firmado
    // ══════════════════════════════════════════════════════════════
    private suspend fun procesarSobre(ctx: ChannelHandlerContext, env: P2PEnvelope) {
        val emisor = env.senderPeerId
        if (emisor == ownerPeerId) {          // comprobación del propio enlace con el relay
            replyReceipt(ctx, env, Respuesta.REJECTED)
            return
        }
        ValidadorSobres.validar(env, ownerPeerId, System.currentTimeMillis())?.let { motivo ->
            Log.w(TAG, "[RECEPTOR] ❌ Sobre de ${emisor.take(12)} rechazado: $motivo")
            replyReceipt(ctx, env, Respuesta.REJECTED)
            return
        }

        // Idempotente: si ya se procesó, se confirma sin volver a aplicarlo
        if (dbHelper.mensajeYaRecibido(env.msgId)) {
            Log.w(TAG, "[RECEPTOR] Mensaje repetido ${env.msgId.take(8)}: ya aplicado, se ignora")
            replyReceipt(ctx, env, Respuesta.ACK)
            return
        }

        val contenido = try {
            Sobres.desempaquetar(CryptoUtils.decrypt(
                env.payload,
                { epoch -> keyVault.getEncryptionPrivateKey(epoch) },
                CryptoUtils.buildAad(emisor, env.destPeerId)
            ))
        } catch (e: ClaveNoDisponibleException) {
            // Cifrado con una clave mía ya retirada: el emisor lo deja pendiente
            // y lo reenviará cuando reciba la vigente (se la envío ahora)
            Log.w(TAG, "[CLAVES] Sobre de ${emisor.take(12)} cifrado con la época ${e.epoch}, ya retirada")
            replyReceipt(ctx, env, Respuesta.STALE_KEY)
            host?.let { node -> serviceScope.launch { runCatching { sincronizarClaves(node) } } }
            return
        } catch (e: Exception) {
            Log.e(TAG, "[RECEPTOR] No se pudo descifrar el sobre de ${emisor.take(12)}: ${e.message}")
            null
        }

        val tipo = contenido?.tipo ?: "?"
        // Marcar el mensaje como recibido, aplicarlo y encolar sus reenvíos es UNA
        // sola transacción, y el acuse se envía después de confirmarla. Si la app
        // se cierra a mitad no queda nada a medias: no se envía acuse, el emisor
        // reintenta y el mensaje se aplica entero (incluido el reenvío a los demás).
        // Si se rechaza, la transacción se deshace y el msgId queda libre.
        var repetido = false
        val motivo: String? = if (contenido == null) "contenido ilegible" else try {
            dbHelper.transaccion(confirmar = { it == null }) {
                if (!dbHelper.registrarMensajeRecibido(env.msgId, emisor, System.currentTimeMillis())) {
                    repetido = true            // llegó otra copia a la vez y ya se aplicó
                    null
                } else when (tipo) {
                    in TipoMensaje.REGISTROS        -> recibirRegistro(emisor, tipo, contenido.cuerpo)
                    TipoMensaje.VINCULAR_CUIDADOR    -> recibirVinculacion(emisor, contenido.cuerpo)
                    TipoMensaje.DESVINCULAR_CUIDADOR -> recibirBajaDeCuidador(emisor, contenido.cuerpo)
                    TipoMensaje.DESVINCULAR_PACIENTE -> recibirBajaDePaciente(emisor, contenido.cuerpo)
                    TipoMensaje.NOTA_CLINICA         -> recibirNota(emisor, contenido.cuerpo)
                    TipoMensaje.ACTUALIZAR_CLAVE     -> recibirClave(emisor, contenido.cuerpo)
                    TipoMensaje.PING                 -> recibirPing(emisor)
                    TipoMensaje.PERFIL_PACIENTE      -> recibirPerfil(emisor, contenido.cuerpo)
                    TipoMensaje.RESPUESTA_VINCULACION -> recibirRespuestaVinculacion(emisor, contenido.cuerpo)
                    TipoMensaje.INVENTARIO           -> recibirInventario(emisor, contenido.cuerpo)
                    else -> "tipo de mensaje desconocido"
                }
            }
        } catch (e: Exception) {
            "error procesando el contenido: ${e.message}"
        }

        if (motivo == null) {
            if (!repetido) {
                Log.i(TAG, "[RECEPTOR] ✅ $tipo de ${emisor.take(12)} aplicado")
                dbHelper.actualizarUltimoContacto(ownerPeerId, emisor, System.currentTimeMillis())
                _syncEvents.emit(System.currentTimeMillis())
                vaciarColaAhora()              // los reenvíos ya están confirmados en la cola
            }
            replyReceipt(ctx, env, Respuesta.ACK)
        } else {
            Log.w(TAG, "[AUTORIZACION] ❌ $tipo de ${emisor.take(12)} denegado: $motivo")
            replyReceipt(ctx, env, Respuesta.REJECTED)
        }
    }

    // ── Cada función devuelve el motivo del rechazo, o null si se aplicó ──

    /** Pautas, tomas y eventos firmados por su autor (directos o reenviados por el paciente). */
    private fun recibirRegistro(emisor: String, tipo: String, cuerpo: String): String? {
        val reg = json.decodeFromString<RegistroFirmado>(cuerpo)
        val datos = when (tipo) {
            TipoMensaje.NUEVA_PAUTA -> json.decodeFromString<PautaPayload>(reg.contenido)
                .let { DatosRegistro(it.pacientePeerId, it.autorPeerId) }
            TipoMensaje.REGISTRO_TOMA -> json.decodeFromString<TomaPayload>(reg.contenido)
                .let { DatosRegistro(it.pacientePeerId, it.autorPeerId) }
            else -> json.decodeFromString<EventoPayload>(reg.contenido).let {
                if (it.tipo != tipo) return "el tipo del evento no coincide con el del mensaje"
                DatosRegistro(it.pacientePeerId, it.autorPeerId, it.tipo, it.objetivoId)
            }
        }
        Autorizacion.registroClinico(ownerPeerId, emisor, tipo, reg, datos, vinculos)?.let { return it }

        // Si ya lo tenía (llega otra vez por la reconciliación) no se vuelve a reenviar
        val nuevo = !dbHelper.existeRegistro(idDeRegistro(tipo, reg.contenido))
        guardarRegistro(reg)
        if (!nuevo) return null
        if (vinculos.esCuidadorVinculado(emisor)) {
            replicarAOtrosCuidadores(reg, excluir = emisor)       // soy el paciente
        } else {
            medirReplicacion(reg)                                 // soy otro cuidador
        }
        return null
    }

    private fun idDeRegistro(tipo: String, contenido: String): String = when (tipo) {
        TipoMensaje.NUEVA_PAUTA   -> json.decodeFromString<PautaPayload>(contenido).id
        TipoMensaje.REGISTRO_TOMA -> json.decodeFromString<TomaPayload>(contenido).id
        else                      -> json.decodeFromString<EventoPayload>(contenido).id
    }

    // ══════════════════════════════════════════════════════════════
    // Reconciliación al reconectar
    //
    // La cola garantiza que lo que se envía acaba llegando, pero un mensaje
    // rechazado (p. ej. por un reloj desajustado), caducado o perdido por un
    // fallo no se recuperaría nunca. Por eso, al reconectar y cada
    // RECONCILIAR_MS, cada cuidador envía al paciente los identificadores de
    // lo que tiene (INVENTARIO). El paciente le envía lo que le falta y le
    // devuelve su propio inventario, con el que el cuidador reenvía lo suyo
    // que el paciente no tenga. Lo que ya se tiene se ignora (INSERT OR IGNORE).
    // ══════════════════════════════════════════════════════════════

    private var ultimaReconciliacion = 0L

    /** CUIDADOR: envía su inventario a cada paciente (al reconectar o si toca). */
    private suspend fun reconciliar(node: Host, forzar: Boolean) {
        val ahora = System.currentTimeMillis()
        if (!forzar && ahora - ultimaReconciliacion < RECONCILIAR_MS) return
        ultimaReconciliacion = ahora
        dbHelper.obtenerPacientes(ownerPeerId).filter { !it.pendiente }.forEach { p ->
            val ok = enviar(node, TipoMensaje.INVENTARIO, p.peerId, inventario(p.peerId, ahora - VENTANA_RECONCILIACION_MS))
            Log.i(TAG, "[RECONCILIAR] Inventario a ${p.fullName}: ${if (ok) "enviado" else "no entregado"}")
        }
    }

    /** Identificadores de los registros de [pacientePeerId] desde [desde] (con un máximo por tamaño). */
    private fun inventario(pacientePeerId: String, desde: Long): String {
        val ids = dbHelper.obtenerRegistrosConId(pacientePeerId, desde, TipoMensaje.NUEVA_PAUTA, TipoMensaje.REGISTRO_TOMA)
            .map { it.first }
        return json.encodeToString(InventarioPayload(pacientePeerId, desde, ids.takeLast(MAX_IDS_INVENTARIO)))
    }

    private fun recibirInventario(emisor: String, cuerpo: String): String? {
        val inv = json.decodeFromString<InventarioPayload>(cuerpo)
        Autorizacion.inventario(ownerPeerId, emisor, inv, vinculos)?.let { return it }
        val soyPaciente = vinculos.esCuidadorVinculado(emisor)
        val tiene = inv.ids.toHashSet()
        val yaEnCola = dbHelper.contenidosPendientesA(ownerPeerId, emisor)
        // El paciente envía todo lo que le falte al cuidador; el cuidador, solo lo que él firmó
        val faltan = dbHelper.obtenerRegistrosConId(inv.pacientePeerId, inv.desde, TipoMensaje.NUEVA_PAUTA, TipoMensaje.REGISTRO_TOMA)
            .filter { (id, r) -> id !in tiene && (soyPaciente || r.autorPeerId == ownerPeerId) && yaEnCola.none { it.contains(id) } }
        faltan.forEach { (_, r) ->
            encolar(emisor, r.tipo, json.encodeToString(RegistroFirmado(r.tipo, r.autorPeerId, r.contenido, r.firma)))
        }
        // El paciente devuelve su inventario para que el cuidador le reenvíe lo suyo que le falte
        if (soyPaciente) encolar(emisor, TipoMensaje.INVENTARIO, inventario(ownerPeerId, inv.desde))
        Log.i(TAG, "[RECONCILIAR] ${faltan.size} registro(s) que faltaban a ${emisor.take(12)} encolados")
        return null
    }

    /** Guarda la pauta, la toma o el evento (append-only) junto con la firma de su autor. */
    private fun guardarRegistro(reg: RegistroFirmado) {
        when (reg.tipo) {
            TipoMensaje.NUEVA_PAUTA -> {
                val p = json.decodeFromString<PautaPayload>(reg.contenido)
                dbHelper.insertarPauta(Pauta(p.id, p.pacientePeerId, p.autorPeerId, p.medicacion, p.dosis,
                    p.intervaloHoras, p.fechaInicio, p.fechaFin), reg.contenido, reg.firma)
            }
            TipoMensaje.REGISTRO_TOMA -> {
                val t = json.decodeFromString<TomaPayload>(reg.contenido)
                dbHelper.insertarToma(RegistroToma(t.id, t.pautaId, t.pacientePeerId, t.autorPeerId,
                    t.timestamp, t.temperatura, t.sintomas, t.notas, t.dosisProgramada), reg.contenido, reg.firma)
            }
            else -> {
                val e = json.decodeFromString<EventoPayload>(reg.contenido)
                dbHelper.insertarEvento(EventoClinico(e.id, e.tipo, e.objetivoId, e.pacientePeerId,
                    e.autorPeerId, e.timestamp, e.motivo), reg.contenido, reg.firma)
            }
        }
    }

    /** Tiempo desde que otro cuidador creó la toma o el evento hasta que llega aquí. */
    private fun medirReplicacion(reg: RegistroFirmado) {
        val creado = runCatching {
            when (reg.tipo) {
                TipoMensaje.REGISTRO_TOMA -> json.decodeFromString<TomaPayload>(reg.contenido).timestamp
                TipoMensaje.NUEVA_PAUTA -> null   // la pauta no lleva hora de creación
                else -> json.decodeFromString<EventoPayload>(reg.contenido).timestamp
            }
        }.getOrNull() ?: return
        RegistroMedidas.registrar(context, RegistroMedidas.REPLICACION, reg.tipo, System.currentTimeMillis() - creado)
    }

    /** PACIENTE: reenvía un registro recibido de un cuidador a todos los demás. */
    private fun replicarAOtrosCuidadores(reg: RegistroFirmado, excluir: String) {
        val destinos = dbHelper.obtenerCuidadoresVinculados(ownerPeerId).map { it.peerId }.filter { it != excluir }
        destinos.forEach { encolar(it, reg.tipo, json.encodeToString(reg)) }
        if (destinos.isNotEmpty()) Log.i(TAG, "[SYNC] ${reg.tipo} encolado para ${destinos.size} cuidador(es)")
    }

    /**
     * PACIENTE: un cuidador pide vincularse con el código del QR. Si el código y
     * su clave son válidos, la solicitud queda pendiente hasta que el paciente
     * la acepte en su móvil (consentimiento explícito): no se vincula solo.
     */
    private fun recibirVinculacion(emisor: String, cuerpo: String): String? {
        val p = json.decodeFromString<VincularCuidadorPayload>(cuerpo)
        Autorizacion.vincularCuidador(emisor, p) {
            dbHelper.consumirCodigoVinculacion(ownerPeerId, p.codigoVinculacion, System.currentTimeMillis())
        }?.let { return it }
        solicitudesPendientes[emisor] = p
        publicarSolicitudes()
        Log.i(TAG, "[VINCULAR] Solicitud de ${p.cuidadorNombre}: pendiente de que el paciente la acepte")
        return null
    }

    private fun publicarSolicitudes() {
        _solicitudes.value = solicitudesPendientes.values.map { SolicitudVinculacion(it.cuidadorPeerId, it.cuidadorNombre) }
    }

    /**
     * PACIENTE: acepta o rechaza en su móvil la solicitud de [cuidadorPeerId].
     * Al aceptar, en una sola transacción se guarda el cuidador y su clave y se
     * encolan la respuesta, el historial firmado y las alergias. Al rechazar se
     * le avisa directamente (no hay vínculo, así que no se guarda su clave).
     */
    suspend fun responderVinculacion(cuidadorPeerId: String, aceptar: Boolean) = withContext(Dispatchers.IO) {
        val p = solicitudesPendientes.remove(cuidadorPeerId) ?: return@withContext
        publicarSolicitudes()
        val respuesta = json.encodeToString(RespuestaVinculacionPayload(ownerPeerId, aceptar))
        if (aceptar) {
            dbHelper.transaccion { aplicarVinculacion(cuidadorPeerId, p, respuesta) }
            _syncEvents.emit(System.currentTimeMillis())
            vaciarColaAhora()
        } else {
            val node = host ?: return@withContext
            enviar(node, TipoMensaje.RESPUESTA_VINCULACION, cuidadorPeerId, respuesta,
                recipientKey = p.claveCifrado.epoch to p.claveCifrado.publicKey)
        }
    }

    private fun aplicarVinculacion(emisor: String, p: VincularCuidadorPayload, respuesta: String) {
        // Si había un aviso de desvinculación de este cuidador aún sin entregar, ya no procede
        dbHelper.cancelarMensajesPendientes(ownerPeerId, emisor, TipoMensaje.DESVINCULAR_PACIENTE)
        dbHelper.guardarCuidadorVinculado(ownerPeerId, emisor, p.cuidadorNombre)
        dbHelper.borrarClavePar(ownerPeerId, emisor)   // empieza de cero aunque hubiera una clave anterior
        dbHelper.guardarClavePar(ownerPeerId, emisor, p.claveCifrado.epoch, p.claveCifrado.publicKey)
        // El cuidador conoce mi clave de la época que vio en el QR; si la he
        // renovado desde entonces, sincronizarClaves() le enviará la nueva
        dbHelper.marcarEpochConfirmado(ownerPeerId, emisor, p.epocaPacienteVista)
        Log.i(TAG, "[RECEPTOR] Cuidador vinculado: ${p.cuidadorNombre}")

        // Primero la respuesta (el cuidador deja de tenerlo como pendiente), luego el historial
        encolar(emisor, TipoMensaje.RESPUESTA_VINCULACION, respuesta)
        val historial = dbHelper.obtenerRegistrosFirmadosDePaciente(ownerPeerId, TipoMensaje.NUEVA_PAUTA, TipoMensaje.REGISTRO_TOMA)
        historial.forEach { r ->
            encolar(emisor, r.tipo, json.encodeToString(RegistroFirmado(r.tipo, r.autorPeerId, r.contenido, r.firma)))
        }
        if (historial.isNotEmpty()) Log.i(TAG, "[SYNC] ${historial.size} registros encolados para el nuevo cuidador")
        // Y sus alergias, que mantiene el propio paciente (si no ha puesto ninguna,
        // se respetan las que el cuidador anotó al vincular)
        if (dbHelper.obtenerPerfil(ownerPeerId)?.alergias.orEmpty().isNotBlank())
            encolar(emisor, TipoMensaje.PERFIL_PACIENTE, perfilPropio())
    }

    /** CUIDADOR: el paciente ha aceptado o rechazado en su móvil la vinculación pedida. */
    private fun recibirRespuestaVinculacion(emisor: String, cuerpo: String): String? {
        val r = json.decodeFromString<RespuestaVinculacionPayload>(cuerpo)
        Autorizacion.respuestaVinculacion(emisor, r, vinculos)?.let { return it }
        val nombre = dbHelper.obtenerPacientePorPeerId(emisor, ownerPeerId)?.fullName ?: "El paciente"
        if (r.aceptada) {
            dbHelper.marcarPacienteAceptado(ownerPeerId, emisor)
            _avisos.tryEmit("$nombre ha aceptado la vinculación.")
        } else {
            dbHelper.eliminarPacientePorPeerId(emisor, ownerPeerId)
            dbHelper.cancelarPendientesA(ownerPeerId, emisor)
            _avisos.tryEmit("$nombre ha rechazado la vinculación.")
        }
        return null
    }

    /** PACIENTE: un cuidador se da de baja. Se borra del directorio y se revoca su clave. */
    private fun recibirBajaDeCuidador(emisor: String, cuerpo: String): String? {
        Autorizacion.desvincularCuidador(emisor, json.decodeFromString<DesvincularPayload>(cuerpo), vinculos)
            ?.let { return it }
        val nombre = dbHelper.obtenerCuidadoresVinculados(ownerPeerId).firstOrNull { it.peerId == emisor }?.nombre
        dbHelper.eliminarCuidadorVinculado(ownerPeerId, emisor)
        _avisos.tryEmit("${nombre ?: "Un cuidador"} ha dejado de estar vinculado contigo.")
        return null
    }

    /** CUIDADOR: el paciente le ha desvinculado. Se borra del directorio y se revoca su clave. */
    private fun recibirBajaDePaciente(emisor: String, cuerpo: String): String? {
        Autorizacion.desvincularPaciente(emisor, json.decodeFromString<DesvincularPayload>(cuerpo), vinculos)
            ?.let { return it }
        val nombre = dbHelper.obtenerPacientePorPeerId(emisor, ownerPeerId)?.fullName
        dbHelper.eliminarPacientePorPeerId(emisor, ownerPeerId)
        dbHelper.cancelarPendientesA(ownerPeerId, emisor)
        _avisos.tryEmit("${nombre ?: "Un paciente"} te ha desvinculado: ya no recibirás sus datos.")
        return null
    }

    /** Nota libre entre un cuidador y su paciente (en cualquier sentido). */
    private fun recibirNota(emisor: String, cuerpo: String): String? {
        Autorizacion.entreVinculados(emisor, vinculos)?.let { return it }
        val n = json.decodeFromString<NotaPayload>(cuerpo)
        // La nota es del paciente que la envía o, si la escribe un cuidador, la mía como paciente
        val pacienteEsperado = if (vinculos.esPacienteVinculado(emisor)) emisor else ownerPeerId
        if (n.pacientePeerId != pacienteEsperado) return "la nota es de otro paciente"
        // Las notas se agrupan por el dispositivo con el que se conversa: el emisor
        dbHelper.guardarNota(NotaClinica(n.id, emisor, n.texto, n.timestamp, esMia = false,
            autorNombre = n.autorNombre), ownerPeerId)
        return null
    }

    /** Renovación de la clave de cifrado de un par: solo se aplica si es de una época posterior. */
    private fun recibirClave(emisor: String, cuerpo: String): String? {
        val clave = json.decodeFromString<EncryptionKeyBundle>(cuerpo)
        Autorizacion.actualizarClave(emisor, clave, vinculos)?.let { return it }
        // Una época igual o anterior no se aplica, pero se confirma (ACK) para que el emisor deje de enviarla
        if (dbHelper.guardarClavePar(ownerPeerId, emisor, clave.epoch, clave.publicKey))
            Log.i(TAG, "[CLAVES] Clave de ${emisor.take(12)} renovada → época ${clave.epoch}")
        return null
    }

    /** CUIDADOR: el paciente ha publicado sus alergias; sustituyen a las que hubiera. */
    private fun recibirPerfil(emisor: String, cuerpo: String): String? {
        val p = json.decodeFromString<PerfilPacientePayload>(cuerpo)
        Autorizacion.perfilPaciente(emisor, p, vinculos)?.let { return it }
        dbHelper.actualizarAlergiasDePaciente(ownerPeerId, emisor, p.alergias)
        Log.i(TAG, "[SYNC] Alergias de ${emisor.take(12)} actualizadas")
        return null
    }

    /** Comprobación de contacto; al confirmarse se envía lo que haya pendiente (procesarSobre). */
    private fun recibirPing(emisor: String): String? =
        Autorizacion.entreVinculados(emisor, vinculos)

    // ══════════════════════════════════════════════════════════════
    // Acuses de recibo firmados
    // ══════════════════════════════════════════════════════════════

    private fun reply(ctx: ChannelHandlerContext, response: String) {
        if (ctx.channel().isActive) ctx.writeAndFlush(Unpooled.copiedBuffer("$response\n", CharsetUtil.UTF_8))
    }

    private fun replyReceipt(ctx: ChannelHandlerContext, env: P2PEnvelope, status: String) {
        val key = ownPrivKey ?: return reply(ctx, status)
        val receipt = P2PReceipt(
            version = Sobres.VERSION, status = status, msgId = env.msgId, receiverPeerId = ownerPeerId,
            signature = CryptoUtils.sign(key, Sobres.bytesAcuse(Sobres.VERSION, status, env.msgId, ownerPeerId, env.senderPeerId))
        )
        reply(ctx, json.encodeToString(receipt))
    }

    /** Solo cuenta un acuse firmado por el destinatario esperado para ESTE msgId (o PEER_OFFLINE del relay). */
    private fun interpretarRespuesta(raw: String, envelope: P2PEnvelope): String {
        if (raw == Respuesta.PEER_OFFLINE) return raw
        val receipt = runCatching { json.decodeFromString<P2PReceipt>(raw) }.getOrElse {
            Log.w(TAG, "[SEND] Respuesta sin firmar descartada: ${raw.take(40)}")
            return Respuesta.ERROR
        }
        if (!ValidadorSobres.acuseValido(receipt, envelope)) {
            Log.e(TAG, "[SEND] ❌ Acuse con firma inválida o de otro mensaje: posible manipulación del relay")
            return Respuesta.ERROR
        }
        return receipt.status
    }

    // ══════════════════════════════════════════════════════════════
    // Arranque del nodo y mantenimiento en segundo plano
    // ══════════════════════════════════════════════════════════════

    private fun buildNode(privKey: PrivKey): Host = host {
        identity { factory = { privKey } }
        transports { add(::TcpTransport) }
        secureChannels { add(::NoiseXXSecureChannel) }
        muxers { add(StreamMuxerProtocol.getYamux()) }
        network { listen("/ip4/0.0.0.0/tcp/0") }
        protocols { add(buildReceiverBinding()) }
    }

    /**
     * Arranca el nodo y conecta con el relay. Si el relay no es alcanzable
     * lanza excepción (la interfaz muestra "sin conexión"), pero el nodo queda
     * en marcha y el bucle de mantenimiento seguirá intentando reconectar.
     */
    suspend fun start(privKey: PrivKey, ownerPeerId: String): Host = withContext(Dispatchers.IO) {
        // Ya en marcha (se volvió a abrir la pantalla con el nodo vivo): no se reinicia
        val enMarcha = host
        if (enMarcha != null && this@P2PMessagingService.ownerPeerId == ownerPeerId && _relayConectado.value)
            return@withContext enMarcha
        this@P2PMessagingService.ownerPeerId = ownerPeerId
        this@P2PMessagingService.ownPrivKey = privKey
        dbHelper.purgarMensajesRecibidos(System.currentTimeMillis() - ValidadorSobres.MAX_ANTIGUEDAD_MS)
        keyVault.getOrCreateEncryptionKey()   // primera clave de cifrado (la renovación es manual)

        // Reinicio (botón "reintentar"): parar el nodo y el bucle anteriores
        mantenimientoJob?.cancel()
        host?.let { anterior -> runCatching { anterior.stop() } }

        val node = buildNode(privKey)
        node.start().get(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        host = node
        Log.i(TAG, "[START] Nodo arrancado. PeerId=${node.peerId}")
        escucharRed()
        mantenimientoJob = serviceScope.launch { bucleMantenimiento(node) }

        conectarRelay(node)
        Log.i(TAG, "[START] ✅ Conectado al relay.")
        node
    }

    private fun conectarRelay(node: Host) {
        node.network.connect(relayPeerId, relayMultiaddr).get(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        _relayConectado.value = true
    }

    private fun conectadoAlRelay(node: Host): Boolean =
        node.network.connections.any { it.secureSession().remoteId == relayPeerId }

    /** Cierra las conexiones con el relay (p. ej. si siguen "abiertas" pero ya no funcionan). */
    private fun cerrarConexionesRelay(node: Host) {
        node.network.connections.filter { it.secureSession().remoteId == relayPeerId }
            .forEach { c -> runCatching { c.close().get(3, TimeUnit.SECONDS) } }
    }

    /**
     * Comprueba que el relay de verdad entrega mensajes a este móvil: se envía a
     * sí mismo un sobre vacío. El receptor (este mismo móvil) lo rechaza por
     * «remitente igual al receptor» con un acuse firmado; si ese acuse vuelve,
     * el camino de ida y vuelta funciona. Si el relay responde PEER_OFFLINE o no
     * hay respuesta, la conexión está muerta aunque parezca abierta.
     */
    private suspend fun relayResponde(node: Host): Boolean {
        val propia = runCatching { keyVault.getOrCreateEncryptionKey() }.getOrNull() ?: return false
        val env = runCatching {
            buildEnvelope(TipoMensaje.PING, ownerPeerId, "{}", recipientKey = propia.epoch to propia.publicKey)
        }.getOrNull() ?: return false
        val r = enviarSobre(node, env, "COMPROBACION", silencioso = true)
        return r == Respuesta.REJECTED || r == Respuesta.ACK
    }

    /**
     * Al perder la red se marca enseguida «sin conexión» y se cierran las
     * conexiones con el relay; al volver la red se adelanta la siguiente vuelta del bucle.
     */
    private fun escucharRed() {
        if (redCallback != null) return
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { despertar.trySend(Unit) }
            override fun onLost(network: Network) {
                _relayConectado.value = false
                host?.let { node -> serviceScope.launch { cerrarConexionesRelay(node) } }
                despertar.trySend(Unit)
            }
        }
        runCatching { cm.registerDefaultNetworkCallback(cb); redCallback = cb }
    }

    /**
     * Cada INTERVALO_MANTENIMIENTO_MS (o antes, si vuelve la red): reconecta con
     * el relay, distribuye la clave de cifrado vigente, reintenta la cola y
     * comprueba el contacto con los pacientes. Al reconectar mide cuánto tarda
     * en vaciarse la cola (medida vaciado_cola).
     */
    private suspend fun bucleMantenimiento(node: Host) {
        var inicioVaciado: Long? = null
        var pendientesAlReconectar = 0
        while (true) {
            val estaba = _relayConectado.value
            var conectado = conectadoAlRelay(node) || runCatching { conectarRelay(node) }.isSuccess
            // Una conexión que parece abierta puede estar muerta (salida del modo
            // avión, cambio de wifi a datos…): se comprueba de verdad y, si no
            // responde, se cierra y se vuelve a abrir
            if (conectado && !relayResponde(node)) {
                Log.w(TAG, "[RED] El relay no responde por la conexión actual: se reconecta")
                cerrarConexionesRelay(node)
                conectado = runCatching { conectarRelay(node) }.isSuccess && relayResponde(node)
            }
            if (estaba != conectado) Log.i(TAG, "[RED] Relay ${if (conectado) "alcanzable" else "no alcanzable"}")
            _relayConectado.value = conectado

            if (conectado) {
                if (!estaba) {
                    pendientesAlReconectar = dbHelper.contarMensajesPendientes(ownerPeerId)
                    inicioVaciado = if (pendientesAlReconectar > 0) System.currentTimeMillis() else null
                }
                runCatching { sincronizarClaves(node) }
                    .onFailure { Log.e(TAG, "[CLAVES] Error sincronizando: ${it.message}") }
                vaciarCola(node)
                inicioVaciado?.let { inicio ->
                    if (dbHelper.contarMensajesPendientes(ownerPeerId) == 0) {
                        RegistroMedidas.registrar(context, RegistroMedidas.VACIADO_COLA,
                            "$pendientesAlReconectar mensajes", System.currentTimeMillis() - inicio)
                        inicioVaciado = null
                    }
                }
                comprobarPacientes(node)
                runCatching { reconciliar(node, forzar = !estaba) }
                    .onFailure { Log.e(TAG, "[RECONCILIAR] Error: ${it.message}") }
            }
            withTimeoutOrNull(INTERVALO_MANTENIMIENTO_MS) { despertar.receive() }
        }
    }

    /** CUIDADOR: PING a los pacientes que llevan más de PING_PACIENTE_MS sin contacto. */
    private suspend fun comprobarPacientes(node: Host) {
        val ahora = System.currentTimeMillis()
        dbHelper.obtenerPacientes(ownerPeerId)
            .filter { ahora - (it.lastSyncAt ?: 0L) > PING_PACIENTE_MS }
            .forEach { enviar(node, TipoMensaje.PING, it.peerId, "{}") }
    }

    /**
     * Comprueba ahora si el móvil del paciente está accesible (al abrir el
     * diálogo de registrar una toma). Si responde, se actualiza su "última
     * sincronización" y el paciente envía enseguida lo que tuviera pendiente.
     */
    suspend fun comprobarContacto(peerId: String): Boolean = withContext(Dispatchers.IO) {
        val node = host ?: return@withContext false
        val ok = enviar(node, TipoMensaje.PING, peerId, "{}")
        if (ok) _syncEvents.emit(System.currentTimeMillis())
        ok
    }

    /**
     * Mediciones (apartado 6.4): envía [n] PING seguidos a [peerId] y registra el
     * tiempo de ida y vuelta de cada uno como medida "serie_ping", separada del
     * tráfico normal. Devuelve cuántos se confirmaron.
     */
    suspend fun medirSeriePing(peerId: String, n: Int, alAvanzar: (Int) -> Unit): Int = withContext(Dispatchers.IO) {
        val node = host ?: return@withContext 0
        var confirmados = 0
        for (i in 1..n) {
            val env = runCatching { buildEnvelope(TipoMensaje.PING, peerId, "{}") }.getOrNull() ?: break
            if (enviarSobre(node, env, TipoMensaje.PING, medida = RegistroMedidas.SERIE_PING) == Respuesta.ACK) confirmados++
            alAvanzar(i)
        }
        if (confirmados > 0) _syncEvents.emit(System.currentTimeMillis())
        confirmados
    }

    // ══════════════════════════════════════════════════════════════
    // Cola de envío (cola_envio)
    // ══════════════════════════════════════════════════════════════

    private fun encolar(destPeerId: String, tipo: String, cuerpo: String) =
        dbHelper.encolarMensaje(ownerPeerId, UUID.randomUUID().toString(), destPeerId, tipo, cuerpo)

    /** Intenta vaciar la cola ya, sin esperar a la siguiente vuelta del bucle. */
    private fun vaciarColaAhora() {
        val node = host ?: return
        serviceScope.launch { if (_relayConectado.value) vaciarCola(node) }
    }

    private suspend fun vaciarCola(node: Host) = colaMutex.withLock {
        val ahora = System.currentTimeMillis()
        val caducados = dbHelper.expirarMensajesPendientes(
            ownerPeerId, ahora - ValidadorSobres.MAX_ANTIGUEDAD_MS + PoliticaCola.MARGEN_CADUCIDAD_MS)
        if (caducados > 0) Log.w(TAG, "[COLA] $caducados mensaje(s) caducados sin entregar")

        val pendientes = dbHelper.obtenerMensajesPendientes(ownerPeerId)
            .map { MensajePendiente(it.msgId, it.destPeerId, it.tipoMensaje, it.contenido, it.creadoEn) }
        if (pendientes.isEmpty()) return@withLock

        val entregados = PoliticaCola.vaciar(
            pendientes,
            enviar = { m ->
                try {
                    enviarSobre(node, buildEnvelope(m.tipo, m.destPeerId, m.contenido,
                        msgId = m.msgId, timestamp = m.creadoEn), m.tipo)
                } catch (e: Exception) {
                    Log.e(TAG, "[COLA] No se puede preparar ${m.tipo}: ${e.message}")
                    Respuesta.SIN_CLAVE
                }
            },
            anotar = { m, resultado, respuesta ->
                when (resultado) {
                    ResultadoEnvio.ENTREGADO -> dbHelper.actualizarEstadoMensaje(m.msgId, ESTADO_ENTREGADO)
                    ResultadoEnvio.RECHAZADO -> {
                        dbHelper.actualizarEstadoMensaje(m.msgId, ESTADO_RECHAZADO)
                        Log.e(TAG, "[COLA] ❌ ${m.tipo} a ${m.destPeerId.take(12)} descartado ($respuesta)")
                    }
                    ResultadoEnvio.PENDIENTE -> dbHelper.actualizarEstadoMensaje(m.msgId, ESTADO_PENDIENTE)
                }
                // Aviso de desvinculación entregado (o el otro ya no me tenía): fin de la relación
                if (resultado != ResultadoEnvio.PENDIENTE && m.tipo in DESVINCULACIONES)
                    dbHelper.borrarClavePar(ownerPeerId, m.destPeerId)
            }
        )
        if (entregados > 0) {
            Log.i(TAG, "[COLA] ✅ $entregados mensaje(s) entregados")
            _syncEvents.emit(System.currentTimeMillis())
        }
    }

    // ══════════════════════════════════════════════════════════════
    // API para la capa de presentación
    // ══════════════════════════════════════════════════════════════

    private fun firmar(tipo: String, contenido: String): RegistroFirmado {
        val identity = checkNotNull(ownPrivKey) { "Servicio P2P no iniciado" }
        return RegistroFirmado.crear(identity, tipo, ownerPeerId, contenido)
    }

    /** CUIDADOR: pauta nueva. Se firma, se guarda en local y se encola para el paciente. */
    fun registrarPauta(p: Pauta) {
        val contenido = json.encodeToString(PautaPayload(p.id, p.pacientePeerId, p.autorPeerId, p.medicacion,
            p.dosis, p.intervaloHoras, p.fechaInicio, p.fechaFin))
        val reg = firmar(TipoMensaje.NUEVA_PAUTA, contenido)
        dbHelper.transaccion {                 // guardar y encolar: todo o nada
            dbHelper.insertarPauta(p, contenido, reg.firma)
            encolar(p.pacientePeerId, reg.tipo, json.encodeToString(reg))
        }
        vaciarColaAhora()
    }

    /** CUIDADOR: toma administrada. Se firma, se guarda en local y se encola para el paciente. */
    fun registrarToma(t: RegistroToma, autorNombre: String) {
        val contenido = json.encodeToString(TomaPayload(t.id, t.pautaId, t.pacientePeerId, t.autorPeerId,
            t.timestamp, t.temperatura, t.sintomas, t.notas, autorNombre, t.dosisProgramada))
        val reg = firmar(TipoMensaje.REGISTRO_TOMA, contenido)
        dbHelper.transaccion {
            dbHelper.insertarToma(t, contenido, reg.firma)
            encolar(t.pacientePeerId, reg.tipo, json.encodeToString(reg))
        }
        vaciarColaAhora()
    }

    /** CUIDADOR: suspende una pauta o anula una toma propia. Es un registro nuevo (append-only). */
    fun registrarEvento(e: EventoClinico, autorNombre: String) {
        val contenido = json.encodeToString(EventoPayload(e.id, e.tipo, e.objetivoId, e.pacientePeerId,
            e.autorPeerId, e.timestamp, e.motivo, autorNombre))
        val reg = firmar(e.tipo, contenido)
        dbHelper.transaccion {
            dbHelper.insertarEvento(e, contenido, reg.firma)
            encolar(e.pacientePeerId, reg.tipo, json.encodeToString(reg))
        }
        vaciarColaAhora()
    }

    /**
     * Nota libre para un dispositivo vinculado. Se guarda agrupada por [destPeerId]
     * (con quién se conversa); [pacientePeerId] es el paciente al que se refiere.
     */
    fun enviarNota(destPeerId: String, pacientePeerId: String, texto: String, autorNombre: String): NotaClinica {
        val nota = NotaClinica(pacientePeerId = destPeerId, texto = texto, esMia = true, autorNombre = autorNombre)
        dbHelper.guardarNota(nota, ownerPeerId)
        encolar(destPeerId, TipoMensaje.NOTA_CLINICA,
            json.encodeToString(NotaPayload(nota.id, pacientePeerId, texto, nota.timestamp, autorNombre)))
        vaciarColaAhora()
        return nota
    }

    /**
     * CUIDADOR → PACIENTE. Interactivo (no se encola): ambos deben estar
     * conectados. Se cifra con la clave del paciente leída del QR. Si el
     * paciente lo acepta (ACK firmado) se guarda su clave y se da por hecho
     * que conoce la mía. Devuelve true si la vinculación fue aceptada.
     */
    suspend fun vincularPaciente(
        host: Host, pacientePeerId: String, miNombre: String,
        codigo: String, epocaPaciente: Int, clavePaciente: String
    ): Boolean = withContext(Dispatchers.IO) {
        val miClave = runCatching { bundlePropio() }.getOrElse {
            Log.e(TAG, "[VINCULAR] Servicio no iniciado: ${it.message}")
            return@withContext false
        }
        val payload = VincularCuidadorPayload(ownerPeerId, miNombre, codigo, miClave, epocaPaciente)
        val aceptado = enviar(host, TipoMensaje.VINCULAR_CUIDADOR, pacientePeerId, json.encodeToString(payload),
            recipientKey = epocaPaciente to clavePaciente)
        if (aceptado) {
            // Si había un aviso de baja de este paciente aún sin entregar, ya no procede
            dbHelper.cancelarMensajesPendientes(ownerPeerId, pacientePeerId, TipoMensaje.DESVINCULAR_CUIDADOR)
            dbHelper.guardarClavePar(ownerPeerId, pacientePeerId, epocaPaciente, clavePaciente)
            dbHelper.marcarEpochConfirmado(ownerPeerId, pacientePeerId, miClave.epoch)
        }
        aceptado
    }

    private fun perfilPropio(): String = json.encodeToString(PerfilPacientePayload(ownerPeerId,
        dbHelper.obtenerPerfil(ownerPeerId)?.alergias.orEmpty(), System.currentTimeMillis()))

    /**
     * PACIENTE: guarda sus alergias y las envía a todos sus cuidadores (por la
     * cola: a los que no estén conectados les llega al volver).
     */
    fun actualizarAlergiasPropias(alergias: String) {
        dbHelper.transaccion {
            dbHelper.actualizarAlergiasPropias(ownerPeerId, alergias)
            val perfil = perfilPropio()
            dbHelper.obtenerCuidadoresVinculados(ownerPeerId).forEach {
                encolar(it.peerId, TipoMensaje.PERFIL_PACIENTE, perfil)
            }
        }
        vaciarColaAhora()
    }

    /**
     * CUIDADOR → PACIENTE: el cuidador se da de baja. Se encola: si el paciente
     * no está conectado, le llega al volver. La clave del paciente se conserva
     * hasta entonces (hace falta para cifrar el aviso) y se borra al confirmarse.
     */
    fun darseDeBajaDePaciente(pacientePeerId: String) {
        encolar(pacientePeerId, TipoMensaje.DESVINCULAR_CUIDADOR, json.encodeToString(DesvincularPayload(ownerPeerId)))
        vaciarColaAhora()
    }

    /**
     * PACIENTE → CUIDADOR: el paciente retira a un cuidador. Desde ya deja de
     * aceptar sus mensajes (se quita de cuidador_vinculado) y deja de enviarle
     * datos; el aviso se encola y la clave se borra cuando se confirma.
     */
    fun desvincularCuidador(cuidadorPeerId: String) {
        dbHelper.transaccion {
            dbHelper.eliminarCuidadorVinculado(ownerPeerId, cuidadorPeerId, revocarClave = false)
            dbHelper.cancelarPendientesA(ownerPeerId, cuidadorPeerId)
            encolar(cuidadorPeerId, TipoMensaje.DESVINCULAR_PACIENTE, json.encodeToString(DesvincularPayload(ownerPeerId)))
        }
        vaciarColaAhora()
    }

    /**
     * Al borrar la cuenta: avisa ahora (sin cola, porque la base de datos se
     * va a borrar) a todos los vínculos. Devuelve cuántos lo confirmaron.
     */
    suspend fun avisarBajaDeCuenta(): Int = withContext(Dispatchers.IO) {
        val node = host ?: return@withContext 0
        val baja = json.encodeToString(DesvincularPayload(ownerPeerId))
        val aPacientes = dbHelper.obtenerPacientes(ownerPeerId).count {
            enviar(node, TipoMensaje.DESVINCULAR_CUIDADOR, it.peerId, baja)
        }
        val aCuidadores = dbHelper.obtenerCuidadoresVinculados(ownerPeerId).count {
            enviar(node, TipoMensaje.DESVINCULAR_PACIENTE, it.peerId, baja)
        }
        aPacientes + aCuidadores
    }

    /**
     * Envía un sobre por el relay y devuelve la respuesta (Respuesta.*). Si el
     * destinatario lo confirma, mide el tiempo de ida y vuelta (ida_y_vuelta).
     */
    private suspend fun enviarSobre(
        host: Host, envelope: P2PEnvelope, tipo: String, silencioso: Boolean = false,
        medida: String = RegistroMedidas.IDA_Y_VUELTA
    ): String = withContext(Dispatchers.IO) {
        try {
            val stream = host.newStream<Unit>(listOf(PROTOCOL_ID), relayPeerId, relayMultiaddr)
                .stream.get(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)

            val ackFuture = CompletableFuture<String>()
            stream.pushHandler(LineBasedFrameDecoder(MAX_FRAME_LENGTH))
            stream.pushHandler(StringDecoder(CharsetUtil.UTF_8))
            stream.pushHandler(object : ChannelInboundHandlerAdapter() {
                override fun channelRead(ctx: ChannelHandlerContext, msg: Any) {
                    ackFuture.complete((msg as String).trim())
                }
                override fun exceptionCaught(ctx: ChannelHandlerContext, cause: Throwable) {
                    ackFuture.completeExceptionally(cause)
                    ctx.close()
                }
            })

            val inicio = System.nanoTime()
            stream.writeAndFlush(Unpooled.copiedBuffer("${json.encodeToString(envelope)}\n", CharsetUtil.UTF_8))
            val raw = ackFuture.get(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            val ms = (System.nanoTime() - inicio) / 1_000_000
            runCatching { stream.close() }
            val estado = interpretarRespuesta(raw, envelope)
            if (silencioso) return@withContext estado
            when (estado) {
                Respuesta.ACK -> {
                    // Acuse firmado del destino: si es un paciente, cuenta como sincronización
                    dbHelper.actualizarUltimoContacto(ownerPeerId, envelope.destPeerId, System.currentTimeMillis())
                    RegistroMedidas.registrar(context, medida, tipo, ms)
                    Log.i(TAG, "[SEND] ✅ $tipo entregado en $ms ms (${envelope.msgId.take(8)})")
                }
                Respuesta.STALE_KEY    -> Log.w(TAG, "[SEND] El destino renovó su clave: $tipo queda pendiente")
                Respuesta.PEER_OFFLINE -> Log.w(TAG, "[SEND] ⚠️ Destino desconectado: $tipo queda pendiente")
                Respuesta.REJECTED     -> Log.e(TAG, "[SEND] ❌ El receptor rechazó $tipo")
                else                   -> Log.w(TAG, "[SEND] Respuesta no verificable: $tipo queda pendiente")
            }
            estado
        } catch (e: Exception) {
            if (!silencioso) Log.e(TAG, "[SEND] ❌ Error enviando $tipo: ${e.cause?.message ?: e.message}")
            Respuesta.ERROR
        }
    }

    fun shutdown() {
        detenido = true
        mantenimientoJob?.cancel()
        redCallback?.let { cb ->
            runCatching {
                (context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).unregisterNetworkCallback(cb)
            }
        }
        redCallback = null
        host?.let { runCatching { it.stop() } }
        serviceScope.cancel()
        host = null
        _relayConectado.value = false
        Log.i(TAG, "[SHUTDOWN] Servicio detenido.")
    }
}
