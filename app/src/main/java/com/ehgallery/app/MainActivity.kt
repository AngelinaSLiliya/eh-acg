package com.ehgallery.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ehgallery.app.data.model.ThemeMode
import com.ehgallery.app.ui.AppRoot
import com.ehgallery.app.ui.system.installLongScreenshotProxy
import com.ehgallery.app.ui.theme.EhGalleryTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as EhApp).container
        setContent {
            val themeMode by container.prefs.themeMode.collectAsStateWithLifecycle()
            val dynamicColor by container.prefs.dynamicColor.collectAsStateWithLifecycle()
            val systemDark = isSystemInDarkTheme()
            val appDark = when (themeMode) {
                ThemeMode.SYSTEM -> systemDark
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            // 1.2.0: the launch splash, the automatic startup network check and
            // the unified startup dialog queue (network problem → update →
            // "what's new" announcement) are coordinated inside AppRoot, so
            // only one dialog is ever shown at a time. The activity only keeps
            // the theme / Surface shell.
            EhGalleryTheme(darkTheme = appDark, dynamicColor = dynamicColor) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    AppRoot(container)
                }
            }
        }
        // 1.2.2: MIUI/HyperOS long-screenshot compatibility (no-op on other ROMs).
        installLongScreenshotProxy()
    }
}
