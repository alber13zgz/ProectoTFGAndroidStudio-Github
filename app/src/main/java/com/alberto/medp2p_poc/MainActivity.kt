package com.alberto.medp2p_poc

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.alberto.medp2p_poc.data.model.UserSession
import com.alberto.medp2p_poc.ui.auth.AuthScreen
import com.alberto.medp2p_poc.ui.auth.AuthUiState
import com.alberto.medp2p_poc.ui.auth.AuthViewModel
import com.alberto.medp2p_poc.ui.dashboard.DashboardViewModel
import com.alberto.medp2p_poc.ui.navigation.ClinicalAppNavigation

// Orquesta las dos fases de la app:
//   FASE 1 (acceso):  AuthViewModel → AuthScreen (contraseña → caja fuerte)
//   FASE 2 (app):     DashboardViewModel → ClinicalAppNavigation
// La red (libp2p) vive en P2PMessagingService, que arranca DashboardViewModel.
class MainActivity : ComponentActivity() {

    private val authViewModel: AuthViewModel by viewModels()
    private val dashboardViewModel: DashboardViewModel by viewModels()

    // Android 13+: los recordatorios de dosis necesitan permiso para notificar
    private val pedirNotificaciones =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { concedido ->
            Log.i("P2P_NETWORK", "Permiso de notificaciones ${if (concedido) "concedido" else "denegado"}")
        }

    private fun solicitarPermisoNotificaciones() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) pedirNotificaciones.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContent {
            MaterialTheme {
                val authState by authViewModel.uiState.collectAsStateWithLifecycle()
                var dashboardInitialized by remember { mutableStateOf(false) }
                // Última sesión: durante la animación de salida authState ya no es Authenticated
                var sesion by remember { mutableStateOf<UserSession?>(null) }

                // Inicializa el panel una vez por sesión y lo detiene al cerrarla
                LaunchedEffect(authState) {
                    when (val estado = authState) {
                        is AuthUiState.Authenticated -> if (!dashboardInitialized) {
                            sesion = estado.session
                            dashboardViewModel.initialize(estado.session)
                            dashboardInitialized = true
                            solicitarPermisoNotificaciones()
                        }
                        is AuthUiState.ShowRegistration,
                        is AuthUiState.ShowLogin -> if (dashboardInitialized) {
                            dashboardViewModel.shutdown()
                            dashboardInitialized = false
                        }
                        else -> Unit
                    }
                }

                AnimatedContent(
                    targetState = authState is AuthUiState.Authenticated && dashboardInitialized,
                    transitionSpec = {
                        (fadeIn(animationSpec = tween(600)) +
                            slideInVertically(animationSpec = tween(600), initialOffsetY = { it / 6 }))
                            .togetherWith(fadeOut(animationSpec = tween(300)))
                    },
                    label = "MainTransition"
                ) { isAuthenticated ->
                    val session = sesion
                    if (!isAuthenticated || session == null) {
                        AuthScreen(viewModel = authViewModel)
                    } else {
                        ClinicalAppNavigation(
                            userRole           = session.role,
                            userName           = session.displayName,
                            dashboardViewModel = dashboardViewModel,
                            // Primero se detiene la red y después se bloquean los datos,
                            // para que ninguna tarea de red intente usarlos ya bloqueados
                            onCerrarSesion     = {
                                dashboardViewModel.shutdown()
                                authViewModel.logout()
                            },
                            onCuentaEliminada  = { authViewModel.borrarCuentaLocal() }
                        )
                    }
                }
            }
        }
    }
}
