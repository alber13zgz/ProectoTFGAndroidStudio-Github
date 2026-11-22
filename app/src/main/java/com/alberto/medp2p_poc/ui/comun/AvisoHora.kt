package com.alberto.medp2p_poc.ui.comun

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

// ════════════════════════════════════════════════════════════════════
// Aviso de hora no automática.
//
// Cada sobre lleva la hora del emisor y el receptor rechaza los que
// vienen más de 5 minutos "del futuro" (protección frente a repeticiones).
// Si el reloj de un móvil está muy adelantado, sus registros se
// rechazarían, así que se avisa cuando la hora no es automática.
// ════════════════════════════════════════════════════════════════════

fun horaAutomatica(ctx: Context): Boolean = runCatching {
    Settings.Global.getInt(ctx.contentResolver, Settings.Global.AUTO_TIME) == 1
}.getOrDefault(true)

@Composable
fun AvisoHoraAutomatica(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    // Se vuelve a comprobar cada pocos segundos por si el usuario lo cambia en Ajustes
    val automatica by produceState(initialValue = true) {
        while (true) { value = horaAutomatica(ctx); delay(5_000) }
    }
    if (automatica) return

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFFFFEBEE))
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Schedule, contentDescription = null,
                    tint = Color(0xFFC62828), modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(8.dp))
                Text("La hora del móvil no es automática", fontWeight = FontWeight.Bold,
                    fontSize = 15.sp, color = Color(0xFFB71C1C))
            }
            Spacer(Modifier.height(4.dp))
            Text("Si la hora está desajustada más de 5 minutos, los demás dispositivos rechazarán tus " +
                "registros. Activa “Fecha y hora automáticas” en los ajustes del móvil.",
                fontSize = 14.sp, color = Color(0xFF5D4037))
            TextButton(
                onClick = { runCatching { ctx.startActivity(Intent(Settings.ACTION_DATE_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } },
                modifier = Modifier.heightIn(min = 48.dp)
            ) { Text("Abrir ajustes de fecha y hora", color = Color(0xFFC62828)) }
        }
    }
}
