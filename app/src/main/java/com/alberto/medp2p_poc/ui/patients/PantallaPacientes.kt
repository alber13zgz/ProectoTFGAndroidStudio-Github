package com.alberto.medp2p_poc.ui.patients

import com.alberto.medp2p_poc.ui.nfc.LectorNfcDialog
import com.alberto.medp2p_poc.ui.nfc.tieneNfc
import android.widget.Toast
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.alberto.medp2p_poc.data.model.Patient
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.ui.platform.LocalContext
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning

private object PatColors {
    val PrimaryBlue     = Color(0xFF005FB8)
    val PrimaryBlueDark = Color(0xFF003D7A)
    val AccentMint      = Color(0xFF00796B)
    val SurfaceWhite    = Color(0xFFF8FAFE)
    val CardWhite       = Color(0xFFFFFFFF)
    val TextPrimary     = Color(0xFF1A1C2B)
    val TextSecondary   = Color(0xFF5F6673)
    val DividerLight    = Color(0xFFE8EDF2)
    val ErrorRed        = Color(0xFFC62828)
    val FavoriteGold    = Color(0xFFB45309)

    val AvatarPalette = listOf(
        Color(0xFF005FB8), Color(0xFF00796B), Color(0xFF6D28D9),
        Color(0xFFB45309), Color(0xFF2E7D32), Color(0xFFC62828),
        Color(0xFF0277BD), Color(0xFF6D4C41),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PantallaPacientes(
    viewModel: PatientsViewModel,
    onPacienteSeleccionado: (peerId: String) -> Unit,
    // La vinculación necesita red (código de un solo uso + ACK firmado del
    // paciente), así que la ejecuta DashboardViewModel, que tiene el nodo P2P
    onLinkPatient: (name: String, pairingCode: String, allergies: String) -> Unit,
    // Desvincular también necesita red: avisa al paciente para que revoque al cuidador
    onUnlinkPatient: (patientId: String, patientPeerId: String) -> Unit,
    onBack: () -> Unit = {}
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var showLinkDialog by remember { mutableStateOf(false) }
    var showNfcDialog  by remember { mutableStateOf(false) }
    var fabExpanded    by remember { mutableStateOf(false) }

    val context = LocalContext.current
    var scannedPeerId by remember { mutableStateOf("") }

    val scannerOptions = remember {
        GmsBarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
            .enableAutoZoom()
            .build()
    }
    val scanner = remember(context) { GmsBarcodeScanning.getClient(context, scannerOptions) }

    LaunchedEffect(Unit) { viewModel.loadPatients() }

    if (showNfcDialog) {
        LectorNfcDialog(
            onCodigo = { codigo -> showNfcDialog = false; scannedPeerId = codigo; showLinkDialog = true },
            onDismiss = { showNfcDialog = false }
        )
    }

    Scaffold(
        /*topBar = {
            TopAppBar(
                title = //{ Text("Mis Pacientes", fontWeight = FontWeight.Bold) } // ,
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Outlined.ArrowBack, contentDescription = "Volver")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = PatColors.SurfaceWhite)
            )
        },*/
        topBar = {
            TopAppBar(
                title = { }, // Lo dejamos vacío para no duplicar el de tu cabecera azul
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.Outlined.ArrowBack,
                            contentDescription = "Volver",
                            tint = Color.White // Ponemos la flecha en blanco para que contraste
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = PatColors.PrimaryBlue // Mismo azul que el inicio de tu gradiente
                )
            )
        },
        floatingActionButton = {
            Column(horizontalAlignment = Alignment.End) {
                AnimatedVisibility(visible = fabExpanded) {
                    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SmallFloatingActionButton(
                            onClick = {
                                fabExpanded = false
                                scannedPeerId = ""
                                showLinkDialog = true
                            },
                            containerColor = PatColors.PrimaryBlue,
                            contentColor   = Color.White
                        ) {
                            Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Outlined.Edit, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Añadir manualmente", fontSize = 13.sp)
                            }
                        }
                        if (tieneNfc(context)) {
                            SmallFloatingActionButton(
                                onClick = { fabExpanded = false; showNfcDialog = true },
                                containerColor = PatColors.PrimaryBlue,
                                contentColor   = Color.White
                            ) {
                                Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Outlined.Nfc, null, Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Acercar móviles (NFC)", fontSize = 13.sp)
                                }
                            }
                        }
                        SmallFloatingActionButton(
                            onClick = {
                                fabExpanded = false
                                scanner.startScan()
                                    .addOnSuccessListener { barcode ->
                                        val raw = barcode.rawValue
                                        if (!raw.isNullOrBlank()) {
                                            scannedPeerId = raw
                                            showLinkDialog = true
                                        } else {
                                            Toast.makeText(context, "QR no válido", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                    .addOnFailureListener {
                                        Toast.makeText(context, "Escaneo cancelado", Toast.LENGTH_SHORT).show()
                                    }
                            },
                            containerColor = PatColors.PrimaryBlue,
                            contentColor   = Color.White
                        ) {
                            Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Outlined.QrCodeScanner, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Escanear QR", fontSize = 13.sp)
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                    }
                }
                ExtendedFloatingActionButton(
                    onClick        = { fabExpanded = !fabExpanded },
                    containerColor = PatColors.PrimaryBlue,
                    contentColor   = Color.White,
                    shape          = RoundedCornerShape(16.dp)
                ) {
                    Icon(if (fabExpanded) Icons.Outlined.Close else Icons.Outlined.PersonAdd, null)
                    Spacer(Modifier.width(8.dp))
                    Text("Vincular", fontWeight = FontWeight.Bold)
                }
            }
        },
        containerColor = PatColors.SurfaceWhite
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            PatientListHeader(
                totalCount             = state.totalCount,
                filteredCount          = state.patients.size,
                searchQuery            = state.searchQuery,
                filterFavorites        = state.filterFavorites,
                onSearchChange         = { viewModel.updateSearchQuery(it) },
                onToggleFavoriteFilter = { viewModel.toggleFavoriteFilter() }
            )

            when {
                state.isLoading -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = PatColors.PrimaryBlue, strokeWidth = 3.dp)
                    }
                }
                state.patients.isEmpty() && state.searchQuery.isNotEmpty() -> {
                    EmptySearchState(query = state.searchQuery)
                }
                state.patients.isEmpty() -> {
                    EmptyPatientsState()
                }
                else -> {
                    PatientList(
                        patients         = state.patients,
                        onSelect         = { onPacienteSeleccionado(it.peerId) },
                        onToggleFavorite = { viewModel.toggleFavorite(it.id) },
                        onDelete         = { onUnlinkPatient(it.id, it.peerId) }
                    )
                }
            }
        }
    }

    if (showLinkDialog) {
        LinkPatientDialog(
            initialPeerId = scannedPeerId,
            onDismiss = {
                showLinkDialog = false
                scannedPeerId  = ""
            },
            onConfirm = { name, peerId, allergies ->
                onLinkPatient(name, peerId, allergies)
                showLinkDialog = false
                scannedPeerId  = ""
            }
        )
    }
}

@Composable
private fun PatientListHeader(
    totalCount: Int, filteredCount: Int, searchQuery: String,
    filterFavorites: Boolean,
    onSearchChange: (String) -> Unit,
    onToggleFavoriteFilter: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(colors = listOf(PatColors.PrimaryBlue, PatColors.PrimaryBlueDark)))
            .padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 20.dp)
    ) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically) {
            Column {
                Text("Mis pacientes", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Color.White)
                Text(
                    "$totalCount vinculados" + if (searchQuery.isNotEmpty()) " · $filteredCount resultados" else "",
                    fontSize = 13.sp, color = Color.White.copy(alpha = 0.7f)
                )
            }
            FilledIconToggleButton(
                checked          = filterFavorites,
                onCheckedChange  = { onToggleFavoriteFilter() },
                shape            = RoundedCornerShape(12.dp),
                colors           = IconButtonDefaults.filledIconToggleButtonColors(
                    checkedContainerColor = PatColors.FavoriteGold.copy(alpha = 0.25f),
                    containerColor        = Color.White.copy(alpha = 0.1f)
                )
            ) {
                Icon(
                    imageVector        = if (filterFavorites) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                    contentDescription = "Filtrar favoritos",
                    tint               = if (filterFavorites) PatColors.FavoriteGold else Color.White.copy(alpha = 0.7f),
                    modifier           = Modifier.size(20.dp)
                )
            }
        }
        Spacer(modifier = Modifier.height(16.dp))
        OutlinedTextField(
            value       = searchQuery,
            onValueChange = onSearchChange,
            placeholder = { Text("Buscar por nombre o alergia…", color = Color.White.copy(alpha = 0.8f), fontSize = 14.sp) },
            leadingIcon = { Icon(Icons.Outlined.Search, null, tint = Color.White.copy(alpha = 0.7f)) },
            trailingIcon = {
                if (searchQuery.isNotEmpty()) {
                    IconButton(onClick = { onSearchChange("") }) {
                        Icon(Icons.Outlined.Close, "Limpiar", tint = Color.White.copy(alpha = 0.7f))
                    }
                }
            },
            singleLine = true,
            shape      = RoundedCornerShape(16.dp),
            modifier   = Modifier.fillMaxWidth(),
            colors     = OutlinedTextFieldDefaults.colors(
                focusedBorderColor      = Color.White.copy(alpha = 0.4f),
                unfocusedBorderColor    = Color.White.copy(alpha = 0.2f),
                cursorColor             = Color.White,
                focusedTextColor        = Color.White,
                unfocusedTextColor      = Color.White,
                focusedContainerColor   = Color.White.copy(alpha = 0.08f),
                unfocusedContainerColor = Color.White.copy(alpha = 0.05f)
            )
        )
    }
}

@Composable
private fun PatientList(
    patients: List<Patient>,
    onSelect: (Patient) -> Unit,
    onToggleFavorite: (Patient) -> Unit,
    onDelete: (Patient) -> Unit
) {
    LazyColumn(
        modifier        = Modifier.fillMaxSize(),
        contentPadding  = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        items(items = patients, key = { it.id }) { patient ->
            PatientCard(
                patient          = patient,
                onSelect         = { onSelect(patient) },
                onToggleFavorite = { onToggleFavorite(patient) },
                onDelete         = { onDelete(patient) }
            )
        }
        item { Spacer(modifier = Modifier.height(80.dp)) }
    }
}

@Composable
private fun PatientCard(
    patient: Patient,
    onSelect: () -> Unit,
    onToggleFavorite: () -> Unit,
    onDelete: () -> Unit
) {
    var showDeleteConfirm by remember { mutableStateOf(false) }
    val avatarColor = PatColors.AvatarPalette[
        patient.avatarColorIndex.coerceIn(0, PatColors.AvatarPalette.lastIndex)
    ]

    // ── Foto del paciente: real si existe, iniciales si no ──
    val patientBitmap = remember(patient.photoUri) {
        if (patient.photoUri.isNotBlank())
            try { android.graphics.BitmapFactory.decodeFile(patient.photoUri) }
            catch (e: Exception) { null }
        else null
    }

    Card(
        onClick    = onSelect,
        modifier   = Modifier.fillMaxWidth(),
        shape      = RoundedCornerShape(20.dp),
        elevation  = CardDefaults.cardElevation(defaultElevation = 3.dp),
        colors     = CardDefaults.cardColors(containerColor = PatColors.CardWhite)
    ) {
        Row(
            modifier          = Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Avatar: foto real o iniciales
            Box(
                modifier = Modifier.size(52.dp).clip(CircleShape)
                    .background(Brush.linearGradient(listOf(avatarColor, avatarColor.copy(alpha = 0.7f)))),
                contentAlignment = Alignment.Center
            ) {
                if (patientBitmap != null) {
                    Image(
                        bitmap             = patientBitmap.asImageBitmap(),
                        contentDescription = null,
                        modifier           = Modifier.fillMaxSize(),
                        contentScale       = ContentScale.Crop
                    )
                } else {
                    Text(
                        text       = patient.initials,
                        fontSize   = 20.sp,
                        fontWeight = FontWeight.Bold,
                        color      = Color.White
                    )
                }
            }

            Spacer(modifier = Modifier.width(14.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text       = patient.fullName,
                        fontSize   = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color      = PatColors.TextPrimary,
                        maxLines   = 1,
                        overflow   = TextOverflow.Ellipsis,
                        modifier   = Modifier.weight(1f, fill = false)
                    )
                    if (patient.isFavorite) {
                        Spacer(Modifier.width(6.dp))
                        Icon(Icons.Filled.Favorite, "Favorito",
                            modifier = Modifier.size(14.dp), tint = PatColors.FavoriteGold)
                    }
                }
                Spacer(modifier = Modifier.height(2.dp))
                if (patient.allergies.isNotBlank()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Warning, null,
                            modifier = Modifier.size(13.dp), tint = PatColors.ErrorRed)
                        Spacer(Modifier.width(4.dp))
                        Text(text = patient.allergies, fontSize = 12.sp,
                            color = PatColors.ErrorRed,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Text(
                    text     = if (patient.pendiente) "Pendiente de que el paciente acepte en su móvil"
                               else "Vinculado el ${formatDate(patient.linkedAt)}",
                    fontSize = 11.sp,
                    color    = if (patient.pendiente) PatColors.ErrorRed else PatColors.TextSecondary,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }

            // Botones de 48 dp: tamaño mínimo de objetivo táctil recomendado por Android
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                IconButton(onClick = onToggleFavorite, modifier = Modifier.size(48.dp)) {
                    Icon(
                        imageVector        = if (patient.isFavorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                        contentDescription = if (patient.isFavorite) "Quitar de favoritos" else "Marcar como favorito",
                        modifier           = Modifier.size(20.dp),
                        tint               = if (patient.isFavorite) PatColors.FavoriteGold else PatColors.TextSecondary
                    )
                }
                // Icono con texto: en el test SUS el icono solo no se encontraba
                TextButton(onClick = { showDeleteConfirm = true }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Icon(Icons.Outlined.PersonRemove, contentDescription = null,
                        modifier = Modifier.size(18.dp), tint = PatColors.ErrorRed)
                    Spacer(Modifier.width(4.dp))
                    Text("Desvincular", fontSize = 13.sp, color = PatColors.ErrorRed)
                }
            }
        }
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            icon = { Icon(Icons.Outlined.Warning, null, tint = PatColors.ErrorRed) },
            title = { Text("Desvincular paciente", fontWeight = FontWeight.Bold) },
            text  = { Text("Dejarás de atender a este paciente: se borra de tu lista junto con sus pautas, tomas y notas de este móvil, y su móvil dejará de aceptar tus registros en cuanto reciba el aviso. Su historial se conserva en el móvil del paciente.",
                fontSize = 14.sp, color = PatColors.TextSecondary) },
            confirmButton = {
                Button(onClick = { onDelete(); showDeleteConfirm = false },
                    colors = ButtonDefaults.buttonColors(containerColor = PatColors.ErrorRed),
                    shape  = RoundedCornerShape(12.dp)) { Text("Desvincular") }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) { Text("Cancelar") }
            },
            shape = RoundedCornerShape(24.dp)
        )
    }
}

@Composable
private fun LinkPatientDialog(
    initialPeerId: String = "",
    onDismiss: () -> Unit,
    onConfirm: (name: String, peerId: String, allergies: String) -> Unit
) {
    var name     by remember { mutableStateOf("") }
    var code     by remember(initialPeerId) { mutableStateOf(initialPeerId) }
    var allergies by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Box(modifier = Modifier.size(48.dp).clip(RoundedCornerShape(14.dp))
                .background(PatColors.PrimaryBlue.copy(alpha = 0.1f)),
                contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.PersonAdd, null, tint = PatColors.PrimaryBlue, modifier = Modifier.size(24.dp))
            }
        },
        title = { Text("Vincular nuevo paciente", fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Introduce los datos del paciente. El código de vinculación aparece en su móvil al pulsar «Compartir mi código».",
                    fontSize = 13.sp, color = PatColors.TextSecondary,
                    textAlign = TextAlign.Center, lineHeight = 18.sp)
                OutlinedTextField(value = name, onValueChange = { name = it },
                    label = { Text("Nombre completo") }, placeholder = { Text("Ej: Juan García Pérez") },
                    leadingIcon = { Icon(Icons.Outlined.Person, null, tint = PatColors.PrimaryBlue, modifier = Modifier.size(20.dp)) },
                    singleLine = true, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth(),
                    colors = dialogTextFieldColors())
                OutlinedTextField(value = code, onValueChange = { code = it },
                    label = { Text("Código de vinculación") }, placeholder = { Text("Escanea o pega el código") },
                    leadingIcon = { Icon(Icons.Outlined.QrCodeScanner, null, tint = PatColors.PrimaryBlue, modifier = Modifier.size(20.dp)) },
                    singleLine = true, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth(),
                    colors = dialogTextFieldColors())
                OutlinedTextField(value = allergies, onValueChange = { allergies = it },
                    label = { Text("Alergias conocidas (opcional)") }, placeholder = { Text("Ej: penicilina, ibuprofeno") },
                    leadingIcon = { Icon(Icons.Outlined.Warning, null, tint = PatColors.ErrorRed.copy(alpha = 0.6f), modifier = Modifier.size(20.dp)) },
                    singleLine = true, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth(),
                    colors = dialogTextFieldColors())
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(name, code, allergies) },
                enabled = name.isNotBlank() && code.isNotBlank(),
                shape   = RoundedCornerShape(12.dp),
                colors  = ButtonDefaults.buttonColors(
                    containerColor        = PatColors.PrimaryBlue,
                    disabledContainerColor = PatColors.PrimaryBlue.copy(alpha = 0.3f)),
                modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Outlined.Link, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Vincular paciente", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) {
                Text("Cancelar", color = PatColors.TextSecondary)
            }
        },
        shape          = RoundedCornerShape(24.dp),
        containerColor = PatColors.CardWhite
    )
}

@Composable
private fun EmptyPatientsState() {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(40.dp)) {
            Box(modifier = Modifier.size(80.dp).clip(CircleShape)
                .background(PatColors.PrimaryBlue.copy(alpha = 0.08f)),
                contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.People, null, modifier = Modifier.size(40.dp),
                    tint = PatColors.PrimaryBlue.copy(alpha = 0.4f))
            }
            Spacer(Modifier.height(20.dp))
            Text("Sin pacientes vinculados", fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold, color = PatColors.TextPrimary)
            Spacer(Modifier.height(8.dp))
            Text("Pulsa el botón Vincular para añadir a tu primer paciente",
                fontSize = 14.sp, color = PatColors.TextSecondary,
                textAlign = TextAlign.Center, lineHeight = 20.sp)
        }
    }
}

@Composable
private fun EmptySearchState(query: String) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(40.dp)) {
            Icon(Icons.Outlined.SearchOff, null, modifier = Modifier.size(48.dp), tint = PatColors.DividerLight)
            Spacer(Modifier.height(16.dp))
            Text("Sin resultados para: $query", fontSize = 16.sp,
                fontWeight = FontWeight.Medium, color = PatColors.TextPrimary, textAlign = TextAlign.Center)
            Text("Prueba con otro nombre o revisa los filtros", fontSize = 13.sp,
                color = PatColors.TextSecondary, modifier = Modifier.padding(top = 4.dp))
        }
    }
}

@Composable
private fun dialogTextFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor      = PatColors.PrimaryBlue,
    unfocusedBorderColor    = PatColors.DividerLight,
    focusedLabelColor       = PatColors.PrimaryBlue,
    unfocusedLabelColor     = PatColors.TextSecondary,
    cursorColor             = PatColors.PrimaryBlue,
    focusedContainerColor   = Color.Transparent,
    unfocusedContainerColor = PatColors.SurfaceWhite.copy(alpha = 0.5f)
)

private fun formatDate(timestamp: Long): String =
    SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()).format(Date(timestamp))