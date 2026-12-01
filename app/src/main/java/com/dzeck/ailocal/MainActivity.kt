package com.dzeck.ailocal

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dzeck.ailocal.data.prefs.ThemePref
import com.dzeck.ailocal.di.AppContainer
import com.dzeck.ailocal.ui.DzeckApp
import com.dzeck.ailocal.ui.theme.DzeckTheme

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as DzeckApplication).container
        setContent {
            val theme by container.settingsRepository.theme
                .collectAsStateWithLifecycle(initialValue = ThemePref.SYSTEM)
            DzeckTheme(themePref = theme) {
                DzeckApp(container = container)
            }
        }
    }
}
