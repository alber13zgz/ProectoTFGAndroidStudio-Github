package com.alberto.medp2p_poc.ui.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PantallaAlertasPendientes(
    viewModel: DashboardViewModel,
    onBack: () -> Unit
) {
    val alertas by viewModel.alertasPendientes.collectAsStateWithLifecycle()
    val data by viewModel.dashboard.collectAsStateWithLifecycle()
    // 1. Recogemos la lista de pacientes para poder buscar sus nombres
    val pacientes by viewModel.pacientes.collectAsStateWithLifecycle()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Dosis pendientes", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Outlined.ArrowBack, contentDescription = "Volver")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color(0xFFF8FAFE))
            )
        },
        containerColor = Color(0xFFF8FAFE)
    ) { padding ->
        if (alertas.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Outlined.CheckCircle, null,
                        Modifier.size(56.dp), tint = Color(0xFF00796B))
                    Spacer(Modifier.height(16.dp))
                    Text("Todo al día", fontSize = 20.sp,
                        fontWeight = FontWeight.Bold, color = Color(0xFF1A1C2B))
                    Text("No hay ninguna dosis pendiente ahora mismo",
                        fontSize = 14.sp, color = Color(0xFF5F6673),
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .padding(horizontal = 32.dp)
                            .padding(top = 8.dp))
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item {
                    Text(
                        if (alertas.size == 1) "1 dosis pendiente" else "${alertas.size} dosis pendientes",
                        fontSize = 13.sp,
                        color = Color(0xFF5F6673),
                        modifier = Modifier.padding(bottom = 4.dp)
                    )
                }
                items(alertas, key = { it.pauta.id + it.dosisProgramada }) { alerta ->
                    // 2. Buscamos el nombre del paciente asociado al peerId de la pauta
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
                }
            }
        }
    }
}