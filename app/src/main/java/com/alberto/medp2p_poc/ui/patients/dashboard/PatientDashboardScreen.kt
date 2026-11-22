package com.alberto.medp2p_poc.ui.patients.dashboard

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.alberto.medp2p_poc.ui.dashboard.ConnectionStatus
import com.alberto.medp2p_poc.ui.dashboard.DashboardViewModel
import com.alberto.medp2p_poc.ui.qr.generateQrBitmap
import com.alberto.medp2p_poc.data.p2p.nfc.ServicioNfcVinculacion
import com.alberto.medp2p_poc.ui.nfc.tieneNfc
import androidx.compose.ui.platform.LocalContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.alberto.medp2p_poc.data.db.AppDatabaseHelper.CuidadorVinculado
import com.alberto.medp2p_poc.data.model.DosisProgramada
import com.alberto.medp2p_poc.data.model.Pauta


private object PatDashColors {
    val PrimaryBlue     = Color(0xFF005FB8)
    val PrimaryBlueDark = Color(0xFF003D7A)
    val AccentMint      = Color(0xFF00796B)
    val AccentMintBg    = Color(0xFFE6FAF5)
    val SurfaceWhite    = Color(0xFFF8FAFE)
    val CardWhite       = Color(0xFFFFFFFF)
    val TextPrimary     = Color(0xFF1A1C2B)
    val TextSecondary   = Color(0xFF5F6673)
    val DividerLight    = Color(0xFFE8EDF2)
    val ErrorRed        = Color(0xFFC62828)
    val WarningAmber    = Color(0xFFF59E0B)
    val Purple          = Color(0xFF6D28D9)
    val PurpleBg        = Color(0xFFF3EEFE)
    val BlueBg          = Color(0xFFEBF3FE)
}

@Composable
fun PatientDashboardScreen(
    dashboardViewModel: DashboardViewModel,
    onCerrarSesion: () -> Unit = {},
    onNavigateToProfile: () -> Unit = {}
) {
    val data by dashboardViewModel.dashboard.collectAsStateWithLifecycle()
    var showQrDialog by remember { mutableStateOf(false) }
    val cuidadores by dashboardViewModel.cuidadoresVinculados.collectAsStateWithLifecycle()
    val pautasPaciente by dashboardViewModel.pautasPacienteActivas.collectAsStateWithLifecycle()
    val cambios by dashboardViewModel.cambios.collectAsStateWithLifecycle()
    var aDesvincular by remember { mutableStateOf<CuidadorVinculado?>(null) }
    var alergias by remember { mutableStateOf("") }
    LaunchedEffect(cambios) { alergias = dashboardViewModel.getOwnAllergies() }

    // Consentimiento explícito: cada solicitud de vinculación se acepta o rechaza aquí
    val solicitudes by dashboardViewModel.solicitudesVinculacion.collectAsStateWithLifecycle()
    solicitudes.firstOrNull()?.let { s ->
        LaunchedEffect(s.cuidadorPeerId) { showQrDialog = false }
        AlertDialog(
            onDismissRequest = { },
            title = { Text("Solicitud de vinculación", fontWeight = FontWeight.Bold) },
            text = {
                Text("${s.nombre} quiere vincularse como tu cuidador. Si aceptas, podrá ver tu medicación, " +
                    "tus alergias y tu historial de tomas, y registrar pautas y tomas. Acéptalo solo si es " +
                    "la persona que tienes delante.", fontSize = 14.sp, color = PatDashColors.TextPrimary)
            },
            confirmButton = {
                Button(onClick = { dashboardViewModel.responderVinculacion(s.cuidadorPeerId, true) }) { Text("Aceptar") }
            },
            dismissButton = {
                TextButton(onClick = { dashboardViewModel.responderVinculacion(s.cuidadorPeerId, false) }) {
                    Text("Rechazar", color = PatDashColors.ErrorRed)
                }
            }
        )
    }

    Column(
        modifier = Modifier.fillMaxSize().background(PatDashColors.SurfaceWhite)
            .verticalScroll(rememberScrollState())
    ) {
        PatientHeader(
            displayName      = data.displayName,
            connectionStatus = data.connectionStatus,
            onRetry          = { dashboardViewModel.retryConnection() }
        )

        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).offset(y = (-20).dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            com.alberto.medp2p_poc.ui.comun.AvisoHoraAutomatica()
            Button(
                onClick   = { showQrDialog = true },
                modifier  = Modifier.fillMaxWidth().height(56.dp),
                shape     = RoundedCornerShape(16.dp),
                colors    = ButtonDefaults.buttonColors(containerColor = PatDashColors.PrimaryBlue),
                elevation = ButtonDefaults.buttonElevation(defaultElevation = 4.dp)
            ) {
                Icon(Icons.Outlined.QrCode, null, Modifier.size(22.dp))
                Spacer(Modifier.width(10.dp))
                Text("Compartir mi código con un cuidador", fontWeight = FontWeight.Bold, fontSize = 15.sp)
            }

            // ══ SECCIÓN 1: MI PERFIL ══
            SectionCard(Icons.Outlined.Person, "Mi perfil", PatDashColors.BlueBg, PatDashColors.PrimaryBlue) {
                ProfileRow("Nombre", data.displayName.ifBlank { "Sin nombre" }, Icons.Outlined.Person)
                Spacer(Modifier.height(12.dp))
                ProfileRow("Alergias", alergias.ifBlank { "Sin alergias registradas" }, Icons.Outlined.Warning)
                Spacer(Modifier.height(16.dp))
                OutlinedButton(
                    onClick  = onNavigateToProfile,
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    shape    = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Filled.Edit, null, Modifier.size(18.dp), tint = PatDashColors.PrimaryBlue)
                    Spacer(Modifier.width(8.dp))
                    Text("Editar mi perfil", fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold, color = PatDashColors.PrimaryBlue)
                }
            }

            // ══ SECCIÓN 2: MIS CUIDADORES (el paciente decide quién está autorizado) ══
            SectionCard(Icons.Outlined.Groups, "Mis cuidadores", PatDashColors.AccentMintBg, PatDashColors.AccentMint) {
                if (cuidadores.isEmpty()) {
                    EmptyStateBox(Icons.Outlined.Groups,
                        "Aún no tienes cuidadores vinculados",
                        "Pulsa «Compartir mi código» y deja que tu cuidador escanee el QR")
                } else {
                    cuidadores.forEach { cuidador ->
                        Row(
                            modifier          = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier         = Modifier.size(40.dp).clip(RoundedCornerShape(12.dp))
                                    .background(PatDashColors.AccentMintBg),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Outlined.Person, null, Modifier.size(20.dp), tint = PatDashColors.AccentMint)
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(cuidador.nombre, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                                    color = PatDashColors.TextPrimary)
                                Text("Vinculado el ${formatoFecha(cuidador.vinculadoEn)}",
                                    fontSize = 12.sp, color = PatDashColors.TextSecondary)
                            }
                            // Icono con texto: en el test SUS el icono solo no se encontraba
                            TextButton(onClick = { aDesvincular = cuidador }, modifier = Modifier.heightIn(min = 48.dp)) {
                                Icon(Icons.Outlined.PersonRemove, contentDescription = null,
                                    modifier = Modifier.size(18.dp), tint = PatDashColors.ErrorRed)
                                Spacer(Modifier.width(4.dp))
                                Text("Desvincular", fontSize = 13.sp, color = PatDashColors.ErrorRed)
                            }
                        }
                        HorizontalDivider(color = PatDashColors.DividerLight, thickness = 0.5.dp,
                            modifier = Modifier.padding(vertical = 2.dp))
                    }
                }
            }

            // ══ SECCIÓN 3: MI MEDICACIÓN ══
            SectionCard(Icons.Outlined.Medication, "Mi medicación", PatDashColors.PurpleBg, PatDashColors.Purple) {
                if (pautasPaciente.isEmpty()) {
                    EmptyStateBox(Icons.Outlined.Medication, "Sin medicación asignada",
                        "Cuando un cuidador te asigne una pauta, aparecerá aquí")
                } else {
                    pautasPaciente.forEach { pauta ->
                        PautaPacienteCard(pauta = pauta)
                        Spacer(Modifier.height(8.dp))
                    }
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }

    aDesvincular?.let { c ->
        AlertDialog(
            onDismissRequest = { aDesvincular = null },
            title = { Text("Desvincular a ${c.nombre}", fontWeight = FontWeight.Bold) },
            text = {
                Text("Desde ahora tu móvil no aceptará sus registros ni le enviará tus datos nuevos, y se le " +
                    "avisará en cuanto se conecte. Lo que ya tenga en su móvil no se puede borrar a distancia. " +
                    "Para volver a vincularlo tendrá que escanear de nuevo tu código.",
                    fontSize = 14.sp, color = PatDashColors.TextPrimary)
            },
            confirmButton = {
                Button(onClick = { dashboardViewModel.desvincularCuidador(c.peerId); aDesvincular = null },
                    colors = ButtonDefaults.buttonColors(containerColor = PatDashColors.ErrorRed)) { Text("Desvincular") }
            },
            dismissButton = { TextButton(onClick = { aDesvincular = null }) { Text("Cancelar") } }
        )
    }

    if (showQrDialog) {
        // Cada apertura genera un código nuevo de un solo uso (válido 15 min)
        val pairingCode by produceState<String?>(initialValue = null) {
            value = dashboardViewModel.generarCodigoVinculacion()
        }
        // El mismo código se ofrece por NFC solo mientras el diálogo está abierto
        DisposableEffect(pairingCode) {
            ServicioNfcVinculacion.codigoActual = pairingCode
            onDispose { ServicioNfcVinculacion.codigoActual = null }
        }
        SharePatientQrDialog(
            pairingCode = pairingCode,
            onDismiss   = { showQrDialog = false }
        )
    }
}

@Composable
private fun SharePatientQrDialog(pairingCode: String?, onDismiss: () -> Unit) {
    val clipboardManager = LocalClipboardManager.current
    val peerId = pairingCode ?: "Generando código…"
    val qrBitmap = remember(pairingCode) { pairingCode?.let { generateQrBitmap(it, 512) } }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Tu código para el cuidador", fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()) },
        text = {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(if (tieneNfc(LocalContext.current)) "Muestra este QR a tu cuidador o deja que acerque su móvil al tuyo (NFC). " +
                    "Sirve una sola vez y caduca en 15 minutos." else "Muestra este QR a tu cuidador para que te vincule. Sirve una sola vez y caduca en 15 minutos.",
                    fontSize = 13.sp, color = PatDashColors.TextSecondary, textAlign = TextAlign.Center)
                Spacer(Modifier.height(16.dp))
                if (qrBitmap != null) {
                    Card(shape = RoundedCornerShape(16.dp), elevation = CardDefaults.cardElevation(4.dp),
                        colors = CardDefaults.cardColors(containerColor = Color.White)) {
                        Image(qrBitmap.asImageBitmap(), "Código QR de vinculación", Modifier.size(240.dp).padding(16.dp))
                    }
                }
                Spacer(Modifier.height(16.dp))
                Text(peerId, fontSize = 10.sp, color = PatDashColors.TextSecondary,
                    textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(12.dp))
                OutlinedButton(onClick = { clipboardManager.setText(AnnotatedString(peerId)) },
                    enabled = pairingCode != null,
                    shape = RoundedCornerShape(12.dp)) {
                    Icon(Icons.Outlined.ContentCopy, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Copiar al portapapeles", fontSize = 13.sp)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cerrar", fontWeight = FontWeight.Bold) } },
        shape = RoundedCornerShape(24.dp)
    )
}

@Composable
private fun PatientHeader(displayName: String, connectionStatus: ConnectionStatus, onRetry: () -> Unit) {
    Box(
        Modifier.fillMaxWidth()
            .background(Brush.verticalGradient(listOf(PatDashColors.PrimaryBlue, PatDashColors.PrimaryBlueDark)))
            .padding(24.dp).padding(bottom = 40.dp)
    ) {
        Column {
            Text(saludoSegunHora(), fontSize = 16.sp, color = Color.White.copy(alpha = 0.8f))
            Text(displayName.ifBlank { "Paciente" }, fontSize = 28.sp, fontWeight = FontWeight.Bold,
                color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(12.dp))
            val (statusText, statusColor) = when (connectionStatus) {
                is ConnectionStatus.Connected    -> "Conectado con tus cuidadores" to Color(0xFF6EE7B7)
                is ConnectionStatus.Connecting   -> "Conectando…" to Color(0xFFFCD34D)
                is ConnectionStatus.Error        -> "Sin conexión. Tus datos están guardados en el móvil." to Color(0xFFFCA5A5)
                is ConnectionStatus.Disconnected -> "Sin conexión" to Color(0xFFFCD34D)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(statusColor))
                Spacer(Modifier.width(8.dp))
                Text(statusText, fontSize = 14.sp, color = Color.White.copy(alpha = 0.9f))
                if (connectionStatus is ConnectionStatus.Error || connectionStatus is ConnectionStatus.Disconnected) {
                    Spacer(Modifier.width(8.dp))
                    TextButton(onClick = onRetry,
                        colors = ButtonDefaults.textButtonColors(contentColor = Color.White)) {
                        Text("Conectar", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionCard(icon: ImageVector, title: String, iconBg: Color, iconTint: Color,
                        content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp),
        elevation = CardDefaults.cardElevation(4.dp),
        colors = CardDefaults.cardColors(containerColor = PatDashColors.CardWhite)) {
        Column(Modifier.padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(iconBg),
                    contentAlignment = Alignment.Center) {
                    Icon(icon, null, Modifier.size(24.dp), tint = iconTint)
                }
                Spacer(Modifier.width(12.dp))
                Text(title, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = PatDashColors.TextPrimary)
            }
            Spacer(Modifier.height(16.dp))
            HorizontalDivider(color = PatDashColors.DividerLight, thickness = 1.dp)
            Spacer(Modifier.height(16.dp))
            content()
        }
    }
}

@Composable
private fun ProfileRow(label: String, value: String, icon: ImageVector) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(20.dp), tint = PatDashColors.TextSecondary)
        Spacer(Modifier.width(10.dp))
        Column {
            Text(label, fontSize = 12.sp, color = PatDashColors.TextSecondary)
            Text(value, fontSize = 16.sp, fontWeight = FontWeight.Medium, color = PatDashColors.TextPrimary)
        }
    }
}

@Composable
private fun EmptyStateBox(icon: ImageVector, message: String, hint: String) {
    Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, null, Modifier.size(36.dp), tint = PatDashColors.TextSecondary.copy(alpha = 0.5f))
        Spacer(Modifier.height(10.dp))
        Text(message, fontSize = 16.sp, fontWeight = FontWeight.Medium, color = PatDashColors.TextSecondary)
        Text(hint, fontSize = 13.sp, color = PatDashColors.TextSecondary,
            textAlign = TextAlign.Center, lineHeight = 18.sp,
            modifier = Modifier.padding(top = 4.dp, start = 16.dp, end = 16.dp))
    }
}

private fun saludoSegunHora(): String {
    val hora = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
    return when { hora < 7 -> "Buenas noches,"; hora < 13 -> "Buenos días,"; hora < 20 -> "Buenas tardes,"; else -> "Buenas noches," }
}
private fun formatoFecha(t: Long) = SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()).format(Date(t))
private fun formatoHora(t: Long) = SimpleDateFormat("HH:mm, dd/MM", Locale.getDefault()).format(Date(t))

@Composable
private fun PautaPacienteCard(pauta: Pauta) {
    val ahora = System.currentTimeMillis()
    val proxima = DosisProgramada.entre(pauta, ahora, pauta.fechaFin).firstOrNull()
    Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = PatDashColors.SurfaceWhite)) {
        Column(Modifier.padding(14.dp)) {
            Text(pauta.medicacion, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = PatDashColors.TextPrimary)
            Text("${pauta.dosis} · Cada ${pauta.intervaloHoras} horas", fontSize = 14.sp, color = PatDashColors.TextSecondary)
            Text(proxima?.let { "Próxima dosis: ${formatoHora(it)}" } ?: "Hasta el ${formatoFecha(pauta.fechaFin)}",
                fontSize = 14.sp, color = PatDashColors.Purple, fontWeight = FontWeight.Medium)
        }
    }
}
