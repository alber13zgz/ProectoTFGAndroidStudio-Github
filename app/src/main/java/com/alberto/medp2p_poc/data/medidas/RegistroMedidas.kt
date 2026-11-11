package com.alberto.medp2p_poc.data.medidas

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ══════════════════════════════════════════════════════════════════════
// Mediciones de rendimiento para la validación (capítulo 6).
//
// Cada medida se guarda en el fichero medidas/medidas.csv (almacenamiento
// privado de la app) con el modelo del móvil, la versión de Android y el tipo de red,
// y se puede exportar desde el perfil. Medidas:
//   - ida_y_vuelta:  desde que se envía un sobre hasta recibir su acuse
//                    firmado (mismo reloj: no depende de la hora de otro móvil).
//   - replicacion:   desde que un cuidador registró una toma o una pauta hasta
//                    que la recibe otro cuidador a través del paciente
//                    (dos relojes distintos: los móviles sincronizan su hora
//                    por red, así que el error es pequeño).
//   - vaciado_cola:  desde que se recupera la conexión con el relay hasta que
//                    la cola de envío queda vacía (incluye cuántos mensajes).
// ══════════════════════════════════════════════════════════════════════
object RegistroMedidas {

    const val IDA_Y_VUELTA = "ida_y_vuelta"
    const val REPLICACION = "replicacion"
    const val VACIADO_COLA = "vaciado_cola"

    private const val TAG = "P2P_MEDIDAS"
    private const val FICHERO = "medidas.csv"
    private const val CABECERA = "fecha,medida,detalle,ms,red,modelo,android"

    data class Medida(val medida: String, val detalle: String, val ms: Long)
    data class Resumen(val medida: String, val n: Int, val mediana: Long, val p95: Long, val max: Long)

    private val bloqueo = Any()

    fun registrar(ctx: Context, medida: String, detalle: String, ms: Long) {
        if (ms < 0) return
        val linea = listOf(
            SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date()),
            medida, detalle, ms.toString(), tipoRed(ctx),
            "${Build.MANUFACTURER} ${Build.MODEL}".replace(",", " "), Build.VERSION.RELEASE
        ).joinToString(",")
        synchronized(bloqueo) {
            runCatching {
                val f = fichero(ctx)
                if (!f.exists()) f.writeText("$CABECERA\n")
                f.appendText("$linea\n")
            }.onFailure { Log.e(TAG, "No se pudo guardar la medida: ${it.message}") }
        }
        Log.i(TAG, "[MEDIDA] $medida $detalle = $ms ms")
    }

    fun leer(ctx: Context): List<Medida> = synchronized(bloqueo) {
        val f = fichero(ctx)
        if (!f.exists()) return emptyList()
        f.readLines().drop(1).mapNotNull { l ->
            val c = l.split(",")
            if (c.size >= 4) c[3].toLongOrNull()?.let { Medida(c[1], c[2], it) } else null
        }
    }

    /** Mediana, percentil 95 y máximo de cada medida. */
    fun resumen(ctx: Context): List<Resumen> =
        leer(ctx).groupBy { it.medida }.map { (medida, lista) ->
            val v = lista.map { it.ms }.sorted()
            Resumen(medida, v.size, v[v.size / 2], v[((v.size - 1) * 95) / 100], v.last())
        }.sortedBy { it.medida }

    fun fichero(ctx: Context): File = File(File(ctx.filesDir, "medidas").apply { mkdirs() }, FICHERO)

    fun borrar(ctx: Context) = synchronized(bloqueo) { fichero(ctx).delete() }

    private fun tipoRed(ctx: Context): String = runCatching {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val cap = cm.getNetworkCapabilities(cm.activeNetwork) ?: return "sin_red"
        when {
            cap.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
            cap.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "movil"
            else -> "otra"
        }
    }.getOrDefault("desconocida")
}
