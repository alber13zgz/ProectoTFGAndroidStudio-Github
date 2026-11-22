package com.alberto.medp2p_poc.ui.dashboard

import com.alberto.medp2p_poc.ui.nfc.LectorNfcDialog
import com.alberto.medp2p_poc.ui.nfc.tieneNfc
import android.content.Intent
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import android.widget.Toast
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.alberto.medp2p_poc.data.model.UserRole
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import kotlinx.coroutines.launch

private object DashColors {
    val PrimaryBlue = Color(0xFF005FB8)
    val PrimaryBlueDark = Color(0xFF003D7A)
    val PrimaryBlueLight = Color(0xFF4A90D9)
    val AccentMint = Color(0xFF00796B)   // contraste 5,3:1 con blanco (WCAG AA)
    val AccentMintBg = Color(0xFFE6FAF5)
    val WarningAmber = Color(0xFF92400E)
    val WarningAmberBg = Color(0xFFFFF8E1)
    val ErrorRed = Color(0xFFC62828)
    val ErrorRedBg = Color(0xFFFDE8EA)
    val SurfaceWhite = Color(0xFFF8FAFE)
    val CardWhite = Color(0xFFFFFFFF)
    val TextPrimary = Color(0xFF1A1C2B)
    val TextSecondary = Color(0xFF5F6673)
    val DividerLight = Color(0xFFE8EDF2)
    val CountCardBlue = Color(0xFFEBF3FE)
    val CountCardPurple = Color(0xFFF3EEFE)
    val Purple = Color(0xFF6D28D9)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PantallaDashboardClinico(
    viewModel: DashboardViewModel,
    onNavigateToPatients: () -> Unit = {},
    onNavigateToProfile: () -> Unit = {},
    onNavigateToAlertas: () -> Unit = {}
) {
    val data by viewModel.dashboard.collectAsStateWithLifecycle()

    val alertas by viewModel.alertasPendientes.collectAsStateWithLifecycle()

    var showLinkSheet by remember { mutableStateOf(false) }
    var showManualDialog by remember { mutableStateOf(false) }
    var showNfcDialog by remember { mutableStateOf(false) }
    var scannedPeerId by remember { mutableStateOf("") }
    var showNuevaPautaSheet by remember { mutableStateOf(false) }
    var showErrorNoPacientes by remember { mutableStateOf(false) }
    val pacientes by viewModel.pacientes.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scannerOptions = remember {
        GmsBarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
            .enableAutoZoom()
            .build()
    }

    val scanner = remember(context) { GmsBarcodeScanning.getClient(context, scannerOptions) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DashColors.SurfaceWhite)
            .verticalScroll(rememberScrollState())
    ) {
        DashboardHeader(displayName = data.displayName, role = data.role)

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .offset(y = (-24).dp)
        ) {
            SyncStatusCard(
                connectionStatus = data.connectionStatus,
                lastSyncTimestamp = data.lastSyncTimestamp,
                onRetry = { viewModel.retryConnection() }
            )

            Spacer(modifier = Modifier.height(20.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                MetricCard(
                    icon = Icons.Outlined.People,
                    label = "Pacientes\nactivos",
                    value = "${data.patientCount}",
                    backgroundColor = DashColors.CountCardBlue,
                    iconTint = DashColors.PrimaryBlue,
                    modifier = Modifier
                        .weight(1f)
                        .clickable { onNavigateToPatients() }
                )
                MetricCard(
                    icon = Icons.Outlined.Notifications,
                    label = "Alertas\npendientes",
                    value = "${alertas.size}",
                    backgroundColor = DashColors.CountCardPurple,
                    iconTint = DashColors.Purple,
                    modifier = Modifier.weight(1f).clickable { onNavigateToAlertas() }

                )
            }

            Spacer(modifier = Modifier.height(20.dp))

            com.alberto.medp2p_poc.ui.comun.AvisoHoraAutomatica(Modifier.padding(bottom = 16.dp))

            // Posible sobredosificación: la misma dosis prevista registrada más de una vez
            val conflictos by viewModel.conflictosDosis.collectAsStateWithLifecycle()
            if (conflictos.isNotEmpty()) {
                ConflictosDosisCard(conflictos = conflictos, pacientes = pacientes)
                Spacer(Modifier.height(16.dp))
            }

            if (alertas.isNotEmpty()) {
                Text(
                    text = "Dosis pendientes",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = DashColors.TextPrimary,
                    modifier = Modifier.padding(bottom = 12.dp)
                )
                alertas.forEach { alerta ->
                    val pacienteAsociado = pacientes.find { it.peerId == alerta.pauta.pacientePeerId }
                    val nombrePaciente = pacienteAsociado?.fullName ?: "Paciente desconocido"

                    AlertaMedicacionCard(
                        alerta               = alerta,
                        patientName          = nombrePaciente,
                        ultimaSincronizacion = pacienteAsociado?.lastSyncAt,
                        conectado            = data.connectionStatus is ConnectionStatus.Connected,
                        onAbrir              = { viewModel.comprobarSincronizacion(alerta.pauta.pacientePeerId) },
                        onSuministrada       = { temp, sintomas, notas ->
                            viewModel.registrarSuministro(alerta, temp, sintomas, notas)
                        },
                        resolverCodigo       = { viewModel.procesarCodigoEscaneado(it) }
                    )
                    Spacer(Modifier.height(8.dp))
                }
                Spacer(Modifier.height(4.dp))
            } else {
                Card(
                    Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
                    elevation = CardDefaults.cardElevation(2.dp),
                    colors = CardDefaults.cardColors(containerColor = DashColors.CardWhite)
                ) {
                    Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.CheckCircle, null, Modifier.size(24.dp), tint = DashColors.AccentMint)
                        Spacer(Modifier.width(12.dp))
                        Text("No hay ninguna dosis pendiente ahora mismo",
                            fontSize = 14.sp, color = DashColors.TextSecondary)
                    }
                }
                Spacer(Modifier.height(20.dp))
            }

            Text(
                text = "Acciones rápidas",
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = DashColors.TextPrimary,
                modifier = Modifier.padding(bottom = 12.dp)
            )

            QuickActionCard(
                icon = Icons.Outlined.PersonAdd,
                title = "Vincular paciente",
                subtitle = "Escanea su QR o escribe su código",
                accentColor = DashColors.PrimaryBlue,
                onClick = { showLinkSheet = true }
            )

            Spacer(modifier = Modifier.height(10.dp))

            QuickActionCard(
                icon = Icons.Outlined.MedicalServices,
                title = "Nueva pauta",
                subtitle = "Añade medicación a un paciente vinculado",
                accentColor = DashColors.AccentMint,
                onClick = {
                    if (data.patientCount == 0) {
                        showErrorNoPacientes = true
                    } else {
                        showNuevaPautaSheet = true
                    }
                }
            )

            Spacer(modifier = Modifier.height(20.dp))
        }
    }

    if (showLinkSheet) {
        ModalBottomSheet(
            onDismissRequest = { showLinkSheet = false },
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
            containerColor = DashColors.CardWhite
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "Vincular nuevo paciente",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = DashColors.TextPrimary
                )
                Text(
                    text = "Elige cómo obtener el código del paciente",
                    fontSize = 13.sp,
                    color = DashColors.TextSecondary,
                    modifier = Modifier.padding(top = 4.dp, bottom = 24.dp)
                )
                LinkOptionCard(
                    icon = Icons.Outlined.QrCodeScanner,
                    title = "Escanear código QR",
                    subtitle = "Usa la cámara para leer el QR del paciente",
                    color = DashColors.PrimaryBlue,
                    onClick = {
                        showLinkSheet = false
                        scanner.startScan()
                            .addOnSuccessListener { barcode ->
                                val rawValue = barcode.rawValue
                                if (!rawValue.isNullOrBlank()) {
                                    scannedPeerId = rawValue
                                    showManualDialog = true
                                }
                            }
                            .addOnFailureListener { e: Exception ->
                                android.util.Log.e("P2P_TFG", "Fallo en GMS Scanner. Usando Fallback manual.", e)
                                scannedPeerId = ""
                                showManualDialog = true // ¡Abrimos el manual!
                                android.widget.Toast.makeText(
                                    context,
                                    "Tu móvil no admite el escáner de Google. Escribe el código a mano.",
                                    android.widget.Toast.LENGTH_LONG
                                ).show()
                            }
                    }
                )
                if (tieneNfc(context)) {
                    Spacer(Modifier.height(12.dp))
                    LinkOptionCard(
                        icon = Icons.Outlined.Nfc,
                        title = "Acercar los móviles (NFC)",
                        subtitle = "Lee el código acercando tu móvil al del paciente",
                        color = DashColors.Purple,
                        onClick = { showLinkSheet = false; showNfcDialog = true }
                    )
                }
                Spacer(Modifier.height(12.dp))
                LinkOptionCard(
                    icon = Icons.Outlined.Edit,
                    title = "Escribir el código a mano",
                    subtitle = "Pega o escribe el código del paciente",
                    color = DashColors.AccentMint,
                    onClick = {
                        showLinkSheet = false
                        scannedPeerId = ""
                        showManualDialog = true
                    }
                )
                Spacer(Modifier.height(32.dp))
            }
        }
    }

    if (showNfcDialog) {
        LectorNfcDialog(
            onCodigo = { codigo -> showNfcDialog = false; scannedPeerId = codigo; showManualDialog = true },
            onDismiss = { showNfcDialog = false }
        )
    }

    if (showManualDialog) {
        ManualLinkDialog(
            initialPeerId = scannedPeerId,
            onDismiss = { showManualDialog = false },
            onConfirm = { name, peerId, allergies ->
                viewModel.linkPatient(name, peerId, allergies)
                showManualDialog = false
                onNavigateToPatients()
            }
        )
    }


    if (showNuevaPautaSheet) {
        NuevaPautaBottomSheet(
            viewModel = viewModel,
            pacientes = pacientes,
            onDismiss = { showNuevaPautaSheet = false },
            onConfirm = { patientPeerId, medicacion, dosis, frecuencia, fechaInicio, fechaFin ->
                viewModel.crearPauta(
                    patientPeerId    = patientPeerId,
                    medicacion       = medicacion,
                    dosis            = dosis,
                    intervaloHoras   = frecuencia,
                    fechaInicio      = fechaInicio,
                    fechaFin         = fechaFin
                )
                showNuevaPautaSheet = false
            }
        )
    }

    if (showErrorNoPacientes) {
        AlertDialog(
            onDismissRequest = { showErrorNoPacientes = false },
            icon = {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(DashColors.WarningAmber.copy(alpha = 0.15f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Outlined.Warning,
                        contentDescription = null,
                        modifier = Modifier.size(26.dp),
                        tint = DashColors.WarningAmber
                    )
                }
            },
            title = {
                Text(
                    "Acción necesaria",
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            text = {
                Text(
                    "Todavía no tienes pacientes vinculados. Vincula a un paciente con su código QR " +
                            "antes de crear una pauta.",
                    fontSize = 14.sp,
                    color = DashColors.TextSecondary,
                    textAlign = TextAlign.Center,
                    lineHeight = 20.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = { showErrorNoPacientes = false },
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = DashColors.PrimaryBlue),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Entendido", fontWeight = FontWeight.Bold)
                }
            },
            shape = RoundedCornerShape(24.dp),
            containerColor = DashColors.CardWhite
        )
    }
}

@Composable
private fun LinkOptionCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    color: Color,
    onClick: () -> Unit
) {
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        colors = CardDefaults.cardColors(containerColor = DashColors.SurfaceWhite)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier.size(48.dp).clip(RoundedCornerShape(14.dp))
                    .background(color.copy(alpha = 0.1f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, null, Modifier.size(24.dp), tint = color)
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = DashColors.TextPrimary)
                Text(subtitle, fontSize = 12.sp, color = DashColors.TextSecondary)
            }
            Icon(Icons.Outlined.ChevronRight, null, Modifier.size(20.dp), tint = DashColors.TextSecondary)
        }
    }
}

@Composable
private fun ManualLinkDialog(
    initialPeerId: String,
    onDismiss: () -> Unit,
    onConfirm: (name: String, peerId: String, allergies: String) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var peerId by remember { mutableStateOf(initialPeerId) }
    var allergies by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Box(
                modifier = Modifier.size(48.dp).clip(RoundedCornerShape(14.dp))
                    .background(DashColors.PrimaryBlue.copy(alpha = 0.1f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Outlined.PersonAdd, null, Modifier.size(24.dp), tint = DashColors.PrimaryBlue)
            }
        },
        title = {
            Text("Vincular manualmente", fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it },
                    label = { Text("Nombre del paciente") }, singleLine = true,
                    shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = peerId, onValueChange = { peerId = it },
                    label = { Text("Código de vinculación del paciente") }, placeholder = { Text("Pega aquí el código") },
                    singleLine = true, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = allergies, onValueChange = { allergies = it },
                    label = { Text("Alergias (opcional)") }, singleLine = true,
                    shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(name, peerId, allergies) },
                enabled = name.isNotBlank() && peerId.isNotBlank(),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = DashColors.PrimaryBlue),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Outlined.Link, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Vincular", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) {
                Text("Cancelar", color = DashColors.TextSecondary)
            }
        },
        shape = RoundedCornerShape(24.dp)
    )
}

@Composable
private fun DashboardHeader(displayName: String, role: UserRole) {
    Box(
        modifier = Modifier.fillMaxWidth()
            .background(Brush.verticalGradient(colors = listOf(DashColors.PrimaryBlue, DashColors.PrimaryBlueDark)))
            .padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 48.dp)
    ) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween) {
            Column(modifier = Modifier.weight(1f)) {
                Text(saludoSegunHora(), fontSize = 14.sp, color = Color.White.copy(alpha = 0.8f))
                Text(text = displayName.ifBlank { "Cuidador" }, fontSize = 24.sp,
                    fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(4.dp))
                Surface(shape = RoundedCornerShape(8.dp), color = Color.White.copy(alpha = 0.15f)) {
                    Text(text = role.displayLabel, fontSize = 11.sp, color = Color.White,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp))
                }
            }
            val initials = displayName.split(" ").take(2)
                .mapNotNull { it.firstOrNull()?.uppercase() }.joinToString("")
            Box(modifier = Modifier.size(52.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.2f)),
                contentAlignment = Alignment.Center) {
                Text(initials.ifBlank { "?" }, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color.White)
            }
        }
    }
}

@Composable
private fun SyncStatusCard(connectionStatus: ConnectionStatus, lastSyncTimestamp: Long?, onRetry: () -> Unit) {
    val (backgroundColor, iconTint, icon, title, subtitle) = when (connectionStatus) {
        is ConnectionStatus.Connected -> SyncCardData(DashColors.AccentMintBg, DashColors.AccentMint, Icons.Outlined.CloudDone, "Conectado", lastSyncTimestamp?.let { "Última actividad: ${formatTimestamp(it)}" } ?: "")
        is ConnectionStatus.Connecting -> SyncCardData(DashColors.WarningAmberBg, DashColors.WarningAmber, Icons.Outlined.CloudSync, "Conectando…", "Estableciendo la conexión cifrada")
        is ConnectionStatus.Error -> SyncCardData(DashColors.ErrorRedBg, DashColors.ErrorRed, Icons.Outlined.CloudOff, "Sin conexión", connectionStatus.hint)
        is ConnectionStatus.Disconnected -> SyncCardData(DashColors.WarningAmberBg, DashColors.WarningAmber, Icons.Outlined.CloudOff, "Sin conexión", "Los cambios se guardan en el móvil y se enviarán al reconectar")
    }
    Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp),
        elevation = CardDefaults.cardElevation(6.dp),
        colors = CardDefaults.cardColors(containerColor = DashColors.CardWhite)) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)).background(backgroundColor),
                contentAlignment = Alignment.Center) {
                if (connectionStatus is ConnectionStatus.Connecting) {
                    val alpha by rememberInfiniteTransition("pulse").animateFloat(
                        0.4f, 1f, infiniteRepeatable(tween(800), RepeatMode.Reverse), "pulseA")
                    Icon(icon, null, Modifier.size(24.dp), tint = iconTint.copy(alpha = alpha))
                } else {
                    Icon(icon, null, Modifier.size(24.dp), tint = iconTint)
                }
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = DashColors.TextPrimary)
                Text(subtitle, fontSize = 12.sp, color = DashColors.TextSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (connectionStatus is ConnectionStatus.Error) {
                IconButton(onClick = onRetry) {
                    Icon(Icons.Filled.Refresh, "Reintentar", tint = DashColors.PrimaryBlue)
                }
            }
        }
    }
}

@Composable
private fun MetricCard(icon: ImageVector, label: String, value: String,
                       backgroundColor: Color, iconTint: Color, modifier: Modifier = Modifier) {
    Card(modifier = modifier.height(130.dp), shape = RoundedCornerShape(20.dp),
        elevation = CardDefaults.cardElevation(4.dp),
        colors = CardDefaults.cardColors(containerColor = DashColors.CardWhite)) {
        Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(backgroundColor),
                contentAlignment = Alignment.Center) { Icon(icon, null, Modifier.size(22.dp), tint = iconTint) }
            Column {
                Text(value, fontSize = 28.sp, fontWeight = FontWeight.Bold, color = DashColors.TextPrimary)
                Text(label, fontSize = 11.sp, color = DashColors.TextSecondary, lineHeight = 14.sp)
            }
        }
    }
}

@Composable
private fun QuickActionCard(icon: ImageVector, title: String, subtitle: String,
                            accentColor: Color, onClick: (() -> Unit)? = null) {
    Card(onClick = { onClick?.invoke() }, modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp), elevation = CardDefaults.cardElevation(2.dp),
        colors = CardDefaults.cardColors(containerColor = DashColors.CardWhite)) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(accentColor.copy(alpha = 0.1f)),
                contentAlignment = Alignment.Center) { Icon(icon, null, Modifier.size(22.dp), tint = accentColor) }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = DashColors.TextPrimary)
                Text(subtitle, fontSize = 12.sp, color = DashColors.TextSecondary)
            }
            Icon(Icons.Outlined.ChevronRight, null, Modifier.size(20.dp), tint = DashColors.TextSecondary)
        }
    }
}

private fun horaMinuto(t: Long): String =
    java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date(t))

private fun fechaHora(t: Long): String =
    java.text.SimpleDateFormat("dd/MM HH:mm", java.util.Locale.getDefault()).format(java.util.Date(t))

/** Si no hay contacto reciente con el móvil del paciente, puede faltar alguna toma de otro cuidador. */
internal const val SINCRONIZACION_RECIENTE_MS = 15L * 60 * 1000

@Composable
internal fun ConflictosDosisCard(
    conflictos: List<com.alberto.medp2p_poc.data.model.ConflictoDosis>,
    pacientes: List<com.alberto.medp2p_poc.data.model.Patient>
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = DashColors.ErrorRedBg)
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.WarningAmber, null, Modifier.size(22.dp), tint = DashColors.ErrorRed)
                Spacer(Modifier.width(8.dp))
                Text("Posible sobredosificación", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = DashColors.ErrorRed)
            }
            Spacer(Modifier.height(6.dp))
            conflictos.forEach { c ->
                val paciente = pacientes.find { it.peerId == c.pacientePeerId }?.fullName ?: "Paciente"
                Text("• ${c.medicacion} ($paciente): la dosis de las ${fechaHora(c.dosisProgramada)} " +
                        "se ha registrado ${c.veces} veces.", fontSize = 13.sp, color = DashColors.TextPrimary)
            }
            Spacer(Modifier.height(6.dp))
            Text("Comprobad entre los cuidadores qué se ha administrado realmente. Quien registró una toma por error puede anularla desde el historial de tomas del paciente.",
                fontSize = 12.sp, color = DashColors.TextSecondary)
        }
    }
}

@Composable
internal fun AlertaMedicacionCard(
    alerta: com.alberto.medp2p_poc.data.model.AlertaDosis,
    patientName: String,
    ultimaSincronizacion: Long?,
    conectado: Boolean,
    onAbrir: () -> Unit,
    onSuministrada: (Float?, String?, String?) -> Unit,
    /** Resuelve el nombre de un código de barras (caché local y CIMA), para verificar la caja. */
    resolverCodigo: (suspend (String) -> String?)? = null
) {
    val pauta = alerta.pauta
    // Verificación opcional del fármaco: escanear la caja antes de darlo
    var verificacion by remember { mutableStateOf<Pair<Boolean?, String>?>(null) }
    val contexto = LocalContext.current
    val escaner = remember(contexto) {
        GmsBarcodeScanning.getClient(contexto, GmsBarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_EAN_13, Barcode.FORMAT_EAN_8, Barcode.FORMAT_UPC_A)
            .enableAutoZoom().build())
    }
    val alcance = rememberCoroutineScope()
    var showConfirmDialog by remember { mutableStateOf(false) }

    // <-- NUEVO: Estados para el formulario opcional
    var temperaturaText by remember { mutableStateOf("") }
    var notasText by remember { mutableStateOf("") }
    val posiblesSintomas = listOf("Dolor de garganta", "Dolor de cabeza", "Tos", "Afonía", "Cansancio", "Diarrea", "Vómitos")
    val sintomasSeleccionados = remember { mutableStateListOf<String>() }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        elevation = CardDefaults.cardElevation(3.dp),
        colors = CardDefaults.cardColors(containerColor = DashColors.CardWhite)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier.size(44.dp).clip(RoundedCornerShape(12.dp))
                    .background(DashColors.WarningAmberBg),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Outlined.Medication, null, Modifier.size(22.dp), tint = DashColors.WarningAmber)
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = pauta.medicacion,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = DashColors.TextPrimary
                )
                Text(
                    text = "Paciente: $patientName",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = DashColors.PrimaryBlue
                )
                Text(
                    text = "Dosis de las ${horaMinuto(alerta.dosisProgramada)}  ·  ${pauta.dosis}  ·  Cada ${pauta.intervaloHoras} h",
                    fontSize = 11.sp,
                    color = DashColors.TextSecondary
                )
                if (alerta.omitida) {
                    // Dosis anterior que nadie registró: no desaparece al llegar la siguiente
                    Text(
                        text = "⚠ No registrada (prevista el ${java.text.SimpleDateFormat("dd/MM 'a las' HH:mm",
                            java.util.Locale.getDefault()).format(java.util.Date(alerta.dosisProgramada))})",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFFC62828)
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Button(
                onClick = { onAbrir(); showConfirmDialog = true },
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                modifier = Modifier.heightIn(min = 48.dp),
                colors = ButtonDefaults.buttonColors(containerColor = DashColors.AccentMint)
            ) {
                Text("Administrada", fontSize = 14.sp, fontWeight = FontWeight.Bold)
            }
        }
    }

    if (showConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showConfirmDialog = false },
            title = {
                Text("Registrar toma", fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
            },
            // <-- NUEVO: Formulario clínico en el Dialog
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("¿Confirmar que $patientName ha tomado ${pauta.medicacion} (dosis de las " +
                        "${horaMinuto(alerta.dosisProgramada)})?", fontSize = 14.sp)

                    // Estado de sincronización: sin conexión no se puede saber si otro cuidador ya la ha dado
                    val ahora = System.currentTimeMillis()
                    val reciente = conectado && ultimaSincronizacion != null &&
                        ahora - ultimaSincronizacion < SINCRONIZACION_RECIENTE_MS
                    Text(
                        text = "Última sincronización con el móvil de $patientName: " +
                            (ultimaSincronizacion?.let { fechaHora(it) } ?: "nunca"),
                        fontSize = 12.sp,
                        color = if (reciente) DashColors.TextSecondary else DashColors.ErrorRed
                    )
                    if (!reciente) {
                        Card(colors = CardDefaults.cardColors(containerColor = DashColors.ErrorRedBg),
                            shape = RoundedCornerShape(12.dp)) {
                            Text(
                                "La información no está actualizada${if (!conectado) " (no hay conexión)" else ""}. " +
                                    "Otro cuidador podría haber administrado ya esta dosis. Antes de darla, " +
                                    "compruébalo con el resto de cuidadores o con el propio paciente.",
                                fontSize = 12.sp, color = DashColors.ErrorRed,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }
                    // Comprobar que la caja que se va a dar es la de la pauta
                    if (resolverCodigo != null) {
                        OutlinedButton(
                            onClick = {
                                escaner.startScan().addOnSuccessListener { codigo ->
                                    val raw = codigo.rawValue ?: return@addOnSuccessListener
                                    verificacion = null to "Comprobando la caja…"
                                    alcance.launch {
                                        val nombre = resolverCodigo(raw)
                                        verificacion = when {
                                            nombre == null -> null to "No se reconoce este código. Comprueba el nombre en la caja: debe ser ${pauta.medicacion}."
                                            com.alberto.medp2p_poc.data.model.VerificacionMedicamento.coincide(pauta.medicacion, nombre) ->
                                                true to "La caja coincide con la pauta ($nombre)."
                                            else -> false to "¡Atención! La caja escaneada es “$nombre” y la pauta es de “${pauta.medicacion}”. Comprueba el medicamento antes de darlo."
                                        }
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        ) { Text("Escanear la caja para comprobarla") }
                        verificacion?.let { (ok, texto) ->
                            Text(texto, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                                color = when (ok) { true -> Color(0xFF2E7D32); false -> DashColors.ErrorRed; null -> DashColors.TextSecondary })
                        }
                    }

                    Divider(color = DashColors.DividerLight, modifier = Modifier.padding(vertical = 8.dp))
                    Text("Registro clínico (opcional)", fontWeight = FontWeight.Bold, fontSize = 13.sp)

                    OutlinedTextField(
                        value = temperaturaText,
                        onValueChange = { temperaturaText = it },
                        label = { Text("Temperatura (ºC)") },
                        singleLine = true,
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    )

                    Text("Síntomas observados:", fontSize = 12.sp, color = DashColors.TextSecondary)
                    posiblesSintomas.forEach { sintoma ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().clickable {
                                if (sintomasSeleccionados.contains(sintoma)) sintomasSeleccionados.remove(sintoma)
                                else sintomasSeleccionados.add(sintoma)
                            }
                        ) {
                            Checkbox(
                                checked = sintomasSeleccionados.contains(sintoma),
                                onCheckedChange = { checked ->
                                    if (checked) sintomasSeleccionados.add(sintoma) else sintomasSeleccionados.remove(sintoma)
                                }
                            )
                            Text(sintoma, fontSize = 14.sp)
                        }
                    }

                    OutlinedTextField(
                        value = notasText,
                        onValueChange = { notasText = it },
                        label = { Text("Otras notas libres") },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val temp = temperaturaText.replace(",", ".").toFloatOrNull()
                        val sintomasFinales = if (sintomasSeleccionados.isNotEmpty()) sintomasSeleccionados.joinToString(", ") else null
                        val notasFinales = notasText.takeIf { it.isNotBlank() }
                        onSuministrada(temp, sintomasFinales, notasFinales)
                        showConfirmDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = DashColors.AccentMint),
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Confirmar y guardar", fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(
                    onClick = { showConfirmDialog = false },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Cancelar", color = DashColors.TextSecondary) }
            },
            shape = RoundedCornerShape(24.dp),
            containerColor = DashColors.CardWhite
        )
    }
}

private data class SyncCardData(val bg: Color, val tint: Color, val icon: ImageVector, val title: String, val subtitle: String)

private fun saludoSegunHora(): String {
    val hora = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
    return when { hora < 7 -> "Buenas noches,"; hora < 13 -> "Buenos días,"; hora < 20 -> "Buenas tardes,"; else -> "Buenas noches," }
}

private fun formatTimestamp(timestamp: Long): String {
    return SimpleDateFormat("HH:mm - dd/MM/yyyy", Locale.getDefault()).format(Date(timestamp))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NuevaPautaBottomSheet(
    viewModel: DashboardViewModel, // <-- Recibimos el ViewModel
    pacientes: List<com.alberto.medp2p_poc.data.model.Patient>,
    onDismiss: () -> Unit,
    onConfirm: (patientPeerId: String, medicacion: String, dosis: String, frecuencia: Int, fechaInicio: Long, fechaFin: Long) -> Unit
) {
    var selectedPatient  by remember(pacientes) { mutableStateOf(pacientes.firstOrNull()) }
    var dropdownExpanded by remember { mutableStateOf(false) }
    var medicacion       by remember { mutableStateOf("") }
    var dosis            by remember { mutableStateOf("") }
    var frecuenciaText   by remember { mutableStateOf("8") }
    var duracionDiasText by remember { mutableStateOf("") }

    // ── NUEVOS ESTADOS PARA EL ESCÁNER HÍBRIDO ──
    var isSearchingDrug by remember { mutableStateOf(false) }
    var showManualDrugDialog by remember { mutableStateOf(false) }
    var pendingBarcode by remember { mutableStateOf("") }
    var manualDrugName by remember { mutableStateOf("") }

    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    // Configuración del Escáner EXCLUSIVA para códigos de cajas de medicamentos
    val medScannerOptions = remember {
        GmsBarcodeScannerOptions.Builder()
            .setBarcodeFormats(
                Barcode.FORMAT_EAN_13,
                Barcode.FORMAT_EAN_8,
                Barcode.FORMAT_UPC_A
            )
            .enableAutoZoom()
            .build()
    }
    val medScanner = remember(context) { GmsBarcodeScanning.getClient(context, medScannerOptions) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        containerColor = DashColors.CardWhite
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text("Nueva pauta", fontSize = 20.sp,
                fontWeight = FontWeight.Bold, color = DashColors.TextPrimary)
            Text("Introduce la duración del tratamiento", fontSize = 12.sp, color = DashColors.TextSecondary)

            ExposedDropdownMenuBox(
                expanded = dropdownExpanded,
                onExpandedChange = { dropdownExpanded = !dropdownExpanded }
            ) {
                OutlinedTextField(
                    value = selectedPatient?.fullName ?: "Selecciona un paciente",
                    onValueChange = {},
                    readOnly = true,
                    label = { Text("Paciente") },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(dropdownExpanded) },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().menuAnchor()
                )
                ExposedDropdownMenu(expanded = dropdownExpanded, onDismissRequest = { dropdownExpanded = false }) {
                    pacientes.forEach { patient ->
                        DropdownMenuItem(
                            text = { Text(patient.fullName) },
                            onClick = { selectedPatient = patient; dropdownExpanded = false }
                        )
                    }
                }
            }

            // ── CAMPO DE MEDICACIÓN CON ESCÁNER ──
            OutlinedTextField(
                value = medicacion,
                onValueChange = { medicacion = it },
                label = { Text("Medicamento") },
                placeholder = { Text("Ej: Ibuprofeno o escanear caja") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
                trailingIcon = {
                    if (isSearchingDrug) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                            color = DashColors.PrimaryBlue
                        )
                    } else {
                        IconButton(onClick = {
                            medScanner.startScan()
                                .addOnSuccessListener { barcode ->
                                    val raw = barcode.rawValue
                                    if (!raw.isNullOrBlank()) {
                                        isSearchingDrug = true // Empezamos a buscar
                                        coroutineScope.launch {
                                            // Llamamos al flujo Híbrido (Caché -> API)
                                            val nombreResuelto = viewModel.procesarCodigoEscaneado(raw)
                                            isSearchingDrug = false

                                            if (nombreResuelto != null) {
                                                medicacion = nombreResuelto
                                            } else {
                                                // Fallback: No encontrado, pedimos nombre a mano
                                                pendingBarcode = raw
                                                manualDrugName = ""
                                                showManualDrugDialog = true
                                            }
                                        }
                                    }
                                }
                                .addOnFailureListener {
                                    Toast.makeText(context, "Error abriendo el escáner", Toast.LENGTH_SHORT).show()
                                }
                        }) {
                            Icon(
                                imageVector = Icons.Outlined.QrCodeScanner,
                                contentDescription = "Escanear caja de medicamento",
                                tint = DashColors.PrimaryBlue
                            )
                        }
                    }
                }
            )

            OutlinedTextField(value = dosis, onValueChange = { dosis = it },
                label = { Text("Dosis") }, placeholder = { Text("Ej: 400mg") },
                singleLine = true, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth())

            OutlinedTextField(
                value = frecuenciaText,
                onValueChange = { if (it.all(Char::isDigit) && it.length <= 2) frecuenciaText = it },
                label = { Text("Intervalo de tomas (cada X horas)") },
                singleLine = true,
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                    keyboardType = androidx.compose.ui.text.input.KeyboardType.Number
                ),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = duracionDiasText,
                onValueChange = { if (it.all(Char::isDigit) && it.length <= 3) duracionDiasText = it },
                label = { Text("Duración del tratamiento (días)") },
                placeholder = { Text("Ej: 7, 14, 30") },
                singleLine = true,
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                    keyboardType = androidx.compose.ui.text.input.KeyboardType.Number
                ),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            )

            val frecuencia   = frecuenciaText.toIntOrNull() ?: 0
            val duracionDias = duracionDiasText.toIntOrNull() ?: 0
            val formValid    = selectedPatient != null && medicacion.isNotBlank()
                    && dosis.isNotBlank() && frecuencia > 0 && duracionDias > 0

            Button(
                onClick = {
                    if (formValid) {
                        val fechaInicio = System.currentTimeMillis()
                        val fechaFin    = fechaInicio + (duracionDias * 86_400_000L)
                        onConfirm(selectedPatient!!.peerId, medicacion, dosis, frecuencia, fechaInicio, fechaFin)
                    } else {
                        Toast.makeText(context, "Falta rellenar algún campo o seleccionar el paciente", Toast.LENGTH_SHORT).show()
                    }
                },
                enabled  = !isSearchingDrug,
                modifier = Modifier.fillMaxWidth().height(52.dp),
                shape    = RoundedCornerShape(16.dp),
                colors   = ButtonDefaults.buttonColors(containerColor = DashColors.AccentMint)
            ) {
                Icon(Icons.Outlined.MedicalServices, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Crear pauta", fontWeight = FontWeight.Bold, fontSize = 15.sp)
            }
        }
    }

    // ── DIÁLOGO FALLBACK: Introducción manual del fármaco ──
    if (showManualDrugDialog) {
        AlertDialog(
            onDismissRequest = { showManualDrugDialog = false },
            title = {
                Text("Medicamento no identificado", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Código detectado: $pendingBarcode\nIntroduce el nombre comercial para asociarlo a este código en tu base de datos local:",
                        fontSize = 13.sp, color = DashColors.TextSecondary
                    )
                    OutlinedTextField(
                        value = manualDrugName,
                        onValueChange = { manualDrugName = it },
                        label = { Text("Nombre del medicamento") },
                        placeholder = { Text("Ej: Paracetamol 1g") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (manualDrugName.isNotBlank()) {
                            // Lo guardamos en SQLite y actualizamos el campo visual
                            viewModel.guardarFarmacoManual(pendingBarcode, manualDrugName.trim())
                            medicacion = manualDrugName.trim()
                            showManualDrugDialog = false
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = DashColors.PrimaryBlue)
                ) {
                    Text("Asociar y usar", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showManualDrugDialog = false }) {
                    Text("Cancelar", color = DashColors.TextSecondary)
                }
            },
            shape = RoundedCornerShape(20.dp),
            containerColor = DashColors.CardWhite
        )
    }
}