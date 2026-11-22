package com.alberto.medp2p_poc.data.db

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.util.Log
import com.alberto.medp2p_poc.data.model.AlertaDosis
import com.alberto.medp2p_poc.data.model.ConflictoDosis
import com.alberto.medp2p_poc.data.model.DosisProgramada
import com.alberto.medp2p_poc.data.model.EventoClinico
import com.alberto.medp2p_poc.data.model.NotaClinica
import com.alberto.medp2p_poc.data.model.Patient
import com.alberto.medp2p_poc.data.model.Pauta
import com.alberto.medp2p_poc.data.model.RegistroToma
import com.alberto.medp2p_poc.data.model.TipoEvento
import com.alberto.medp2p_poc.data.security.CajaFuerte
import net.sqlcipher.database.SQLiteDatabase
import net.sqlcipher.database.SQLiteOpenHelper

// ════════════════════════════════════════════════════════════════════
// Base de datos local de cada dispositivo (SQLCipher, AES-256).
//
// Su clave son 32 bytes aleatorios guardados en CajaFuerte, que solo se
// pueden leer tras el login (contraseña + Android Keystore). Hay una única
// instancia en toda la app (get), para poder cerrarla al borrar la cuenta.
//
// Tablas:
//   perfil               usuario de este dispositivo (nombre, rol, foto, alergias)
//   paciente_vinculado   [cuidador] sus pacientes y la última sincronización
//   cuidador_vinculado   [paciente] sus cuidadores: decide quién está autorizado
//   pauta                tratamientos, con la firma de quien los creó
//   toma                 dosis administradas, con su dosis prevista y la firma de su autor
//   evento_clinico       suspensiones de pautas y anulaciones de tomas (append-only)
//   nota_clinica         notas libres entre dispositivos vinculados
//   medicamento          caché local código de barras → nombre comercial
//   clave_par            clave pública de cifrado X25519 de cada dispositivo vinculado
//   codigo_vinculacion   códigos de un solo uso de los QR del paciente
//   mensaje_recibido     identificadores ya procesados (repeticiones)
//   cola_envio           mensajes pendientes de enviar (offline-first)
// ════════════════════════════════════════════════════════════════════

class AppDatabaseHelper private constructor(private val context: Context) :
    SQLiteOpenHelper(context, DATABASE_NAME, null, DATABASE_VERSION) {

    companion object {
        const val DATABASE_NAME = "medp2p.db"
        const val DATABASE_VERSION = 14   // 14: paciente_vinculado.pendiente (vinculación por confirmar)
        /** Hasta cuánto tiempo atrás se muestran las dosis que nadie registró. */
        const val VENTANA_OMITIDAS_MS = 24L * 60 * 60 * 1000
        private const val TAG = "P2P_DB"

        @Volatile private var instancia: AppDatabaseHelper? = null

        fun get(context: Context): AppDatabaseHelper =
            instancia ?: synchronized(this) {
                instancia ?: AppDatabaseHelper(context.applicationContext).also { instancia = it }
            }

        /** Cierra y elimina la base de datos (al borrar la cuenta o cambiar de perfil). */
        fun borrar(context: Context) = synchronized(this) {
            instancia?.close()
            context.applicationContext.deleteDatabase(DATABASE_NAME)
        }
    }

    init {
        SQLiteDatabase.loadLibs(context)
    }

    // Se lee en cada apertura: tras borrar la cuenta y crear otra, la clave cambia.
    private val clave: String get() = CajaFuerte.claveBaseDatos(context)
    private fun db(): SQLiteDatabase = getWritableDatabase(clave)

    data class CuidadorVinculado(val peerId: String, val nombre: String, val vinculadoEn: Long)
    data class PerfilLocal(val nombre: String, val fotoUri: String, val alergias: String, val ultimoAcceso: Long)

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE perfil (
                peerId TEXT PRIMARY KEY,
                nombre TEXT NOT NULL,
                rol TEXT NOT NULL,
                fotoUri TEXT NOT NULL DEFAULT '',
                alergias TEXT NOT NULL DEFAULT '',
                creadoEn INTEGER NOT NULL,
                ultimoAcceso INTEGER NOT NULL DEFAULT 0
            )""")
        db.execSQL("""
            CREATE TABLE paciente_vinculado (
                id TEXT PRIMARY KEY,
                ownerPeerId TEXT NOT NULL,
                peerId TEXT NOT NULL,
                nombre TEXT NOT NULL,
                alergias TEXT NOT NULL DEFAULT '',
                notas TEXT NOT NULL DEFAULT '',
                vinculadoEn INTEGER NOT NULL,
                ultimaSincronizacion INTEGER,
                favorito INTEGER NOT NULL DEFAULT 0,
                colorAvatar INTEGER NOT NULL DEFAULT 0,
                fotoUri TEXT NOT NULL DEFAULT '',
                pendiente INTEGER NOT NULL DEFAULT 0,
                UNIQUE (ownerPeerId, peerId)
            )""")
        db.execSQL("""
            CREATE TABLE cuidador_vinculado (
                ownerPeerId TEXT NOT NULL,
                peerId TEXT NOT NULL,
                nombre TEXT NOT NULL,
                vinculadoEn INTEGER NOT NULL,
                PRIMARY KEY (ownerPeerId, peerId)
            )""")
        db.execSQL("""
            CREATE TABLE pauta (
                id TEXT PRIMARY KEY,
                pacientePeerId TEXT NOT NULL,
                autorPeerId TEXT NOT NULL,
                medicacion TEXT NOT NULL,
                dosis TEXT NOT NULL,
                intervaloHoras INTEGER NOT NULL,
                fechaInicio INTEGER NOT NULL,
                fechaFin INTEGER NOT NULL,
                contenidoFirmado TEXT NOT NULL,
                firma TEXT NOT NULL
            )""")
        db.execSQL("CREATE INDEX idx_pauta_paciente ON pauta(pacientePeerId)")
        db.execSQL("""
            CREATE TABLE toma (
                id TEXT PRIMARY KEY,
                pautaId TEXT NOT NULL REFERENCES pauta(id),
                pacientePeerId TEXT NOT NULL,
                autorPeerId TEXT NOT NULL,
                timestamp INTEGER NOT NULL,
                dosisProgramada INTEGER NOT NULL,
                temperatura REAL,
                sintomas TEXT,
                notas TEXT,
                contenidoFirmado TEXT NOT NULL,
                firma TEXT NOT NULL
            )""")
        db.execSQL("CREATE INDEX idx_toma_dosis ON toma(pautaId, dosisProgramada)")
        db.execSQL("CREATE INDEX idx_toma_paciente ON toma(pacientePeerId)")
        db.execSQL("""
            CREATE TABLE evento_clinico (
                id TEXT PRIMARY KEY,
                tipo TEXT NOT NULL,
                objetivoId TEXT NOT NULL,
                pacientePeerId TEXT NOT NULL,
                autorPeerId TEXT NOT NULL,
                timestamp INTEGER NOT NULL,
                motivo TEXT NOT NULL DEFAULT '',
                contenidoFirmado TEXT NOT NULL,
                firma TEXT NOT NULL
            )""")
        db.execSQL("CREATE INDEX idx_evento_objetivo ON evento_clinico(objetivoId, tipo)")
        db.execSQL("""
            CREATE TABLE nota_clinica (
                id TEXT PRIMARY KEY,
                ownerPeerId TEXT NOT NULL,
                pacientePeerId TEXT NOT NULL,
                texto TEXT NOT NULL,
                timestamp INTEGER NOT NULL,
                esMia INTEGER NOT NULL,
                autorNombre TEXT NOT NULL
            )""")
        db.execSQL("""
            CREATE TABLE medicamento (
                codigoBarras TEXT PRIMARY KEY,
                nombre TEXT NOT NULL
            )""")
        db.execSQL("""
            CREATE TABLE clave_par (
                ownerPeerId TEXT NOT NULL,
                peerId TEXT NOT NULL,
                epoch INTEGER NOT NULL,
                encPublicKey TEXT NOT NULL,
                miEpochConfirmado INTEGER NOT NULL DEFAULT 0,
                PRIMARY KEY (ownerPeerId, peerId)
            )""")
        db.execSQL("""
            CREATE TABLE codigo_vinculacion (
                token TEXT PRIMARY KEY,
                ownerPeerId TEXT NOT NULL,
                expiresAt INTEGER NOT NULL
            )""")
        db.execSQL("""
            CREATE TABLE mensaje_recibido (
                msgId TEXT PRIMARY KEY,
                senderPeerId TEXT NOT NULL,
                receivedAt INTEGER NOT NULL
            )""")
        db.execSQL("CREATE INDEX idx_mensaje_recibido_fecha ON mensaje_recibido(receivedAt)")
        db.execSQL("""
            CREATE TABLE cola_envio (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                ownerPeerId TEXT NOT NULL,
                msgId TEXT NOT NULL UNIQUE,
                destPeerId TEXT NOT NULL,
                tipoMensaje TEXT NOT NULL,
                contenido TEXT NOT NULL,
                estado TEXT NOT NULL,
                intentos INTEGER NOT NULL DEFAULT 0,
                creadoEn INTEGER NOT NULL,
                modificadoEn INTEGER NOT NULL
            )""")
        db.execSQL("CREATE INDEX idx_cola_pendientes ON cola_envio(ownerPeerId, estado)")
        Log.i(TAG, "Base de datos creada (v$DATABASE_VERSION).")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        Log.i(TAG, "Upgrade $oldVersion -> $newVersion")
        // 14: el paciente tiene que aceptar la vinculación en su móvil
        if (oldVersion < 14)
            db.execSQL("ALTER TABLE paciente_vinculado ADD COLUMN pendiente INTEGER NOT NULL DEFAULT 0")
    }

    // ── Utilidades ──────────────────────────────────────────────────

    private inline fun <T> consulta(sql: String, args: Array<String>, fila: (Cursor) -> T): List<T> {
        val c = db().rawQuery(sql, args)
        return try { buildList { while (c.moveToNext()) add(fila(c)) } } finally { c.close() }
    }

    private fun existe(sql: String, args: Array<String>): Boolean {
        val c = db().rawQuery(sql, args)
        return try { c.moveToFirst() } finally { c.close() }
    }

    private fun Cursor.textoONull(i: Int): String? = if (isNull(i)) null else getString(i)

    // ══ PERFIL ════════════════════════════════════════════════════

    fun insertarPerfil(peerId: String, nombre: String, rol: String) {
        val ahora = System.currentTimeMillis()
        db().execSQL(
            "INSERT OR REPLACE INTO perfil (peerId, nombre, rol, creadoEn, ultimoAcceso) VALUES (?, ?, ?, ?, ?)",
            arrayOf(peerId, nombre, rol, ahora, ahora))
    }

    fun obtenerPerfil(peerId: String): PerfilLocal? =
        consulta("SELECT nombre, fotoUri, alergias, ultimoAcceso FROM perfil WHERE peerId = ?", arrayOf(peerId)) {
            PerfilLocal(it.getString(0), it.getString(1), it.getString(2), it.getLong(3))
        }.firstOrNull()

    fun actualizarPerfil(peerId: String, nombre: String, fotoUri: String) =
        db().execSQL("UPDATE perfil SET nombre = ?, fotoUri = ? WHERE peerId = ?", arrayOf(nombre, fotoUri, peerId))

    fun actualizarAlergiasPropias(peerId: String, alergias: String) =
        db().execSQL("UPDATE perfil SET alergias = ? WHERE peerId = ?", arrayOf(alergias, peerId))

    fun actualizarUltimoAcceso(peerId: String) =
        db().execSQL("UPDATE perfil SET ultimoAcceso = ? WHERE peerId = ?", arrayOf(System.currentTimeMillis(), peerId))

    // ══ PACIENTES DEL CUIDADOR (paciente_vinculado) ═══════════════

    fun insertarPaciente(p: Patient, ownerPeerId: String) {
        db().execSQL(
            """INSERT OR REPLACE INTO paciente_vinculado
               (id, ownerPeerId, peerId, nombre, alergias, notas, vinculadoEn, ultimaSincronizacion, favorito, colorAvatar, fotoUri, pendiente)
               VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
            arrayOf(p.id, ownerPeerId, p.peerId, p.fullName, p.allergies, p.notes, p.linkedAt,
                p.lastSyncAt, if (p.isFavorite) 1 else 0, p.avatarColorIndex, p.photoUri, if (p.pendiente) 1 else 0))
    }

    private fun filaPaciente(c: Cursor) = Patient(
        id = c.getString(0), fullName = c.getString(1), peerId = c.getString(2),
        allergies = c.getString(3), notes = c.getString(4), linkedAt = c.getLong(5),
        lastSyncAt = if (c.isNull(6)) null else c.getLong(6), isFavorite = c.getInt(7) == 1,
        avatarColorIndex = c.getInt(8), photoUri = c.getString(9), pendiente = c.getInt(10) == 1)

    private val columnasPaciente =
        "id, nombre, peerId, alergias, notas, vinculadoEn, ultimaSincronizacion, favorito, colorAvatar, fotoUri, pendiente"

    /** CUIDADOR: el paciente ha aceptado la vinculación en su móvil. */
    fun marcarPacienteAceptado(ownerPeerId: String, pacientePeerId: String) = db().execSQL(
        "UPDATE paciente_vinculado SET pendiente = 0 WHERE ownerPeerId = ? AND peerId = ?",
        arrayOf(ownerPeerId, pacientePeerId))

    fun obtenerPacientes(ownerPeerId: String): List<Patient> = consulta(
        "SELECT $columnasPaciente FROM paciente_vinculado WHERE ownerPeerId = ? ORDER BY favorito DESC, nombre ASC",
        arrayOf(ownerPeerId), ::filaPaciente)

    fun obtenerPacientePorPeerId(peerId: String, ownerPeerId: String): Patient? = consulta(
        "SELECT $columnasPaciente FROM paciente_vinculado WHERE peerId = ? AND ownerPeerId = ?",
        arrayOf(peerId, ownerPeerId), ::filaPaciente).firstOrNull()

    /**
     * Borra un paciente del directorio. Con [revocarClave] borra también la clave
     * de cifrado de esa relación; al desvincular se conserva hasta que el paciente
     * confirma el aviso, porque hace falta para cifrarlo.
     */
    /**
     * CUIDADOR: deja de atender a un paciente. Se borra del directorio y también
     * todo su historial de este móvil (pautas, tomas, eventos y notas): el
     * cuidador ya no debe conservar datos de salud de ese paciente (RGPD). El
     * historial del paciente se conserva en su propio dispositivo.
     */
    fun eliminarPaciente(id: String, revocarClave: Boolean = true) = transaccion {
        val p = consulta("SELECT peerId, ownerPeerId FROM paciente_vinculado WHERE id = ?", arrayOf(id)) {
            it.getString(0) to it.getString(1) }.firstOrNull()
        if (revocarClave) db().execSQL(
            """DELETE FROM clave_par WHERE EXISTS (SELECT 1 FROM paciente_vinculado p
               WHERE p.id = ? AND p.ownerPeerId = clave_par.ownerPeerId AND p.peerId = clave_par.peerId)""",
            arrayOf(id))
        db().execSQL("DELETE FROM paciente_vinculado WHERE id = ?", arrayOf(id))
        if (p != null) borrarHistorialDePaciente(p.second, p.first)
    }

    /** El paciente se dio de baja: se borra del directorio, su historial y su clave. */
    fun eliminarPacientePorPeerId(peerId: String, ownerPeerId: String) = transaccion {
        db().execSQL("DELETE FROM paciente_vinculado WHERE peerId = ? AND ownerPeerId = ?", arrayOf(peerId, ownerPeerId))
        borrarClavePar(ownerPeerId, peerId)
        borrarHistorialDePaciente(ownerPeerId, peerId)
    }

    private fun borrarHistorialDePaciente(ownerPeerId: String, pacientePeerId: String) {
        if (pacientePeerId == ownerPeerId) return          // nunca el historial propio del paciente
        val a = arrayOf(pacientePeerId)
        db().execSQL("DELETE FROM evento_clinico WHERE pacientePeerId = ?", a)
        db().execSQL("DELETE FROM toma WHERE pacientePeerId = ?", a)
        db().execSQL("DELETE FROM pauta WHERE pacientePeerId = ?", a)
        db().execSQL("DELETE FROM nota_clinica WHERE ownerPeerId = ? AND pacientePeerId = ?", arrayOf(ownerPeerId, pacientePeerId))
    }

    fun alternarFavorito(id: String) = db().execSQL(
        "UPDATE paciente_vinculado SET favorito = CASE WHEN favorito = 1 THEN 0 ELSE 1 END WHERE id = ?", arrayOf(id))

    /** CUIDADOR: alergias que el propio paciente ha publicado (PERFIL_PACIENTE). */
    fun actualizarAlergiasDePaciente(ownerPeerId: String, pacientePeerId: String, alergias: String) = db().execSQL(
        "UPDATE paciente_vinculado SET alergias = ? WHERE ownerPeerId = ? AND peerId = ?",
        arrayOf(alergias, ownerPeerId, pacientePeerId))

    /** Último contacto confirmado (mensaje o acuse firmado) con el dispositivo de un paciente. */
    fun actualizarUltimoContacto(ownerPeerId: String, peerId: String, timestamp: Long) = db().execSQL(
        "UPDATE paciente_vinculado SET ultimaSincronizacion = ? WHERE ownerPeerId = ? AND peerId = ?",
        arrayOf(timestamp, ownerPeerId, peerId))

    // ══ CUIDADORES DEL PACIENTE (cuidador_vinculado) ══════════════

    fun guardarCuidadorVinculado(ownerPeerId: String, peerId: String, nombre: String) = db().execSQL(
        "INSERT OR REPLACE INTO cuidador_vinculado (ownerPeerId, peerId, nombre, vinculadoEn) VALUES (?, ?, ?, ?)",
        arrayOf(ownerPeerId, peerId, nombre, System.currentTimeMillis()))

    fun obtenerCuidadoresVinculados(ownerPeerId: String): List<CuidadorVinculado> = consulta(
        "SELECT peerId, nombre, vinculadoEn FROM cuidador_vinculado WHERE ownerPeerId = ? ORDER BY vinculadoEn DESC",
        arrayOf(ownerPeerId)) { CuidadorVinculado(it.getString(0), it.getString(1), it.getLong(2)) }

    /** Quita un cuidador del directorio; con [revocarClave] borra también su clave de cifrado. */
    fun eliminarCuidadorVinculado(ownerPeerId: String, peerId: String, revocarClave: Boolean = true) {
        db().execSQL("DELETE FROM cuidador_vinculado WHERE ownerPeerId = ? AND peerId = ?", arrayOf(ownerPeerId, peerId))
        if (revocarClave) borrarClavePar(ownerPeerId, peerId)
    }

    // ══ AUTORIZACIÓN Y REPETICIONES ═══════════════════════════════

    fun esCuidadorVinculado(ownerPeerId: String, peerId: String): Boolean =
        existe("SELECT 1 FROM cuidador_vinculado WHERE ownerPeerId = ? AND peerId = ?", arrayOf(ownerPeerId, peerId))

    fun esPacienteVinculado(ownerPeerId: String, peerId: String): Boolean =
        existe("SELECT 1 FROM paciente_vinculado WHERE ownerPeerId = ? AND peerId = ?", arrayOf(ownerPeerId, peerId))

    /** Registra el msgId de forma atómica; devuelve false si ya existía (repetición). */
    /**
     * Ejecuta [bloque] como una única transacción: o se aplica todo o nada.
     * Solo se confirma si [confirmar] acepta el resultado; si no, o si salta
     * una excepción, se deshace. El bloque no debe suspender (la transacción
     * está ligada al hilo).
     */
    fun <T> transaccion(confirmar: (T) -> Boolean = { true }, bloque: () -> T): T {
        val d = db()
        d.beginTransaction()
        try {
            val resultado = bloque()
            if (confirmar(resultado)) d.setTransactionSuccessful()
            return resultado
        } finally {
            d.endTransaction()
        }
    }

    fun mensajeYaRecibido(msgId: String): Boolean =
        db().rawQuery("SELECT 1 FROM mensaje_recibido WHERE msgId = ?", arrayOf(msgId)).use { it.moveToFirst() }

    fun registrarMensajeRecibido(msgId: String, senderPeerId: String, receivedAt: Long): Boolean {
        val values = ContentValues().apply {
            put("msgId", msgId); put("senderPeerId", senderPeerId); put("receivedAt", receivedAt)
        }
        return db().insertWithOnConflict("mensaje_recibido", null, values, SQLiteDatabase.CONFLICT_IGNORE) != -1L
    }

    fun olvidarMensajeRecibido(msgId: String) =
        db().execSQL("DELETE FROM mensaje_recibido WHERE msgId = ?", arrayOf(msgId))

    fun purgarMensajesRecibidos(anterioresA: Long) =
        db().execSQL("DELETE FROM mensaje_recibido WHERE receivedAt < ?", arrayOf(anterioresA))

    // ══ CLAVES DE CIFRADO DE LOS PARES (clave_par) ════════════════

    fun obtenerClavePar(ownerPeerId: String, peerId: String): Pair<Int, String>? = consulta(
        "SELECT epoch, encPublicKey FROM clave_par WHERE ownerPeerId = ? AND peerId = ?",
        arrayOf(ownerPeerId, peerId)) { it.getInt(0) to it.getString(1) }.firstOrNull()

    /** Guarda la clave de un par solo si su época es MAYOR que la conocida (no se vuelve a una antigua). */
    fun guardarClavePar(ownerPeerId: String, peerId: String, epoch: Int, encPublicKey: String): Boolean {
        val actual = obtenerClavePar(ownerPeerId, peerId)
        if (actual != null && actual.first >= epoch) return false
        db().execSQL(
            """INSERT INTO clave_par (ownerPeerId, peerId, epoch, encPublicKey) VALUES (?, ?, ?, ?)
               ON CONFLICT(ownerPeerId, peerId) DO UPDATE SET epoch = excluded.epoch, encPublicKey = excluded.encPublicKey""",
            arrayOf(ownerPeerId, peerId, epoch, encPublicKey))
        return true
    }

    fun marcarEpochConfirmado(ownerPeerId: String, peerId: String, epoch: Int) = db().execSQL(
        "UPDATE clave_par SET miEpochConfirmado = MAX(miEpochConfirmado, ?) WHERE ownerPeerId = ? AND peerId = ?",
        arrayOf(epoch, ownerPeerId, peerId))

    fun obtenerParesSinConfirmar(ownerPeerId: String, epoch: Int): List<String> = consulta(
        "SELECT peerId FROM clave_par WHERE ownerPeerId = ? AND miEpochConfirmado < ?",
        arrayOf(ownerPeerId, epoch.toString())) { it.getString(0) }

    fun minEpochConfirmado(ownerPeerId: String): Int? {
        val c = db().rawQuery("SELECT MIN(miEpochConfirmado) FROM clave_par WHERE ownerPeerId = ?", arrayOf(ownerPeerId))
        return try { if (c.moveToFirst() && !c.isNull(0)) c.getInt(0) else null } finally { c.close() }
    }

    fun borrarClavePar(ownerPeerId: String, peerId: String) =
        db().execSQL("DELETE FROM clave_par WHERE ownerPeerId = ? AND peerId = ?", arrayOf(ownerPeerId, peerId))

    // ══ CÓDIGOS DE VINCULACIÓN ════════════════════════════════════

    fun guardarCodigoVinculacion(ownerPeerId: String, token: String, expiresAt: Long) {
        db().execSQL("DELETE FROM codigo_vinculacion WHERE expiresAt < ?", arrayOf(System.currentTimeMillis()))
        db().execSQL("INSERT INTO codigo_vinculacion (token, ownerPeerId, expiresAt) VALUES (?, ?, ?)",
            arrayOf(token, ownerPeerId, expiresAt))
    }

    /** Consume el código con un único DELETE: solo afecta si existe, es de este usuario y no ha caducado. */
    fun consumirCodigoVinculacion(ownerPeerId: String, token: String, ahora: Long): Boolean =
        db().delete("codigo_vinculacion", "token = ? AND ownerPeerId = ? AND expiresAt >= ?",
            arrayOf(token, ownerPeerId, ahora.toString())) == 1

    // ══ COLA DE ENVÍO (cola_envio) ════════════════════════════════

    data class MensajeCola(val msgId: String, val destPeerId: String, val tipoMensaje: String,
                           val contenido: String, val creadoEn: Long)

    fun encolarMensaje(ownerPeerId: String, msgId: String, destPeerId: String, tipoMensaje: String, contenido: String) {
        val ahora = System.currentTimeMillis()
        db().execSQL(
            """INSERT INTO cola_envio (ownerPeerId, msgId, destPeerId, tipoMensaje, contenido, estado, creadoEn, modificadoEn)
               VALUES (?, ?, ?, ?, ?, 'PENDIENTE', ?, ?)""",
            arrayOf(ownerPeerId, msgId, destPeerId, tipoMensaje, contenido, ahora, ahora))
    }

    fun obtenerMensajesPendientes(ownerPeerId: String): List<MensajeCola> = consulta(
        """SELECT msgId, destPeerId, tipoMensaje, contenido, creadoEn FROM cola_envio
           WHERE ownerPeerId = ? AND estado = 'PENDIENTE' ORDER BY creadoEn, id""",
        arrayOf(ownerPeerId)) { MensajeCola(it.getString(0), it.getString(1), it.getString(2), it.getString(3), it.getLong(4)) }

    fun contarMensajesPendientes(ownerPeerId: String): Int {
        val c = db().rawQuery("SELECT COUNT(*) FROM cola_envio WHERE ownerPeerId = ? AND estado = 'PENDIENTE'", arrayOf(ownerPeerId))
        return try { if (c.moveToFirst()) c.getInt(0) else 0 } finally { c.close() }
    }

    /** Cambia el estado (ENTREGADO, RECHAZADO…) o, con el mismo estado, cuenta un reintento. */
    fun actualizarEstadoMensaje(msgId: String, estado: String) = db().execSQL(
        "UPDATE cola_envio SET estado = ?, intentos = intentos + 1, modificadoEn = ? WHERE msgId = ?",
        arrayOf(estado, System.currentTimeMillis(), msgId))

    fun expirarMensajesPendientes(ownerPeerId: String, creadosAntesDe: Long): Int {
        val v = ContentValues().apply { put("estado", "CADUCADO"); put("modificadoEn", System.currentTimeMillis()) }
        return db().update("cola_envio", v, "ownerPeerId = ? AND estado = 'PENDIENTE' AND creadoEn < ?",
            arrayOf(ownerPeerId, creadosAntesDe.toString()))
    }

    /** Anula los mensajes de un tipo aún pendientes para un destinatario. */
    fun cancelarMensajesPendientes(ownerPeerId: String, destPeerId: String, tipoMensaje: String) = db().execSQL(
        """UPDATE cola_envio SET estado = 'CANCELADO', modificadoEn = ?
           WHERE ownerPeerId = ? AND destPeerId = ? AND tipoMensaje = ? AND estado = 'PENDIENTE'""",
        arrayOf(System.currentTimeMillis(), ownerPeerId, destPeerId, tipoMensaje))

    /** Anula todo lo pendiente para un destinatario que ya no está vinculado. */
    fun cancelarPendientesA(ownerPeerId: String, destPeerId: String) = db().execSQL(
        """UPDATE cola_envio SET estado = 'CANCELADO', modificadoEn = ?
           WHERE ownerPeerId = ? AND destPeerId = ? AND estado = 'PENDIENTE'""",
        arrayOf(System.currentTimeMillis(), ownerPeerId, destPeerId))

    // ══ PAUTAS, TOMAS Y EVENTOS (firmados por su autor) ═══════════

    /** Append-only: un registro ya guardado (mismo id) nunca se sobrescribe. */
    fun insertarPauta(p: Pauta, contenidoFirmado: String, firma: String) = db().execSQL(
        """INSERT OR IGNORE INTO pauta (id, pacientePeerId, autorPeerId, medicacion, dosis, intervaloHoras,
           fechaInicio, fechaFin, contenidoFirmado, firma) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
        arrayOf(p.id, p.pacientePeerId, p.autorPeerId, p.medicacion, p.dosis, p.intervaloHoras,
            p.fechaInicio, p.fechaFin, contenidoFirmado, firma))

    fun insertarToma(t: RegistroToma, contenidoFirmado: String, firma: String) = db().execSQL(
        """INSERT OR IGNORE INTO toma (id, pautaId, pacientePeerId, autorPeerId, timestamp, dosisProgramada,
           temperatura, sintomas, notas, contenidoFirmado, firma) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
        arrayOf(t.id, t.pautaId, t.pacientePeerId, t.autorPeerId, t.timestamp, t.dosisProgramada,
            t.temperatura, t.sintomas, t.notas, contenidoFirmado, firma))

    fun insertarEvento(e: EventoClinico, contenidoFirmado: String, firma: String) = db().execSQL(
        """INSERT OR IGNORE INTO evento_clinico (id, tipo, objetivoId, pacientePeerId, autorPeerId, timestamp,
           motivo, contenidoFirmado, firma) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)""",
        arrayOf(e.id, e.tipo, e.objetivoId, e.pacientePeerId, e.autorPeerId, e.timestamp, e.motivo,
            contenidoFirmado, firma))

    fun autorDeToma(tomaId: String): String? = consulta(
        "SELECT autorPeerId FROM toma WHERE id = ?", arrayOf(tomaId)) { it.getString(0) }.firstOrNull()

    data class RegistroFirmadoDb(val tipo: String, val contenido: String, val firma: String, val autorPeerId: String)

    /**
     * Todo lo firmado de un paciente, para la sincronización inicial de un
     * cuidador recién vinculado: primero pautas, luego tomas y por último eventos.
     */
    fun obtenerRegistrosFirmadosDePaciente(pacientePeerId: String,
                                           tipoPauta: String, tipoToma: String): List<RegistroFirmadoDb> {
        val args = arrayOf(pacientePeerId)
        return consulta("SELECT contenidoFirmado, firma, autorPeerId FROM pauta WHERE pacientePeerId = ?", args) {
                RegistroFirmadoDb(tipoPauta, it.getString(0), it.getString(1), it.getString(2)) } +
            consulta("SELECT contenidoFirmado, firma, autorPeerId FROM toma WHERE pacientePeerId = ? ORDER BY timestamp", args) {
                RegistroFirmadoDb(tipoToma, it.getString(0), it.getString(1), it.getString(2)) } +
            consulta("SELECT tipo, contenidoFirmado, firma, autorPeerId FROM evento_clinico WHERE pacientePeerId = ? ORDER BY timestamp", args) {
                RegistroFirmadoDb(it.getString(0), it.getString(1), it.getString(2), it.getString(3)) }
    }

    /**
     * Reconciliación: los registros de un paciente desde [desde] con su
     * identificador (pautas vigentes en ese periodo, tomas y eventos).
     */
    fun obtenerRegistrosConId(pacientePeerId: String, desde: Long,
                              tipoPauta: String, tipoToma: String): List<Pair<String, RegistroFirmadoDb>> {
        val args = arrayOf(pacientePeerId, desde.toString())
        return consulta("SELECT id, contenidoFirmado, firma, autorPeerId FROM pauta WHERE pacientePeerId = ? AND fechaFin >= ?", args) {
                it.getString(0) to RegistroFirmadoDb(tipoPauta, it.getString(1), it.getString(2), it.getString(3)) } +
            consulta("SELECT id, contenidoFirmado, firma, autorPeerId FROM toma WHERE pacientePeerId = ? AND timestamp >= ? ORDER BY timestamp", args) {
                it.getString(0) to RegistroFirmadoDb(tipoToma, it.getString(1), it.getString(2), it.getString(3)) } +
            consulta("SELECT id, tipo, contenidoFirmado, firma, autorPeerId FROM evento_clinico WHERE pacientePeerId = ? AND timestamp >= ? ORDER BY timestamp", args) {
                it.getString(0) to RegistroFirmadoDb(it.getString(1), it.getString(2), it.getString(3), it.getString(4)) }
    }

    /** ¿Ya tengo este registro (pauta, toma o evento)? Para no reenviarlo dos veces. */
    fun existeRegistro(id: String): Boolean {
        val a = arrayOf(id)
        return existe("SELECT 1 FROM pauta WHERE id = ?", a) || existe("SELECT 1 FROM toma WHERE id = ?", a) ||
            existe("SELECT 1 FROM evento_clinico WHERE id = ?", a)
    }

    /** Contenido de los mensajes aún pendientes para [destPeerId] (para no encolar dos veces lo mismo). */
    fun contenidosPendientesA(ownerPeerId: String, destPeerId: String): List<String> = consulta(
        "SELECT contenido FROM cola_envio WHERE ownerPeerId = ? AND destPeerId = ? AND estado = 'PENDIENTE'",
        arrayOf(ownerPeerId, destPeerId)) { it.getString(0) }

    // Una pauta está suspendida si existe un evento SUSPENDER_PAUTA sobre ella (del mismo paciente).
    private val noSuspendida = """NOT EXISTS (SELECT 1 FROM evento_clinico e
        WHERE e.objetivoId = p.id AND e.tipo = '${TipoEvento.SUSPENDER_PAUTA}' AND e.pacientePeerId = p.pacientePeerId)"""

    // Una toma está anulada si su PROPIO autor registró un evento ANULAR_TOMA sobre ella.
    private val noAnulada = """NOT EXISTS (SELECT 1 FROM evento_clinico e
        WHERE e.objetivoId = t.id AND e.tipo = '${TipoEvento.ANULAR_TOMA}' AND e.autorPeerId = t.autorPeerId)"""

    private fun filaPauta(c: Cursor) = Pauta(
        id = c.getString(0), pacientePeerId = c.getString(1), autorPeerId = c.getString(2),
        medicacion = c.getString(3), dosis = c.getString(4), intervaloHoras = c.getInt(5),
        fechaInicio = c.getLong(6), fechaFin = c.getLong(7))

    private val columnasPauta = "p.id, p.pacientePeerId, p.autorPeerId, p.medicacion, p.dosis, p.intervaloHoras, p.fechaInicio, p.fechaFin"

    /** Pautas vigentes (no terminadas ni suspendidas) de un paciente. */
    fun obtenerPautasActivas(pacientePeerId: String, ahora: Long = System.currentTimeMillis()): List<Pauta> = consulta(
        "SELECT $columnasPauta FROM pauta p WHERE p.pacientePeerId = ? AND p.fechaFin >= ? AND $noSuspendida ORDER BY p.fechaFin",
        arrayOf(pacientePeerId, ahora.toString()), ::filaPauta)

    data class PautaSuspendida(val pauta: Pauta, val suspendidaEn: Long, val autorPeerId: String, val motivo: String)

    fun obtenerPautasSuspendidas(pacientePeerId: String): List<PautaSuspendida> = consulta(
        """SELECT $columnasPauta, e.timestamp, e.autorPeerId, e.motivo FROM pauta p
           JOIN evento_clinico e ON e.objetivoId = p.id AND e.tipo = '${TipoEvento.SUSPENDER_PAUTA}'
                                 AND e.pacientePeerId = p.pacientePeerId
           WHERE p.pacientePeerId = ? GROUP BY p.id ORDER BY e.timestamp DESC""",
        arrayOf(pacientePeerId)) { PautaSuspendida(filaPauta(it), it.getLong(8), it.getString(9), it.getString(10)) }

    /** Pautas vigentes de todos los pacientes de un cuidador. */
    private fun pautasActivasDeMisPacientes(ownerPeerId: String, ahora: Long): List<Pauta> = consulta(
        """SELECT $columnasPauta FROM pauta p
           JOIN paciente_vinculado pv ON pv.peerId = p.pacientePeerId AND pv.ownerPeerId = ?
           WHERE p.fechaFin >= ? AND $noSuspendida ORDER BY p.medicacion""",
        arrayOf(ownerPeerId, ahora.toString()), ::filaPauta)

    data class FilaTomaDosis(val autorPeerId: String, val timestamp: Long, val contenidoFirmado: String)

    /** Primera toma válida (no anulada) registrada para una dosis prevista. */
    fun obtenerTomaDeDosis(pautaId: String, dosisProgramada: Long): FilaTomaDosis? = consulta(
        """SELECT t.autorPeerId, t.timestamp, t.contenidoFirmado FROM toma t
           WHERE t.pautaId = ? AND t.dosisProgramada = ? AND $noAnulada ORDER BY t.timestamp LIMIT 1""",
        arrayOf(pautaId, dosisProgramada.toString())) { FilaTomaDosis(it.getString(0), it.getLong(1), it.getString(2)) }
        .firstOrNull()

    /**
     * Alertas: para cada pauta vigente de mis pacientes, la dosis prevista que
     * toca ahora si todavía no hay ninguna toma válida registrada para ella, y
     * además las dosis de las últimas [ventanaOmitidasMs] que nadie registró
     * (omitidas), para que un olvido no desaparezca al llegar la dosis siguiente.
     */
    fun obtenerAlertasPendientes(ownerPeerId: String, ahora: Long = System.currentTimeMillis(),
                                 ventanaOmitidasMs: Long = VENTANA_OMITIDAS_MS): List<AlertaDosis> {
        val pautas = pautasActivasDeMisPacientes(ownerPeerId, ahora)
        val actuales = pautas.mapNotNull { p ->
            val dosis = DosisProgramada.actual(p, ahora) ?: return@mapNotNull null
            if (obtenerTomaDeDosis(p.id, dosis) != null) null else AlertaDosis(p, dosis)
        }
        val omitidas = pautas.flatMap { p ->
            DosisProgramada.anteriores(p, ahora, ventanaOmitidasMs)
                .filter { obtenerTomaDeDosis(p.id, it) == null }
                .map { AlertaDosis(p, it, omitida = true) }
        }.sortedByDescending { it.dosisProgramada }
        return actuales + omitidas
    }

    /**
     * Dosis de un paciente que nadie registró en los últimos [ventanaMs] (sin
     * contar la que toca ahora ni las pautas suspendidas), para el historial.
     */
    fun obtenerDosisOmitidas(pacientePeerId: String, ahora: Long, ventanaMs: Long): List<AlertaDosis> = consulta(
        "SELECT $columnasPauta FROM pauta p WHERE p.pacientePeerId = ? AND p.fechaFin >= ? AND $noSuspendida",
        arrayOf(pacientePeerId, (ahora - ventanaMs).toString()), ::filaPauta)
        .flatMap { p ->
            DosisProgramada.anteriores(p, ahora, ventanaMs)
                .filter { obtenerTomaDeDosis(p.id, it) == null }
                .map { AlertaDosis(p, it, omitida = true) }
        }.sortedByDescending { it.dosisProgramada }

    /**
     * Horas de las próximas dosis aún sin registrar (para los recordatorios
     * locales). [esCuidador]: las de mis pacientes; si no, las mías como paciente.
     */
    fun proximasDosis(ownerPeerId: String, esCuidador: Boolean, desde: Long, hasta: Long): List<Long> {
        val pautas = if (esCuidador) pautasActivasDeMisPacientes(ownerPeerId, desde)
                     else obtenerPautasActivas(ownerPeerId, desde)
        return pautas.flatMap { p ->
            DosisProgramada.entre(p, desde, hasta).filter { obtenerTomaDeDosis(p.id, it) == null }
        }.distinct().sorted()
    }

    /** Dosis previstas registradas más de una vez (sin contar anuladas): posible sobredosificación. */
    fun obtenerConflictosDosis(ownerPeerId: String, desde: Long): List<ConflictoDosis> = consulta(
        """SELECT t.pautaId, t.pacientePeerId, p.medicacion, t.dosisProgramada, COUNT(*) FROM toma t
           JOIN pauta p ON p.id = t.pautaId
           JOIN paciente_vinculado pv ON pv.peerId = t.pacientePeerId AND pv.ownerPeerId = ?
           WHERE t.dosisProgramada > 0 AND t.dosisProgramada >= ? AND $noAnulada
           GROUP BY t.pautaId, t.dosisProgramada HAVING COUNT(*) > 1 ORDER BY t.dosisProgramada DESC""",
        arrayOf(ownerPeerId, desde.toString())) {
        ConflictoDosis(it.getString(0), it.getString(1), it.getString(2), it.getLong(3), it.getInt(4))
    }

    data class FilaToma(
        val id: String, val pautaId: String, val medicacion: String, val dosis: String,
        val intervaloHoras: Int, val timestamp: Long, val autorPeerId: String,
        val temperatura: Float?, val sintomas: String?, val notas: String?,
        val contenidoFirmado: String, val firma: String, val dosisProgramada: Long,
        val anulada: Boolean, val motivoAnulacion: String
    )

    /** Todas las tomas de un paciente, de la más reciente a la más antigua (RF-08). */
    fun obtenerHistorialTomas(pacientePeerId: String): List<FilaToma> = consulta(
        """SELECT t.id, t.pautaId, COALESCE(p.medicacion, 'Pauta desconocida'), COALESCE(p.dosis, ''),
                  COALESCE(p.intervaloHoras, 24), t.timestamp, t.autorPeerId, t.temperatura, t.sintomas, t.notas,
                  t.contenidoFirmado, t.firma, t.dosisProgramada, e.id, COALESCE(e.motivo, '')
           FROM toma t
           LEFT JOIN pauta p ON p.id = t.pautaId
           LEFT JOIN evento_clinico e ON e.objetivoId = t.id AND e.tipo = '${TipoEvento.ANULAR_TOMA}'
                                     AND e.autorPeerId = t.autorPeerId
           WHERE t.pacientePeerId = ? GROUP BY t.id ORDER BY t.timestamp DESC""",
        arrayOf(pacientePeerId)) { c ->
        FilaToma(c.getString(0), c.getString(1), c.getString(2), c.getString(3), c.getInt(4), c.getLong(5),
            c.getString(6), if (c.isNull(7)) null else c.getFloat(7), c.textoONull(8), c.textoONull(9),
            c.getString(10), c.getString(11), c.getLong(12), !c.isNull(13), c.getString(14))
    }

    // ══ NOTAS CLÍNICAS ════════════════════════════════════════════

    fun guardarNota(n: NotaClinica, ownerPeerId: String) = db().execSQL(
        """INSERT OR IGNORE INTO nota_clinica (id, ownerPeerId, pacientePeerId, texto, timestamp, esMia, autorNombre)
           VALUES (?, ?, ?, ?, ?, ?, ?)""",
        arrayOf(n.id, ownerPeerId, n.pacientePeerId, n.texto, n.timestamp, if (n.esMia) 1 else 0, n.autorNombre))

    fun obtenerNotas(pacientePeerId: String, ownerPeerId: String): List<NotaClinica> = consulta(
        """SELECT id, pacientePeerId, texto, timestamp, esMia, autorNombre FROM nota_clinica
           WHERE pacientePeerId = ? AND ownerPeerId = ? ORDER BY timestamp""",
        arrayOf(pacientePeerId, ownerPeerId)) {
        NotaClinica(it.getString(0), it.getString(1), it.getString(2), it.getLong(3), it.getInt(4) == 1, it.getString(5))
    }

    // ══ CACHÉ DE MEDICAMENTOS (código de barras → nombre) ═════════

    fun obtenerNombreMedicamentoLocal(codigoBarras: String): String? = consulta(
        "SELECT nombre FROM medicamento WHERE codigoBarras = ?", arrayOf(codigoBarras)) { it.getString(0) }.firstOrNull()

    fun guardarMedicamentoLocal(codigoBarras: String, nombre: String) = db().execSQL(
        "INSERT OR REPLACE INTO medicamento (codigoBarras, nombre) VALUES (?, ?)", arrayOf(codigoBarras, nombre))
}
