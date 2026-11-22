package com.alberto.medp2p_poc.notificaciones

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.alberto.medp2p_poc.MainActivity
import com.alberto.medp2p_poc.R

// ══════════════════════════════════════════════════════════════════════
// Servicio en primer plano mientras la sesión está abierta.
//
// Android cierra los procesos en segundo plano (y algunos fabricantes, como
// ColorOS, de forma muy agresiva). El móvil del paciente es el punto de
// encuentro de sus cuidadores, así que si su app se cierra nadie recibe las
// tomas de los demás. Con este servicio el proceso sigue vivo con la pantalla
// apagada y el nodo P2P (P2PMessagingService) sigue recibiendo y reenviando.
//
// La notificación permanente no muestra ningún dato de salud.
//
// Lo que NO resuelve: tras reiniciar el móvil las claves están cifradas con la
// contraseña, así que hasta que alguien inicia sesión no se puede descifrar
// nada. En ese caso solo se avisa (avisarInicioSesion) de que hay que entrar.
// ══════════════════════════════════════════════════════════════════════
class ServicioSincronizacion : Service() {

    companion object {
        private const val TAG = "P2P_SERVICIO"
        private const val CANAL = "sincronizacion"
        private const val ID_NOTIFICACION = 2001
        private const val ID_AVISO_SESION = 2002

        fun iniciar(ctx: Context) {
            runCatching {
                ContextCompat.startForegroundService(ctx, Intent(ctx, ServicioSincronizacion::class.java))
            }.onFailure { Log.w(TAG, "No se pudo iniciar el servicio en primer plano: ${it.message}") }
        }

        fun detener(ctx: Context) {
            ctx.stopService(Intent(ctx, ServicioSincronizacion::class.java))
        }

        private fun crearCanal(ctx: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ctx.getSystemService(NotificationManager::class.java).createNotificationChannel(
                    NotificationChannel(CANAL, "Sincronización", NotificationManager.IMPORTANCE_LOW).apply {
                        description = "Mantiene la sincronización con los demás dispositivos"
                    })
            }
        }

        private fun abrirApp(ctx: Context): PendingIntent = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        /**
         * Tras reiniciar el móvil: los datos siguen cifrados con la contraseña y la
         * app no puede sincronizar hasta que alguien inicie sesión. Se avisa.
         */
        fun avisarInicioSesion(ctx: Context) {
            crearCanal(ctx)
            val n = NotificationCompat.Builder(ctx, CANAL)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle("DosisControl está detenido")
                .setContentText("Inicia sesión para que siga enviando y recibiendo las tomas.")
                .setContentIntent(abrirApp(ctx))
                .setAutoCancel(true)
                .build()
            runCatching { NotificationManagerCompat.from(ctx).notify(ID_AVISO_SESION, n) }
        }
    }

    override fun onCreate() {
        super.onCreate()
        crearCanal(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notificacion = NotificationCompat.Builder(this, CANAL)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("DosisControl conectado")
            .setContentText("Sincronizando con tus vínculos en segundo plano.")
            .setContentIntent(abrirApp(this))
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
                startForeground(ID_NOTIFICACION, notificacion, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            else
                startForeground(ID_NOTIFICACION, notificacion)
        }.onFailure { Log.w(TAG, "startForeground falló: ${it.message}"); stopSelf() }
        NotificationManagerCompat.from(this).cancel(ID_AVISO_SESION)
        // Si Android lo mata no tiene sentido reiniciarlo solo: sin sesión no hay claves
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
