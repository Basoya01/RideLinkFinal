package com.ridelink

import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.ridelink.core.model.AppRole
import com.ridelink.domain.navigation.NavigationRepository
import com.ridelink.domain.pairing.DirectLinkClientRepository
import com.ridelink.domain.pairing.DirectLinkHostRepository
import com.ridelink.domain.session.CaptureServiceController
import com.ridelink.domain.session.MirrorReceiverTransport
import com.ridelink.domain.session.MirrorSenderTransport
import com.ridelink.navigation.PresenterRoute
import com.ridelink.navigation.RoleSelectionRoute
import com.ridelink.navigation.SplashRoute
import com.ridelink.navigation.ViewerRoute
import com.ridelink.presentation.presenter.PresenterScreen
import com.ridelink.presentation.presenter.PresenterViewModel
import com.ridelink.presentation.role.RoleSelectionScreen
import com.ridelink.presentation.splash.SplashScreen
import com.ridelink.presentation.theme.RideLinkTheme
import com.ridelink.presentation.viewer.ViewerScreen
import com.ridelink.presentation.viewer.ViewerViewModel
import javax.inject.Inject

class MainActivity : AppCompatActivity() {

    @Inject
    lateinit var viewModelFactory: ViewModelProvider.Factory

    @Inject
    lateinit var receiverTransport: MirrorReceiverTransport

    @Inject
    lateinit var directLinkHost: DirectLinkHostRepository

    @Inject
    lateinit var captureController: CaptureServiceController

    @Inject
    lateinit var navigationRepository: NavigationRepository

    @Inject
    lateinit var senderTransport: MirrorSenderTransport

    @Inject
    lateinit var directLinkClient: DirectLinkClientRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            splashScreen.setOnExitAnimationListener { splashView ->
                splashView.remove()
            }
        }
        (application as RideLinkApp).appComponent.inject(this)
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.isNavigationBarContrastEnforced = false

        setContent {
            val isDarkTheme = isSystemInDarkTheme()

            DisposableEffect(isDarkTheme) {
                val barStyle = if (isDarkTheme) {
                    SystemBarStyle.dark(Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                }
                enableEdgeToEdge(
                    statusBarStyle = barStyle,
                    navigationBarStyle = barStyle
                )
                window.isNavigationBarContrastEnforced = false
                onDispose {}
            }

            RideLinkTheme(darkTheme = isDarkTheme) {
                val navController = rememberNavController()

                NavHost(
                    navController = navController,
                    startDestination = SplashRoute
                ) {
                    composable<SplashRoute> {
                        SplashScreen(
                            onFinished = {
                                navController.navigate(RoleSelectionRoute) {
                                    popUpTo<SplashRoute> { inclusive = true }
                                }
                            }
                        )
                    }
                    composable<RoleSelectionRoute> {
                        RoleSelectionScreen(
                            onSelectRole = { role ->
                                when (role) {
                                    AppRole.PRESENTER -> navController.navigate(PresenterRoute)
                                    AppRole.VIEWER -> navController.navigate(ViewerRoute)
                                    AppRole.NONE -> Unit
                                }
                            }
                        )
                    }
                    composable<PresenterRoute> {
                        val presenterVm: PresenterViewModel = viewModel(factory = viewModelFactory)
                        PresenterScreen(
                            vm = presenterVm,
                            onBack = {
                                navController.popBackStack(RoleSelectionRoute, inclusive = false)
                            }
                        )
                    }
                    composable<ViewerRoute> {
                        val viewerVm: ViewerViewModel = viewModel(factory = viewModelFactory)
                        ViewerScreen(
                            vm = viewerVm,
                            onBack = {
                                navController.popBackStack(RoleSelectionRoute, inclusive = false)
                            }
                        )
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        if (isFinishing) {
            if (::captureController.isInitialized) {
                captureController.stopService()
            }
            if (::navigationRepository.isInitialized) {
                navigationRepository.stopGuidance()
            }
            if (::senderTransport.isInitialized) {
                senderTransport.disconnectForShutdown("Presenter closed")
            }
            if (::directLinkClient.isInitialized) {
                directLinkClient.stopScanning()
                directLinkClient.releaseDirectLink()
            }
            if (::receiverTransport.isInitialized) {
                receiverTransport.stopServer()
            }
            if (::directLinkHost.isInitialized) {
                directLinkHost.stopHost()
            }
        }
        super.onDestroy()
    }
}
