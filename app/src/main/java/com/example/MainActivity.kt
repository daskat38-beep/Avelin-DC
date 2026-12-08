package com.example

import android.content.ContextWrapper
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.domain.model.UserPreferences
import com.example.domain.repository.SettingsRepository
import com.example.ui.navigation.CodexNavGraph
import com.example.ui.theme.CodexTheme
import dagger.hilt.android.AndroidEntryPoint
import java.util.Locale
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var settingsRepository: SettingsRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val prefs by settingsRepository.preferences.collectAsStateWithLifecycle(
                initialValue = UserPreferences()
            )
            val baseContext = LocalContext.current
            val wrappedContext = remember(prefs.language.code, baseContext) {
                val langTag = if (prefs.language.code == "in") "id" else prefs.language.code
                val locale = Locale.Builder().setLanguage(langTag).build()
                val config = Configuration(baseContext.resources.configuration).apply {
                    setLocale(locale)
                }
                val localizedResources = baseContext.createConfigurationContext(config).resources
                object : ContextWrapper(baseContext) {
                    override fun getResources(): Resources = localizedResources
                }
            }

            CompositionLocalProvider(LocalContext provides wrappedContext) {
                CodexTheme(themeMode = prefs.themeMode) {
                    CodexNavGraph()
                }
            }
        }
    }
}
