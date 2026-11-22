package com.alberto.medp2p_poc.notificaciones

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.alberto.medp2p_poc.MainActivity
import com.alberto.medp2p_poc.R

// ══════════════════════════════════════════════════════════════════════
// Recordatorios locales de las dosis previstas.
//
// Tienen que sonar aunque la app esté cerrada y la sesión bloqueada, cuando
// la base de datos cifrada no se puede abrir. Por eso, cada vez que cambian
// los datos (con la sesión abierta) se calculan las horas de las próximas
// dosis sin registrar y se guardan SOLO esas horas, sin medicamento ni
// paciente. La notificación es genérica ("hay una dosis prevista"): en la
// pantalla de bloqueo no aparece ningún dato de salud (privacidad desde el
// diseño). Todo es local: no interviene ningún servidor de notificaciones.
//
// Se programa una única alarma, la de la próxima hora; al sonar, se muestra
// la notificación y se programa la siguiente. Tras reiniciar el móvil se
// vuelve a programar (RECEIVE_BOOT_COMPLETED).
// ══════════════════════════════════════════════════════════════════════
object Recordatorios {

    private const val TAG = "P2P_RECORDATORIOS"
    private const val PREFS = "medp2p_recordatorios"
    private const val CLAVE_HORAS = "horas"
    private const val CLAVE_CUIDADOR = "cuidador"
    private const val CANAL = "dosis"
    private const val ID_NOTIFICACION = 1001
    const val ACCION = "com.alberto.medp2p_poc.RECORDATORIO_DOSIS"

    /** Sustituye las horas guardadas por [horas] y programa la próxima alarma. */
    fun programar(ctx: Context, horas: List<Long>, esCuidador: Boolean) {
        val ahora = System.currentTimeMillis()
        val futuras = horas.filter { it > ahora }.distinct().sorted().take(50)
        prefs(ctx).edit()
            .putString(CLAVE_HORAS, futuras.joinToString(","))
            .putBoolean(CLAVE_CUIDADOR, esCuidador)
            .apply()
        programarSiguiente(ctx)
    }

    /** Borra todos los recordatorios (al eliminar la cuenta). */
    fun cancelar(ctx: Context) {
        prefs(ctx).edit().clear().apply()
        alarmas(ctx).cancel(intentAlarma(ctx))
        NotificationManagerCompat.from(ctx).cancel(ID_NOTIFICACION)
    }

    internal fun programarSiguiente(ctx: Context) {
        val ahora = System.currentTimeMillis()
        val siguiente = leerHoras(ctx).firstOrNull { it > ahora }
        val am = alarmas(ctx)
        val pi = intentAlarma(ctx)
        am.cancel(pi)
        if (siguiente == null) return
        val exactas = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
        if (exactas) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, siguiente, pi)
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, siguiente, pi)
        Log.i(TAG, "Próximo recordatorio programado (${if (exactas) "exacto" else "aproximado"})")
    }

    internal fun mostrar(ctx: Context) {
        crearCanal(ctx)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val esCuidador = prefs(ctx).getBoolean(CLAVE_CUIDADOR, true)
        val texto = if (esCuidador) "Uno de tus pacientes tiene una dosis prevista ahora."
                    else "Tienes una dosis prevista ahora."
        val abrir = PendingIntent.getActivity(ctx, 0,
            Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(ctx, CANAL)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Dosis prevista")
            .setContentText("$texto Abre la app para ver los detalles y registrarla.")
            .setStyle(NotificationCompat.BigTextStyle().bigText("$texto Abre la app para ver los detalles y registrarla."))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)   // el texto no contiene datos de salud
            .setContentIntent(abrir)
            .setAutoCancel(true)
            .build()
        runCatching { NotificationManagerCompat.from(ctx).notify(ID_NOTIFICACION, n) }
    }

    private fun crearCanal(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CANAL) == null) {
            nm.createNotificationChannel(NotificationChannel(CANAL, "Recordatorios de dosis",
                NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Aviso a la hora prevista de cada dosis sin registrar"
            })
        }
    }

    private fun leerHoras(ctx: Context): List<Long> =
        prefs(ctx).getString(CLAVE_HORAS, "").orEmpty().split(",").mapNotNull { it.toLongOrNull() }

    private fun intentAlarma(ctx: Context): PendingIntent = PendingIntent.getBroadcast(
        ctx, 0, Intent(ctx, ReceptorRecordatorios::class.java).setAction(ACCION),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun alarmas(ctx: Context) = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

/** Recibe la alarma de un recordatorio y el reinicio del móvil. */
class ReceptorRecordatorios : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Recordatorios.ACCION -> {
                Recordatorios.mostrar(context)
                Recordatorios.programarSiguiente(context)
            }
            Intent.ACTION_BOOT_COMPLETED -> {
                Recordatorios.programarSiguiente(context)
                // Tras reiniciar no hay sesión: los datos siguen cifrados con la contraseña
                if (com.alberto.medp2p_poc.data.security.CajaFuerte.perfil(context) != null)
                    ServicioSincronizacion.avisarInicioSesion(context)
            }
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED -> Recordatorios.programarSiguiente(context)
        }
    }
}
