package com.alberto.medp2p_poc.ui.nfc

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.nfc.NfcAdapter
import android.nfc.tech.IsoDep
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Nfc
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.alberto.medp2p_poc.data.p2p.PairingCode
import com.alberto.medp2p_poc.data.p2p.nfc.ApduVinculacion

/** El móvil tiene NFC (aunque esté desactivado). */
fun tieneNfc(ctx: Context): Boolean = NfcAdapter.getDefaultAdapter(ctx) != null

private fun Context.actividad(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.actividad()
    else -> null
}

/**
 * CUIDADOR: mientras este diálogo está abierto, el móvil está en modo lector
 * NFC. Al acercarlo al del paciente (con su diálogo «Compartir mi código»
 * abierto) lee el código de vinculación y lo entrega a [onCodigo].
 */
@Composable
fun LectorNfcDialog(onCodigo: (String) -> Unit, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val adaptador = remember { NfcAdapter.getDefaultAdapter(ctx) }
    var error by remember { mutableStateOf<String?>(null) }
    val activado = adaptador?.isEnabled == true

    DisposableEffect(adaptador, activado) {
        val actividad = ctx.actividad()
        if (adaptador == null || !activado || actividad == null) return@DisposableEffect onDispose { }
        val principal = Handler(Looper.getMainLooper())
        adaptador.enableReaderMode(actividad, { tag ->
            val iso = IsoDep.get(tag)
            val codigo = runCatching {
                iso?.use {
                    it.connect()
                    it.timeout = 2000
                    ApduVinculacion.leerRespuesta(it.transceive(ApduVinculacion.comandoSelect()))
                }
            }.onFailure { Log.w("P2P_NFC", "Lectura NFC fallida: ${it.message}") }.getOrNull()
            principal.post {
                when {
                    codigo == null -> error = "No se ha recibido el código. Comprueba que el paciente tiene " +
                        "abierto «Compartir mi código» y vuelve a acercar los móviles."
                    PairingCode.parse(codigo) == null -> error = "El código recibido no es válido."
                    else -> onCodigo(codigo)
                }
            }
        }, NfcAdapter.FLAG_READER_NFC_A or NfcAdapter.FLAG_READER_NFC_B or
            NfcAdapter.FLAG_READER_SKIP_NDEF_CHECK or NfcAdapter.FLAG_READER_NO_PLATFORM_SOUNDS, null)
        onDispose { runCatching { adaptador.disableReaderMode(actividad) } }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Outlined.Nfc, contentDescription = null, modifier = Modifier.size(36.dp)) },
        title = { Text("Vincular por NFC", fontWeight = FontWeight.Bold) },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                when {
                    adaptador == null -> Text("Este móvil no tiene NFC. Usa el código QR.", fontSize = 15.sp)
                    !activado -> Text("El NFC está desactivado. Actívalo en los ajustes del móvil y vuelve aquí.",
                        fontSize = 15.sp)
                    else -> {
                        Text("Pide al paciente que abra «Compartir mi código» y acerca la parte trasera " +
                            "de tu móvil a la del suyo.", fontSize = 15.sp, textAlign = TextAlign.Center)
                        Spacer(Modifier.height(16.dp))
                        CircularProgressIndicator(modifier = Modifier.size(32.dp))
                        error?.let {
                            Spacer(Modifier.height(12.dp))
                            Text(it, fontSize = 14.sp, color = Color(0xFFC62828), textAlign = TextAlign.Center)
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (adaptador != null && !activado) {
                TextButton(onClick = { ctx.startActivity(Intent(Settings.ACTION_NFC_SETTINGS)) }) { Text("Abrir ajustes") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } }
    )
}
