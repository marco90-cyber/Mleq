package com.marco.mleq.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import com.marco.mltheme.AccentPreview
import com.marco.mltheme.MLChoiceRow
import com.marco.mltheme.MLGroup
import com.marco.mltheme.MLNavRow
import com.marco.mltheme.MLSettingsScaffold
import com.marco.mltheme.MLSwitchRow
import com.marco.mltheme.MLThemeSettings
import com.marco.mltheme.SWITCH_STYLES
import com.marco.mltheme.SwitchStylePreview
import com.marco.mltheme.availableAccents

/** Impostazioni nello stile di MLauncher (MLTheme). */
@Composable
fun SettingsScreen(env: AppEnv) {
    val ctx = LocalContext.current
    val settings = env.settings
    val ml = MLThemeSettings.get(ctx)
    MLSettingsScaffold("Impostazioni", onBack = { env.overlay = Overlay.None }) {
        MLGroup("Aspetto") {
            MLChoiceRow("Colori", availableAccents, ml.accent, preview = { AccentPreview(it) }) { ml.accent = it }
            MLSwitchRow("Sfondo nero (AMOLED)", "Nero pieno al posto del grigio scuro", settings.amoled) { settings.amoled = it }
            MLChoiceRow("Stile degli interruttori", SWITCH_STYLES, ml.switchStyle, preview = { SwitchStylePreview(it) }) {
                ml.switchStyle = it
            }
        }
        MLGroup("Audio") {
            MLNavRow("Uscita audio", "Dispositivo e formato in uscita", icon = Icons.Filled.Settings) { env.overlay = Overlay.Output }
            MLNavRow("Analizzatore", "Spettro del suono in tempo reale", icon = Icons.Filled.Star) { env.overlay = Overlay.Analyzer }
        }
        MLGroup("Informazioni") {
            MLNavRow("Cerca aggiornamenti", null, icon = Icons.Filled.Refresh) { com.marco.mleq.AppUpdate.open(ctx) }
            MLNavRow("Log di debug", null, icon = Icons.Filled.List) { env.overlay = Overlay.Log }
            MLNavRow("Informazioni e crediti", null, icon = Icons.Filled.Info) { env.overlay = Overlay.About }
        }
    }
}
