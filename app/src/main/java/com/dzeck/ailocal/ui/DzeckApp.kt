package com.dzeck.ailocal.ui

import androidx.compose.runtime.Composable
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.dzeck.ailocal.di.AppContainer
import com.dzeck.ailocal.ui.chat.ChatScreen
import com.dzeck.ailocal.ui.modelstore.ModelStoreScreen
import com.dzeck.ailocal.ui.settings.SettingsScreen

object Destinations {
    const val CHAT = "chat"
    const val SETTINGS = "settings"
    const val MODEL_STORE = "model_store"
}

@Composable
fun DzeckApp(container: AppContainer) {
    val navController = rememberNavController()
    NavHost(
        navController = navController,
        startDestination = Destinations.CHAT
    ) {
        composable(Destinations.CHAT) {
            ChatScreen(
                container = container,
                onOpenSettings = { navController.navigate(Destinations.SETTINGS) },
                onOpenModelStore = { navController.navigate(Destinations.MODEL_STORE) }
            )
        }
        composable(Destinations.SETTINGS) {
            SettingsScreen(
                container = container,
                onBack = { navController.popBackStack() }
            )
        }
        composable(Destinations.MODEL_STORE) {
            ModelStoreScreen(
                container = container,
                onBack = { navController.popBackStack() }
            )
        }
    }
}
