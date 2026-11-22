package com.alberto.medp2p_poc.ui.profile

import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.alberto.medp2p_poc.data.medidas.RegistroMedidas
import com.alberto.medp2p_poc.data.model.UserRole
import com.alberto.medp2p_poc.ui.dashboard.DashboardViewModel

// Colores con contraste mínimo de 4,5:1 sobre blanco para el texto (WCAG 2.1 AA)
private object ProfileColors {
    val PrimaryBlue     = Color(0xFF005FB8)
    val PrimaryBlueDark = Color(0xFF003D7A)
    val AccentMint      = Color(0xFF00796B)
    val ErrorRed        = Color(0xFFC62828)
    val SurfaceWhite    = Color(0xFFF8FAFE)
    val CardWhite       = Color(0xFFFFFFFF)
    val TextPrimary     = Color(0xFF1A1C2B)
    val TextSecondary   = Color(0xFF5F6673)
    val DividerLight    = Color(0xFFE8EDF2)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileScreen(
    dashboardViewModel: DashboardViewModel,
    onBack: () -> Unit,
    onCerrarSesion: () -> Unit,
    onCuentaEliminada: () -> Unit
) {
    val data    = dashboardViewModel.dashboard.collectAsStateWithLifecycle().value
    val context = LocalContext.current
    val esPaciente = data.role == UserRole.PACIENTE

    var displayName      by remember(data.displayName) { mutableStateOf(data.displayName) }
    var selectedImageUri by remember { mutableStateOf<Uri?>(null) }
    var saved            by remember { mutableStateOf(false) }
    var allergies        by remember(data.ownerPeerId) { mutableStateOf("") }
    var showDeleteAccountDialog by remember { mutableStateOf(false) }
    var borrando by remember { mutableStateOf(false) }

    LaunchedEffect(data.ownerPeerId) {
        if (esPaciente) allergies = dashboardViewModel.getOwnAllergies()
    }

    val persistedBitmap = remember(data.photoUri) {
        if (data.photoUri.isNotBlank())
            try { BitmapFactory.decodeFile(data.photoUri) } catch (e: Exception) { null }
        else null
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? -> selectedImageUri = uri; saved = false }

    val displayBitmap = remember(selectedImageUri, persistedBitmap) {
        if (selectedImageUri != null) {
            try {
                context.contentResolver.openInputStream(selectedImageUri!!)?.use { BitmapFactory.decodeStream(it) }
            } catch (e: Exception) { persistedBitmap }
        } else persistedBitmap
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Mi perfil", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.Filled.ArrowBack, "Volver") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = ProfileColors.SurfaceWhite)
            )
        },
        containerColor = ProfileColors.SurfaceWhite
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding)
                .verticalScroll(rememberScrollState()).padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // ══ FOTO ══
            Box(modifier = Modifier.size(120.dp), contentAlignment = Alignment.Center) {
                if (displayBitmap != null) {
                    Image(bitmap = displayBitmap.asImageBitmap(), contentDescription = "Foto de perfil",
                        modifier = Modifier.fillMaxSize().clip(CircleShape), contentScale = ContentScale.Crop)
                } else {
                    val initials = displayName.split(" ").take(2)
                        .mapNotNull { it.firstOrNull()?.uppercase() }.joinToString("")
                    Box(modifier = Modifier.fillMaxSize().clip(CircleShape)
                        .background(Brush.linearGradient(listOf(ProfileColors.PrimaryBlue, ProfileColors.PrimaryBlueDark))),
                        contentAlignment = Alignment.Center) {
                        Text(initials.ifBlank { "?" }, fontSize = 40.sp, fontWeight = FontWeight.Bold, color = Color.White)
                    }
                }
                FilledIconButton(
                    onClick = { photoPickerLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    modifier = Modifier.align(Alignment.BottomEnd).size(48.dp),
                    colors = IconButtonDefaults.filledIconButtonColors(containerColor = ProfileColors.AccentMint)
                ) {
                    Icon(Icons.Outlined.CameraAlt, contentDescription = "Cambiar foto de perfil",
                        modifier = Modifier.size(20.dp), tint = Color.White)
                }
            }
            Spacer(Modifier.height(28.dp))

            // ══ INFORMACIÓN PERSONAL ══
            Seccion("Información personal") {
                OutlinedTextField(
                    value = displayName, onValueChange = { displayName = it; saved = false },
                    label = { Text("Nombre") },
                    leadingIcon = { Icon(Icons.Outlined.Person, null, tint = ProfileColors.PrimaryBlue) },
                    singleLine = true, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth())
                if (esPaciente) {
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = allergies, onValueChange = { allergies = it; saved = false },
                        label = { Text("Alergias") },
                        placeholder = { Text("Ej: penicilina, látex…") },
                        leadingIcon = { Icon(Icons.Outlined.Warning, null, tint = ProfileColors.PrimaryBlue) },
                        singleLine = false, maxLines = 3, shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth())
                }
                Spacer(Modifier.height(16.dp))
                Button(
                    onClick = {
                        val finalPhotoUri = if (selectedImageUri != null)
                            dashboardViewModel.copyPhotoToPrivateDir(context, selectedImageUri.toString())
                        else data.photoUri
                        dashboardViewModel.updateProfile(displayName, finalPhotoUri)
                        if (esPaciente) dashboardViewModel.updateOwnAllergies(allergies)
                        saved = true
                    },
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    shape    = RoundedCornerShape(16.dp),
                    colors   = ButtonDefaults.buttonColors(containerColor = ProfileColors.PrimaryBlue)
                ) {
                    Icon(Icons.Outlined.Save, null, Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Text("Guardar cambios", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }
                if (saved) {
                    Spacer(Modifier.height(8.dp))
                    Text("Perfil actualizado", fontSize = 14.sp, color = ProfileColors.AccentMint, fontWeight = FontWeight.Medium)
                }
            }
            Spacer(Modifier.height(16.dp))

            // ══ IDENTIDAD Y SEGURIDAD ══
            Seccion("Identidad y seguridad") {
                Text("Rol: ${data.role.displayLabel}", fontSize = 14.sp, color = ProfileColors.PrimaryBlue,
                    fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(4.dp))
                Text("Identificador del dispositivo (PeerId):", fontSize = 12.sp, color = ProfileColors.TextSecondary)
                Text(data.ownerPeerId, fontSize = 12.sp, color = ProfileColors.TextSecondary)
                Spacer(Modifier.height(12.dp))
                // Renovación manual de la clave de cifrado (si se sospecha que el móvil está comprometido)
                var resultadoClave by remember { mutableStateOf<String?>(null) }
                OutlinedButton(
                    onClick  = {
                        resultadoClave = "Renovando la clave…"
                        dashboardViewModel.rotarClaveCifrado { resultadoClave = it }
                    },
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    shape    = RoundedCornerShape(16.dp)
                ) {
                    Icon(Icons.Outlined.VpnKey, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Renovar clave de cifrado", fontWeight = FontWeight.Bold)
                }
                resultadoClave?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(it, fontSize = 14.sp, color = ProfileColors.PrimaryBlue)
                }
            }
            Spacer(Modifier.height(16.dp))

            // ══ MEDICIONES (validación del TFG) ══
            SeccionMedidas(dashboardViewModel)
            Spacer(Modifier.height(16.dp))

            // ══ SESIÓN Y CUENTA ══
            OutlinedButton(
                onClick  = onCerrarSesion,
                modifier = Modifier.fillMaxWidth().height(52.dp),
                shape    = RoundedCornerShape(16.dp)
            ) {
                Icon(Icons.Outlined.Logout, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Cerrar sesión", fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(12.dp))
            OutlinedButton(
                onClick  = { showDeleteAccountDialog = true },
                enabled  = !borrando,
                modifier = Modifier.fillMaxWidth().height(52.dp),
                shape    = RoundedCornerShape(16.dp),
                colors   = ButtonDefaults.outlinedButtonColors(contentColor = ProfileColors.ErrorRed),
                border   = BorderStroke(1.dp, ProfileColors.ErrorRed)
            ) {
                Icon(Icons.Outlined.DeleteForever, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(if (borrando) "Eliminando…" else "Eliminar mi cuenta", fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(32.dp))
        }
    }

    if (showDeleteAccountDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteAccountDialog = false },
            icon = { Icon(Icons.Outlined.Warning, null, Modifier.size(26.dp), tint = ProfileColors.ErrorRed) },
            title = {
                Text("Eliminar cuenta", fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
            },
            text = {
                Text(
                    "Se borrarán de este móvil tu identidad, tus claves y todos los datos de pautas y tomas. " +
                        (if (esPaciente) "Tus cuidadores conectados recibirán un aviso y dejarán de recibir tus datos. "
                         else "Tus pacientes conectados recibirán un aviso de que dejas de atenderlos. ") +
                        "Los datos que ya estén en otros móviles no se pueden borrar desde aquí. No se puede deshacer.",
                    fontSize = 14.sp, lineHeight = 20.sp, color = ProfileColors.TextPrimary
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteAccountDialog = false
                        borrando = true
                        dashboardViewModel.eliminarCuenta { onCuentaEliminada() }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = ProfileColors.ErrorRed),
                    shape  = RoundedCornerShape(12.dp)
                ) { Text("Sí, eliminar", fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteAccountDialog = false }) { Text("Cancelar") }
            },
            shape = RoundedCornerShape(24.dp)
        )
    }
}

@Composable
private fun Seccion(titulo: String, contenido: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp),
        elevation = CardDefaults.cardElevation(2.dp),
        colors = CardDefaults.cardColors(containerColor = ProfileColors.CardWhite)) {
        Column(Modifier.padding(20.dp)) {
            Text(titulo, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = ProfileColors.TextPrimary,
                modifier = Modifier.padding(bottom = 12.dp).semantics { heading() })
            contenido()
        }
    }
}

/**
 * Resumen de las mediciones de rendimiento (mediana, p95 y máximo) y
 * exportación del CSV completo para analizarlo en el capítulo de validación.
 */
@Composable
private fun SeccionMedidas(dashboardViewModel: DashboardViewModel) {
    val context = LocalContext.current
    val cambios by dashboardViewModel.cambios.collectAsStateWithLifecycle()
    var resumen by remember { mutableStateOf(emptyList<RegistroMedidas.Resumen>()) }
    var version by remember { mutableIntStateOf(0) }
    LaunchedEffect(cambios, version) { resumen = dashboardViewModel.resumenMedidas() }

    Seccion("Mediciones de rendimiento") {
        if (resumen.isEmpty()) {
            Text("Todavía no hay mediciones. Se registran solas al enviar y recibir datos.",
                fontSize = 14.sp, color = ProfileColors.TextSecondary)
        } else {
            resumen.forEach { r ->
                val nombre = when (r.medida) {
                    RegistroMedidas.IDA_Y_VUELTA -> "Envío y acuse"
                    RegistroMedidas.REPLICACION  -> "Replicación entre cuidadores"
                    RegistroMedidas.VACIADO_COLA -> "Vaciado de la cola al reconectar"
                    RegistroMedidas.SERIE_PING   -> "Serie de PING (medición)"
                    else -> r.medida
                }
                Text(nombre, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = ProfileColors.TextPrimary)
                Text("${r.n} medidas · mín. ${r.min} · mediana ${r.mediana}" +
                    (r.p95?.let { " · p95 $it" } ?: "") + " · máx. ${r.max} ms",
                    fontSize = 13.sp, color = ProfileColors.TextSecondary)
                Spacer(Modifier.height(8.dp))
            }
        }
        // Depuración: genera muestras suficientes para un percentil 95 válido
        var progreso by remember { mutableStateOf<String?>(null) }
        OutlinedButton(
            onClick = {
                progreso = "Enviando PING 0/100…"
                dashboardViewModel.medirSeriePing(100,
                    alAvanzar = { i -> progreso = "Enviando PING $i/100…" },
                    alTerminar = { msg -> progreso = msg; version++ })
            },
            enabled = progreso?.startsWith("Enviando") != true,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
        ) { Text("Medir 100 PING") }
        progreso?.let { Text(it, fontSize = 13.sp, color = ProfileColors.TextSecondary) }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(
                onClick = {
                    val f = dashboardViewModel.ficheroMedidas()
                    if (!f.exists()) return@OutlinedButton
                    val uri = FileProvider.getUriForFile(context, "${context.packageName}.ficheros", f)
                    val enviar = Intent(Intent.ACTION_SEND).apply {
                        type = "text/csv"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(Intent.createChooser(enviar, "Exportar mediciones"))
                },
                enabled = resumen.isNotEmpty(),
                modifier = Modifier.weight(1f).heightIn(min = 48.dp)
            ) { Text("Exportar CSV") }
            TextButton(
                onClick = { dashboardViewModel.borrarMedidas(); version++ },
                enabled = resumen.isNotEmpty(),
                modifier = Modifier.heightIn(min = 48.dp)
            ) { Text("Borrar", color = ProfileColors.ErrorRed) }
        }
    }
}

