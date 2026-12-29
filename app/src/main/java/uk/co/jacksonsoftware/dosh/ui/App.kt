package uk.co.jacksonsoftware.dosh.ui

import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import uk.co.jacksonsoftware.dosh.AppGraph
import uk.co.jacksonsoftware.dosh.WalletState
import uk.co.jacksonsoftware.dosh.ui.components.PinGate
import uk.co.jacksonsoftware.dosh.ui.history.HistoryScreen
import uk.co.jacksonsoftware.dosh.ui.onboarding.OnboardingScreen
import uk.co.jacksonsoftware.dosh.ui.payment.PaymentScreen
import uk.co.jacksonsoftware.dosh.ui.pos.PosScreen
import uk.co.jacksonsoftware.dosh.ui.settings.SettingsScreen
import uk.co.jacksonsoftware.dosh.ui.theme.DoshTheme
import uk.co.jacksonsoftware.dosh.ui.wallet.WalletScreen

val LocalGraph = staticCompositionLocalOf<AppGraph> { error("AppGraph not provided") }

object Routes {
    const val POS = "pos"
    const val PAYMENT = "payment"
    const val HISTORY = "history"
    const val WALLET = "wallet"
    const val SETTINGS = "settings"
}

@Composable
fun DoshRoot(graph: AppGraph) {
    CompositionLocalProvider(LocalGraph provides graph) {
        DoshTheme {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                val walletState by graph.walletState.collectAsStateWithLifecycle()
                val settings by graph.settings.state.collectAsStateWithLifecycle()
                if (walletState == WalletState.NoWallet || !settings.setupComplete) {
                    OnboardingScreen(walletAlreadyCreated = walletState != WalletState.NoWallet)
                } else {
                    MainNavigation()
                }
            }
        }
    }
}

@Composable
private fun MainNavigation() {
    val nav = rememberNavController()
    NavHost(navController = nav, startDestination = Routes.POS) {
        composable(
            Routes.POS,
            exitTransition = { if (targetState.destination.route == Routes.PAYMENT) fadeOut(tween(100)) else null },
            popEnterTransition = { if (initialState.destination.route == Routes.PAYMENT) fadeIn(tween(150)) else null },
        ) {
            PosScreen(onCharge = { nav.navigate(Routes.PAYMENT) }, onOpen = { nav.navigate(it) })
        }
        composable(
            Routes.PAYMENT,
            enterTransition = { fadeIn(tween(160)) + slideInVertically(tween(180)) { height -> height / 24 } },
            popExitTransition = { fadeOut(tween(100)) },
        ) {
            PaymentScreen(onExit = { nav.popBackStack(Routes.POS, inclusive = false) })
        }
        composable(Routes.HISTORY) { HistoryScreen(onBack = { nav.popBackStack() }) }
        composable(Routes.WALLET) {
            PinGate(title = "Wallet", onCancel = { nav.popBackStack() }) {
                WalletScreen(onBack = { nav.popBackStack() })
            }
        }
        composable(Routes.SETTINGS) {
            PinGate(title = "Settings", onCancel = { nav.popBackStack() }) {
                SettingsScreen(onBack = { nav.popBackStack() })
            }
        }
    }
}
