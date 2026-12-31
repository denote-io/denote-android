package dev.mbianchi.denote.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import dev.mbianchi.denote.data.AppContainer
import dev.mbianchi.denote.ui.browser.BrowserScreen
import dev.mbianchi.denote.ui.browser.BrowserViewModel
import dev.mbianchi.denote.ui.editor.EditorScreen
import dev.mbianchi.denote.ui.editor.EditorViewModel
import dev.mbianchi.denote.ui.sync.SyncScreen
import dev.mbianchi.denote.ui.sync.SyncViewModel
import dev.mbianchi.denote.ui.vaults.VaultsScreen
import dev.mbianchi.denote.ui.vaults.VaultsViewModel
import kotlinx.serialization.Serializable

@Serializable
private data object VaultsRoute

@Serializable
private data object SyncRoute

@Serializable
private data class BrowserRoute(val vault: String, val name: String)

@Serializable
private data class EditorRoute(val vault: String, val path: String)

@Composable
fun DenoteApp(container: AppContainer) {
    val navigation = rememberNavController()
    val bridge: BridgeProvider = container::bridge
    val scheduler = container.syncScheduler

    NavHost(navController = navigation, startDestination = VaultsRoute) {
        composable<VaultsRoute> {
            val update by container.updater.state.collectAsStateWithLifecycle()
            VaultsScreen(
                updateCard = { UpdateCard(update, container.updater::allowed, container::installUpdate) },
                updateError = update.error,
                onUpdateErrorShown = container.updater::dismissError,
                viewModel = viewModel(factory = viewModelFactory { initializer { VaultsViewModel(bridge) } }),
                onOpenVault = { navigation.navigate(BrowserRoute(it.path, it.name)) },
                onOpenSync = { navigation.navigate(SyncRoute) },
            )
        }
        composable<SyncRoute> {
            SyncScreen(
                viewModel = viewModel(
                    factory = viewModelFactory {
                        initializer {
                            SyncViewModel(
                                bridge = bridge,
                                onConfigured = scheduler::keepPeriodic,
                                onDisconnected = scheduler::cancelAll,
                                macAddress = container.macAddress,
                            )
                        }
                    },
                ),
                onBack = navigation::popBackStack,
            )
        }
        composable<BrowserRoute> { entry ->
            val route = entry.toRoute<BrowserRoute>()
            BrowserScreen(
                viewModel = viewModel(
                    factory = viewModelFactory {
                        initializer { BrowserViewModel(bridge, route.vault, scheduler::syncSoon) }
                    },
                ),
                vaultName = route.name,
                onOpenNote = { navigation.navigate(EditorRoute(route.vault, it)) },
                onBack = navigation::popBackStack,
            )
        }
        composable<EditorRoute> { entry ->
            val route = entry.toRoute<EditorRoute>()
            EditorScreen(
                viewModel = viewModel(
                    factory = viewModelFactory {
                        initializer {
                            EditorViewModel(bridge, route.vault, route.path, scheduler::syncSoon, container.linkMemory)
                        }
                    },
                ),
                path = route.path,
                onOpenNote = { navigation.navigate(EditorRoute(route.vault, it)) },
                onBack = navigation::popBackStack,
            )
        }
    }
}
