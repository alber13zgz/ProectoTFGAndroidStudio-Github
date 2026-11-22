package com.alberto.medp2p_poc.ui.patients.detail

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.alberto.medp2p_poc.data.db.AppDatabaseHelper.PautaSuspendida
import com.alberto.medp2p_poc.data.model.NotaClinica
import com.alberto.medp2p_poc.data.model.Patient
import com.alberto.medp2p_poc.data.model.Pauta
import com.alberto.medp2p_poc.data.model.TomaHistorial
import com.alberto.medp2p_poc.ui.dashboard.DashboardViewModel
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode

// Colores con contraste mínimo de 4,5:1 sobre blanco para el texto (WCAG 2.1 AA).
// Los tonos claros (…Bg) solo se usan como fondo.
private object DetailColors {
    val PrimaryBlue      = Color(0xFF005FB8)
    val PrimaryBlueDark  = Color(0xFF003D7A)
    val AccentMint       = Color(0xFF00796B)
    val AccentMintBg     = Color(0xFFE6FAF5)
    val SurfaceWhite     = Color(0xFFF8FAFE)
    val CardWhite        = Color(0xFFFFFFFF)
    val TextPrimary      = Color(0xFF1A1C2B)
    val TextSecondary    = Color(0xFF5F6673)
    val DividerLight     = Color(0xFFE8EDF2)
    val ErrorRed         = Color(0xFFC62828)
    val WarningAmber     = Color(0xFF92400E)
    val WarningAmberBg   = Color(0xFFFFF8E1)
    val Purple           = Color(0xFF6D28D9)
    val PurpleBg         = Color(0xFFF3EEFE)
    val BlueBg           = Color(0xFFEBF3FE)

    val AvatarPalette = listOf(
        Color(0xFF005FB8), Color(0xFF00796B), Color(0xFF6D28D9),
        Color(0xFFB45309), Color(0xFF2E7D32), Color(0xFFC62828),
        Color(0xFF0277BD), Color(0xFF6D4C41)
    )
}

@Composable
fun PantallaDetallePaciente(
    peerId: String,
    viewModel: PatientDetailViewModel,
    dashboardViewModel: DashboardViewModel,
    onBack: () -> Unit
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val owner = dashboardViewModel.currentOwnerPeerId

    // Cada cambio de datos (sincronización, pauta o toma nueva…) recarga la ficha
    val cambios by dashboardViewModel.cambios.collectAsStateWithLifecycle()
    LaunchedEffect(peerId, cambios) { viewModel.loadPatientDetail(peerId, owner) }

    when {
        state.isLoading -> {
            Box(modifier = Modifier.fillMaxSize().background(DetailColors.SurfaceWhite),
                contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = DetailColors.PrimaryBlue, strokeWidth = 3.dp)
            }
        }
        state.errorMessage != null -> ErrorState(message = state.errorMessage!!, onBack = onBack)
        state.patient != null -> {
            PatientDetailContent(
                dashboardViewModel = dashboardViewModel,
                patient            = state.patient!!,
                ownerPeerId        = owner,
                pautasActivas      = state.pautasActivas,
                pautasSuspendidas  = state.pautasSuspendidas,
                notas              = state.notas,
                tomas              = state.tomas,
                omitidas           = state.omitidas,
                onBack             = onBack,
                onAddNote          = { nota -> dashboardViewModel.enviarNota(peerId, peerId, nota) },
                onAddPauta = { medicacion, dosis, intervalo, fechaInicio, fechaFin ->
                    dashboardViewModel.crearPauta(peerId, medicacion, dosis, intervalo, fechaInicio, fechaFin)
                },
                onSuspenderPauta = { pauta, motivo -> dashboardViewModel.suspenderPauta(pauta, motivo) },
                onAnularToma = { toma, motivo ->
                    dashboardViewModel.anularToma(toma.id, peerId, toma.autorPeerId, motivo)
                }
            )
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun PatientDetailContent(
    dashboardViewModel: DashboardViewModel,
    patient: Patient,
    ownerPeerId: String,
    pautasActivas: List<Pauta>,
    pautasSuspendidas: List<PautaSuspendida>,
    notas: List<NotaClinica>,
    tomas: List<TomaHistorial>,
    omitidas: List<com.alberto.medp2p_poc.data.model.AlertaDosis>,
    onBack: () -> Unit,
    onAddNote: (String) -> Unit,
    onAddPauta: (medicacion: String, dosis: String, intervalo: Int, fechaInicio: Long, fechaFin: Long) -> Unit,
    onSuspenderPauta: (Pauta, String) -> Unit,
    onAnularToma: (TomaHistorial, String) -> Unit
) {
    val hayDuplicados = tomas.any { it.posibleDuplicado }
    val tabs = listOf(
        TabInfo("Datos",      Icons.Outlined.Person),
        TabInfo("Medicación", Icons.Outlined.MedicalServices),
        TabInfo(if (hayDuplicados) "Tomas ⚠" else "Tomas", Icons.Outlined.History),
        TabInfo("Notas",      Icons.Outlined.Description)
    )
    val pagerState     = rememberPagerState(pageCount = { tabs.size })
    val coroutineScope = rememberCoroutineScope()
    var showNuevaPautaSheet by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxSize().background(DetailColors.SurfaceWhite)) {
        PatientDetailHeader(patient = patient, onBack = onBack)

        TabRow(
            selectedTabIndex = pagerState.currentPage,
            containerColor   = DetailColors.CardWhite,
            contentColor     = DetailColors.PrimaryBlue,
            indicator = { tabPositions ->
                if (pagerState.currentPage < tabPositions.size) {
                    val pos = tabPositions[pagerState.currentPage]
                    Box(Modifier.fillMaxWidth().wrapContentSize(Alignment.BottomStart)
                        .offset(x = pos.left).width(pos.width).height(3.dp)
                        .background(color = DetailColors.PrimaryBlue,
                            shape = RoundedCornerShape(topStart = 2.dp, topEnd = 2.dp)))
                }
            },
            divider = { HorizontalDivider(color = DetailColors.DividerLight, thickness = 1.dp) }
        ) {
            tabs.forEachIndexed { index, tab ->
                val selected = pagerState.currentPage == index
                Tab(
                    selected = selected,
                    onClick  = { coroutineScope.launch { pagerState.animateScrollToPage(index) } },
                    text = {
                        Text(text = tab.title, fontSize = 13.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                            color = if (selected) DetailColors.PrimaryBlue else DetailColors.TextSecondary)
                    },
                    icon = {
                        // El texto de la pestaña ya la describe: el icono es decorativo
                        Icon(imageVector = tab.icon, contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = if (selected) DetailColors.PrimaryBlue else DetailColors.TextSecondary)
                    }
                )
            }
        }

        HorizontalPager(state = pagerState, modifier = Modifier.fillMaxSize()) { page ->
            when (page) {
                0 -> TabDatosPersonales(patient = patient)
                1 -> TabMedicaciones(
                    pautasActivas     = pautasActivas,
                    pautasSuspendidas = pautasSuspendidas,
                    onOpenNuevaPauta  = { showNuevaPautaSheet = true },
                    onSuspender       = onSuspenderPauta
                )
                2 -> TabTomas(tomas = tomas, omitidas = omitidas, ownerPeerId = ownerPeerId, onAnular = onAnularToma)
                3 -> TabNotas(notas = notas, onAddNote = onAddNote)
            }
        }

        if (showNuevaPautaSheet) {
            NuevaPautaPacienteBottomSheet(
                viewModel   = dashboardViewModel,
                patientName = patient.fullName,
                onDismiss   = { showNuevaPautaSheet = false },
                onConfirm   = { medicacion, dosis, intervalo, fechaInicio, fechaFin ->
                    onAddPauta(medicacion, dosis, intervalo, fechaInicio, fechaFin)
                    showNuevaPautaSheet = false
                }
            )
        }
    }
}

@Composable
private fun PatientDetailHeader(patient: Patient, onBack: () -> Unit) {
    val avatarColor = DetailColors.AvatarPalette[
        patient.avatarColorIndex.coerceIn(0, DetailColors.AvatarPalette.lastIndex)
    ]
    Box(
        modifier = Modifier.fillMaxWidth()
            .background(Brush.verticalGradient(listOf(DetailColors.PrimaryBlue, DetailColors.PrimaryBlueDark)))
            .padding(start = 8.dp, end = 20.dp, top = 8.dp, bottom = 20.dp)
    ) {
        Column {
            IconButton(onClick = onBack) {
                Icon(Icons.Outlined.ArrowBack, contentDescription = "Volver", tint = Color.White)
            }
            Row(modifier = Modifier.fillMaxWidth().padding(start = 12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier.size(64.dp).clip(CircleShape)
                        .background(Brush.linearGradient(listOf(avatarColor, avatarColor.copy(alpha = 0.7f)))),
                    contentAlignment = Alignment.Center
                ) {
                    Text(text = patient.initials, fontSize = 26.sp, fontWeight = FontWeight.Bold, color = Color.White)
                }
                Spacer(Modifier.width(16.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = patient.fullName, fontSize = 22.sp, fontWeight = FontWeight.Bold,
                        color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.semantics { heading() })
                    Text(text = "Vinculado el ${formatDate(patient.linkedAt)}", fontSize = 12.sp,
                        color = Color.White.copy(alpha = 0.85f))
                    if (patient.allergies.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Surface(shape = RoundedCornerShape(8.dp), color = DetailColors.ErrorRed) {
                            Row(modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Outlined.Warning, contentDescription = null,
                                    modifier = Modifier.size(13.dp), tint = Color.White)
                                Spacer(Modifier.width(4.dp))
                                Text(text = "Alergias: ${patient.allergies}", fontSize = 12.sp, color = Color.White,
                                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TabDatosPersonales(patient: Patient) {
    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Titulo("Información del paciente") }
        item { InfoCard(icon = Icons.Outlined.Person, label = "Nombre completo", value = patient.fullName, iconBg = DetailColors.BlueBg, iconTint = DetailColors.PrimaryBlue) }
        item {
            InfoCard(icon = Icons.Outlined.Warning, label = "Alergias conocidas",
                value = patient.allergies.ifBlank { "Sin alergias registradas" },
                iconBg = if (patient.allergies.isNotBlank()) DetailColors.WarningAmberBg else DetailColors.AccentMintBg,
                iconTint = if (patient.allergies.isNotBlank()) DetailColors.WarningAmber else DetailColors.AccentMint)
        }
        item { InfoCard(icon = Icons.Outlined.Notes, label = "Observaciones", value = patient.notes.ifBlank { "Sin observaciones" }, iconBg = DetailColors.PurpleBg, iconTint = DetailColors.Purple) }
        item { InfoCard(icon = Icons.Outlined.CalendarToday, label = "Fecha de vinculación", value = formatDate(patient.linkedAt), iconBg = DetailColors.BlueBg, iconTint = DetailColors.PrimaryBlue) }
        item {
            InfoCard(icon = Icons.Outlined.Sync, label = "Último contacto con su dispositivo",
                value = patient.lastSyncAt?.let { formatDateTime(it) } ?: "Todavía sin contacto",
                iconBg = DetailColors.AccentMintBg, iconTint = DetailColors.AccentMint)
        }
    }
}

@Composable
private fun Titulo(texto: String) {
    Text(text = texto, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = DetailColors.TextPrimary,
        modifier = Modifier.semantics { heading() })
}

// ══ MEDICACIÓN: pautas vigentes (se pueden suspender) y suspendidas ══
@Composable
private fun TabMedicaciones(
    pautasActivas: List<Pauta>,
    pautasSuspendidas: List<PautaSuspendida>,
    onOpenNuevaPauta: () -> Unit,
    onSuspender: (Pauta, String) -> Unit
) {
    var aSuspender by remember { mutableStateOf<Pauta?>(null) }

    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                Titulo("Medicación actual")
                FilledTonalButton(
                    onClick = onOpenNuevaPauta,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = DetailColors.PrimaryBlue.copy(alpha = 0.1f),
                        contentColor   = DetailColors.PrimaryBlue)
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Nueva pauta", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        if (pautasActivas.isEmpty()) {
            item {
                EmptyTabState(icon = Icons.Outlined.MedicalServices, message = "Sin medicación activa",
                    hint = "Las pautas que crees tú u otros cuidadores aparecerán aquí")
            }
        } else {
            items(pautasActivas, key = { it.id }) { pauta ->
                PautaActivaCard(pauta = pauta, onSuspender = { aSuspender = pauta })
            }
        }

        if (pautasSuspendidas.isNotEmpty()) {
            item {
                Spacer(Modifier.height(8.dp))
                Text("Pautas suspendidas", fontSize = 15.sp, fontWeight = FontWeight.Bold,
                    color = DetailColors.TextSecondary, modifier = Modifier.semantics { heading() })
            }
            items(pautasSuspendidas, key = { "s" + it.pauta.id }) { s -> PautaSuspendidaCard(s) }
        }
    }

    aSuspender?.let { pauta ->
        DialogoConMotivo(
            titulo = "Suspender ${pauta.medicacion}",
            explicacion = "La pauta dejará de generar dosis pendientes y recordatorios para todos los cuidadores. " +
                "Las tomas ya registradas se conservan. No se puede deshacer: si hace falta, crea una pauta nueva.",
            boton = "Suspender pauta",
            onConfirmar = { motivo -> onSuspender(pauta, motivo); aSuspender = null },
            onCancelar = { aSuspender = null }
        )
    }
}

@Composable
private fun PautaActivaCard(pauta: Pauta, onSuspender: () -> Unit) {
    val diasRestantes = ((pauta.fechaFin - System.currentTimeMillis()) / 86_400_000L).coerceAtLeast(0)
    val urgencyColor  = when {
        diasRestantes <= 2 -> DetailColors.ErrorRed
        diasRestantes <= 7 -> DetailColors.WarningAmber
        else               -> DetailColors.AccentMint
    }
    Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
        elevation = CardDefaults.cardElevation(2.dp),
        colors = CardDefaults.cardColors(containerColor = DetailColors.CardWhite)) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(modifier = Modifier.size(44.dp).clip(RoundedCornerShape(12.dp))
                    .background(urgencyColor.copy(alpha = 0.12f)), contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.Medication, null, Modifier.size(22.dp), tint = urgencyColor)
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(pauta.medicacion, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = DetailColors.TextPrimary)
                    Text("${pauta.dosis}  ·  Cada ${pauta.intervaloHoras} horas", fontSize = 13.sp, color = DetailColors.TextSecondary)
                    Spacer(Modifier.height(4.dp))
                    Text("Hasta el ${formatDate(pauta.fechaFin)}  ·  $diasRestantes días restantes",
                        fontSize = 12.sp, color = urgencyColor, fontWeight = FontWeight.Medium)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onSuspender, modifier = Modifier.heightIn(min = 48.dp)) {
                    Icon(Icons.Outlined.PauseCircle, contentDescription = null, modifier = Modifier.size(18.dp),
                        tint = DetailColors.ErrorRed)
                    Spacer(Modifier.width(6.dp))
                    Text("Suspender", color = DetailColors.ErrorRed, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun PautaSuspendidaCard(s: PautaSuspendida) {
    Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = DetailColors.SurfaceWhite)) {
        Column(Modifier.padding(14.dp)) {
            Text("${s.pauta.medicacion}  ·  ${s.pauta.dosis}", fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                color = DetailColors.TextSecondary, textDecoration = TextDecoration.LineThrough)
            Text("Suspendida el ${formatDateTime(s.suspendidaEn)}", fontSize = 12.sp, color = DetailColors.TextSecondary)
            if (s.motivo.isNotBlank()) Text("Motivo: ${s.motivo}", fontSize = 12.sp, color = DetailColors.TextPrimary)
        }
    }
}

// ══ NOTAS entre el cuidador y el paciente ══
@Composable
private fun TabNotas(notas: List<NotaClinica>, onAddNote: (String) -> Unit) {
    var noteInput   by remember { mutableStateOf("") }
    var showAddNote by remember { mutableStateOf(false) }

    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                Titulo("Notas")
                FilledTonalButton(onClick = { showAddNote = !showAddNote }, shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = DetailColors.PrimaryBlue.copy(alpha = 0.1f),
                        contentColor   = DetailColors.PrimaryBlue)) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Nota", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        if (showAddNote) {
            item {
                Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = DetailColors.PrimaryBlue.copy(alpha = 0.04f))) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        OutlinedTextField(
                            value = noteInput, onValueChange = { noteInput = it },
                            label = { Text("Nueva nota para el paciente") },
                            placeholder = { Text("Ej: Ha comido bien y no tiene fiebre") },
                            modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp),
                            minLines = 2, maxLines = 4,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = DetailColors.PrimaryBlue,
                                unfocusedBorderColor = DetailColors.DividerLight,
                                cursorColor = DetailColors.PrimaryBlue))
                        Spacer(Modifier.height(10.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { showAddNote = false; noteInput = "" }) {
                                Text("Cancelar", color = DetailColors.TextSecondary)
                            }
                            Spacer(Modifier.width(8.dp))
                            Button(onClick = { onAddNote(noteInput); noteInput = ""; showAddNote = false },
                                enabled = noteInput.isNotBlank(), shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = DetailColors.PrimaryBlue)) {
                                Text("Enviar nota", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }

        if (notas.isEmpty()) {
            item { EmptyTabState(icon = Icons.Outlined.Description, message = "Sin notas",
                hint = "Las notas que intercambies con el paciente aparecerán aquí") }
        } else {
            items(notas.reversed(), key = { it.id }) { nota -> NotaCard(nota) }
        }
    }
}

@Composable
private fun NotaCard(nota: NotaClinica) {
    val accentColor = if (nota.esMia) DetailColors.PrimaryBlue else DetailColors.AccentMint
    val autor = if (nota.esMia) "Tú" else nota.autorNombre.ifBlank { "Paciente" }
    Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        colors = CardDefaults.cardColors(containerColor = DetailColors.CardWhite)) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(accentColor))
                    Spacer(Modifier.width(8.dp))
                    Text(text = autor, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = accentColor)
                }
                Text(text = formatDateTime(nota.timestamp), fontSize = 12.sp, color = DetailColors.TextSecondary)
            }
            Spacer(Modifier.height(8.dp))
            Text(text = nota.texto, fontSize = 14.sp, color = DetailColors.TextPrimary, lineHeight = 20.sp)
        }
    }
}

// ══ HISTORIAL DE TOMAS (RF-08) ══
// Todas las dosis registradas por cualquier cuidador, la más reciente arriba.
// Si dos cuidadores registraron la misma dosis sin conexión, se conservan ambos
// registros (append-only) y aquí se avisa. Quien registró una toma por error
// puede anularla: la toma sigue en el historial, tachada, con el motivo.
@Composable
private fun TabTomas(tomas: List<TomaHistorial>, omitidas: List<com.alberto.medp2p_poc.data.model.AlertaDosis>,
                     ownerPeerId: String, onAnular: (TomaHistorial, String) -> Unit) {
    val duplicadas = tomas.count { it.posibleDuplicado }
    var aAnular by remember { mutableStateOf<TomaHistorial?>(null) }

    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { Titulo("Historial de tomas") }
        // Dosis que nadie registró: quedan a la vista en vez de desaparecer al llegar la siguiente
        if (omitidas.isNotEmpty()) {
            item {
                Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFFFFEBEE))) {
                    Column(Modifier.padding(14.dp)) {
                        Text("${omitidas.size} dosis sin registrar en los últimos 7 días",
                            fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color(0xFFB71C1C))
                        Spacer(Modifier.height(6.dp))
                        omitidas.take(10).forEach { o ->
                            Text("• ${o.pauta.medicacion} ${o.pauta.dosis} — prevista el ${formatDateTime(o.dosisProgramada)}",
                                fontSize = 13.sp, color = DetailColors.TextPrimary)
                        }
                        if (omitidas.size > 10) Text("… y ${omitidas.size - 10} más", fontSize = 13.sp,
                            color = DetailColors.TextSecondary)
                    }
                }
            }
        }
        if (duplicadas > 0) {
            item {
                Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = DetailColors.WarningAmberBg)) {
                    Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.WarningAmber, null, Modifier.size(24.dp), tint = DetailColors.WarningAmber)
                        Spacer(Modifier.width(12.dp))
                        Text(
                            "$duplicadas tomas marcadas como posible dosis duplicada: corresponden a la misma " +
                                "dosis prevista de su pauta. Comprueba con los demás cuidadores qué se administró " +
                                "y, si una se registró por error, que su autor la anule.",
                            fontSize = 13.sp, color = DetailColors.TextPrimary, lineHeight = 18.sp
                        )
                    }
                }
            }
        }
        if (tomas.isEmpty()) {
            item { EmptyTabState(icon = Icons.Outlined.History, message = "Sin tomas registradas",
                hint = "Las dosis administradas por cualquier cuidador aparecerán aquí") }
        } else {
            items(tomas, key = { it.id }) { toma ->
                TomaCard(toma = toma, puedoAnular = toma.autorPeerId == ownerPeerId && !toma.anulada,
                    onAnular = { aAnular = toma })
            }
        }
    }

    aAnular?.let { toma ->
        DialogoConMotivo(
            titulo = "Anular toma",
            explicacion = "La toma de ${toma.medicacion} del ${formatDateTime(toma.timestamp)} quedará marcada " +
                "como anulada para todos los cuidadores y la dosis volverá a figurar como pendiente. " +
                "El registro no se borra.",
            boton = "Anular toma",
            onConfirmar = { motivo -> onAnular(toma, motivo); aAnular = null },
            onCancelar = { aAnular = null }
        )
    }
}

@Composable
private fun TomaCard(toma: TomaHistorial, puedoAnular: Boolean, onAnular: () -> Unit) {
    val accent = when {
        toma.anulada -> DetailColors.TextSecondary
        toma.posibleDuplicado -> DetailColors.WarningAmber
        else -> DetailColors.AccentMint
    }
    Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        colors = CardDefaults.cardColors(containerColor = when {
            toma.anulada -> DetailColors.SurfaceWhite
            toma.posibleDuplicado -> DetailColors.WarningAmberBg
            else -> DetailColors.CardWhite
        })) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                Text("${toma.medicacion}  ·  ${toma.dosis}", fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                    color = if (toma.anulada) DetailColors.TextSecondary else DetailColors.TextPrimary,
                    textDecoration = if (toma.anulada) TextDecoration.LineThrough else null,
                    modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(formatDateTime(toma.timestamp), fontSize = 12.sp, color = DetailColors.TextSecondary)
            }
            if (toma.dosisProgramada > 0) {
                Text("Dosis prevista: ${formatDateTime(toma.dosisProgramada)}", fontSize = 12.sp,
                    color = DetailColors.TextSecondary)
            }
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(accent))
                Spacer(Modifier.width(8.dp))
                Text("Administrada por ${toma.autorNombre}", fontSize = 12.sp,
                    fontWeight = FontWeight.Medium, color = DetailColors.TextSecondary)
                if (toma.firmada) {
                    Spacer(Modifier.width(6.dp))
                    Icon(Icons.Outlined.VerifiedUser, contentDescription = "Firmada por su autor",
                        modifier = Modifier.size(14.dp), tint = DetailColors.AccentMint)
                }
            }
            val detalles = listOfNotNull(
                toma.temperatura?.let { "Temperatura: $it ºC" },
                toma.sintomas?.takeIf { it.isNotBlank() }?.let { "Síntomas: $it" },
                toma.notas?.takeIf { it.isNotBlank() }?.let { "Notas: $it" }
            )
            if (detalles.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                detalles.forEach { Text(it, fontSize = 12.sp, color = DetailColors.TextPrimary) }
            }
            when {
                toma.anulada -> {
                    Spacer(Modifier.height(6.dp))
                    Text("Anulada por su autor" + if (toma.motivoAnulacion.isNotBlank()) ": ${toma.motivoAnulacion}" else "",
                        fontSize = 12.sp, fontWeight = FontWeight.Bold, color = DetailColors.TextSecondary)
                }
                toma.posibleDuplicado -> {
                    Spacer(Modifier.height(6.dp))
                    Text("⚠ Posible dosis duplicada", fontSize = 12.sp, fontWeight = FontWeight.Bold,
                        color = DetailColors.WarningAmber)
                }
            }
            if (puedoAnular) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onAnular, modifier = Modifier.heightIn(min = 48.dp)) {
                        Icon(Icons.Outlined.Undo, contentDescription = null, modifier = Modifier.size(18.dp),
                            tint = DetailColors.ErrorRed)
                        Spacer(Modifier.width(6.dp))
                        Text("Anular", color = DetailColors.ErrorRed, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

/** Confirmación de una acción irreversible con un motivo opcional (suspender o anular). */
@Composable
private fun DialogoConMotivo(
    titulo: String, explicacion: String, boton: String,
    onConfirmar: (String) -> Unit, onCancelar: () -> Unit
) {
    var motivo by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onCancelar,
        title = { Text(titulo, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(explicacion, fontSize = 14.sp, color = DetailColors.TextPrimary)
                OutlinedTextField(value = motivo, onValueChange = { if (it.length <= 200) motivo = it },
                    label = { Text("Motivo (opcional)") }, singleLine = false, maxLines = 3,
                    modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp))
            }
        },
        confirmButton = {
            Button(onClick = { onConfirmar(motivo) },
                colors = ButtonDefaults.buttonColors(containerColor = DetailColors.ErrorRed)) { Text(boton) }
        },
        dismissButton = { TextButton(onClick = onCancelar) { Text("Cancelar") } }
    )
}

private data class TabInfo(val title: String, val icon: ImageVector)

@Composable
private fun InfoCard(icon: ImageVector, label: String, value: String, iconBg: Color, iconTint: Color) {
    Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        colors = CardDefaults.cardColors(containerColor = DetailColors.CardWhite)) {
        Row(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(modifier = Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(iconBg),
                contentAlignment = Alignment.Center) {
                Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(22.dp), tint = iconTint)
            }
            Spacer(Modifier.width(14.dp))
            Column {
                Text(text = label, fontSize = 12.sp, color = DetailColors.TextSecondary, fontWeight = FontWeight.Medium)
                Text(text = value, fontSize = 15.sp, color = DetailColors.TextPrimary, fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(top = 2.dp))
            }
        }
    }
}

@Composable
private fun EmptyTabState(icon: ImageVector, message: String, hint: String) {
    Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = DetailColors.CardWhite)) {
        Column(modifier = Modifier.fillMaxWidth().padding(40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(40.dp),
                tint = DetailColors.TextSecondary.copy(alpha = 0.5f))
            Spacer(Modifier.height(12.dp))
            Text(text = message, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = DetailColors.TextSecondary)
            Text(text = hint, fontSize = 13.sp, color = DetailColors.TextSecondary,
                textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp))
        }
    }
}

@Composable
private fun ErrorState(message: String, onBack: () -> Unit) {
    Box(modifier = Modifier.fillMaxSize().background(DetailColors.SurfaceWhite), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.Outlined.ErrorOutline, contentDescription = null, modifier = Modifier.size(48.dp), tint = DetailColors.ErrorRed)
            Spacer(Modifier.height(16.dp))
            Text(text = message, fontSize = 16.sp, color = DetailColors.TextPrimary)
            Spacer(Modifier.height(16.dp))
            Button(onClick = onBack, shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = DetailColors.PrimaryBlue)) { Text("Volver") }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NuevaPautaPacienteBottomSheet(
    viewModel: DashboardViewModel,
    patientName: String,
    onDismiss: () -> Unit,
    onConfirm: (medicacion: String, dosis: String, intervalo: Int, fechaInicio: Long, fechaFin: Long) -> Unit
) {
    var medicacion       by remember { mutableStateOf("") }
    var dosis            by remember { mutableStateOf("") }
    var intervaloText    by remember { mutableStateOf("8") }
    var duracionDiasText by remember { mutableStateOf("") }

    // ── ESTADOS DEL ESCÁNER HÍBRIDO ──
    var isSearchingDrug by remember { mutableStateOf(false) }
    var showManualDrugDialog by remember { mutableStateOf(false) }
    var pendingBarcode by remember { mutableStateOf("") }
    var manualDrugName by remember { mutableStateOf("") }

    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    // Configuración del Escáner de Códigos de Barras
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
        containerColor = DetailColors.CardWhite
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text("Nueva pauta", fontSize = 20.sp,
                fontWeight = FontWeight.Bold, color = DetailColors.TextPrimary)
            Text("Para: $patientName", fontSize = 13.sp, color = DetailColors.PrimaryBlue, fontWeight = FontWeight.SemiBold)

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
                            color = DetailColors.PrimaryBlue
                        )
                    } else {
                        IconButton(onClick = {
                            medScanner.startScan()
                                .addOnSuccessListener { barcode ->
                                    val raw = barcode.rawValue
                                    if (!raw.isNullOrBlank()) {
                                        isSearchingDrug = true
                                        coroutineScope.launch {
                                            val nombreResuelto = viewModel.procesarCodigoEscaneado(raw)
                                            isSearchingDrug = false
                                            if (nombreResuelto != null) {
                                                medicacion = nombreResuelto
                                            } else {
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
                                tint = DetailColors.PrimaryBlue
                            )
                        }
                    }
                }
            )

            OutlinedTextField(value = dosis, onValueChange = { dosis = it },
                label = { Text("Dosis") }, placeholder = { Text("Ej: 400mg") },
                singleLine = true, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth())

            OutlinedTextField(
                value = intervaloText,
                onValueChange = { if (it.all(Char::isDigit) && it.length <= 2) intervaloText = it },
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

            val intervalo    = intervaloText.toIntOrNull() ?: 0
            val duracionDias = duracionDiasText.toIntOrNull() ?: 0
            val formValid    = medicacion.isNotBlank()
                    && dosis.isNotBlank() && intervalo > 0 && duracionDias > 0

            Button(
                onClick = {
                    if (formValid) {
                        val fechaInicio = System.currentTimeMillis()
                        val fechaFin    = fechaInicio + (duracionDias * 86_400_000L)
                        onConfirm(medicacion, dosis, intervalo, fechaInicio, fechaFin)
                        Toast.makeText(context, "Pauta creada. Se enviará al paciente en cuanto haya conexión.", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(context, "Falta rellenar algún campo obligatorio", Toast.LENGTH_SHORT).show()
                    }
                },
                enabled  = !isSearchingDrug,
                modifier = Modifier.fillMaxWidth().height(52.dp),
                shape    = RoundedCornerShape(16.dp),
                colors   = ButtonDefaults.buttonColors(containerColor = DetailColors.PrimaryBlue)
            ) {
                Icon(Icons.Outlined.MedicalServices, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Crear pauta", fontWeight = FontWeight.Bold, fontSize = 15.sp)
            }
        }
    }

    // ── DIÁLOGO FALLBACK (MANUAL) ──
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
                        fontSize = 13.sp, color = DetailColors.TextSecondary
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
                            viewModel.guardarFarmacoManual(pendingBarcode, manualDrugName.trim())
                            medicacion = manualDrugName.trim()
                            showManualDrugDialog = false
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = DetailColors.PrimaryBlue)
                ) {
                    Text("Asociar y usar", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showManualDrugDialog = false }) {
                    Text("Cancelar", color = DetailColors.TextSecondary)
                }
            },
            shape = RoundedCornerShape(20.dp),
            containerColor = DetailColors.CardWhite
        )
    }
}

private fun formatDate(timestamp: Long): String =
    SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()).format(Date(timestamp))

private fun formatDateTime(timestamp: Long): String =
    SimpleDateFormat("HH:mm - dd/MM/yyyy", Locale.getDefault()).format(Date(timestamp))