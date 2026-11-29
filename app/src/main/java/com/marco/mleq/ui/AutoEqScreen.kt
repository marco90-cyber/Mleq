package com.marco.mleq.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.marco.mleq.audio.AutoEqDb
import com.marco.mleq.audio.AutoEqFit
import com.marco.mleq.audio.AutoEqMeasure
import com.marco.mleq.audio.AutoEqTargets
import com.marco.mleq.audio.DspSettings
import com.marco.mleq.audio.PeqBand
import com.marco.mleq.util.AppLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.ln
import kotlin.math.roundToInt

/** Pagina AutoEQ: cuffia, grafico (EQ, misurata, target, corretta), target con Bassi e Inclinazione, filtri. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AutoEqScreen(env: AppEnv) {
    val st = env.settings
    val s = st.dsp
    val app = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()

    var all by remember { mutableStateOf<List<AutoEqDb.Entry>?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var targets by remember { mutableStateOf<AutoEqTargets.Data?>(null) }
    var analysis by remember { mutableStateOf<AutoEqFit.Analysis?>(null) }
    var measured by remember { mutableStateOf(true) }
    var chooser by remember { mutableStateOf(false) }
    var targetMenu by remember { mutableStateOf(false) }
    var saveDialog by remember { mutableStateOf(false) }
    var delete by remember { mutableStateOf<AutoEqDb.Entry?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(reload) { all = withContext(Dispatchers.IO) { AutoEqDb.all(app) } }
    LaunchedEffect(Unit) { targets = withContext(Dispatchers.IO) { AutoEqTargets.load(app) } }

    // misura + target + ritocchi -> grafico e, se sono stati cambiati, nuovi filtri
    LaunchedEffect(s.autoEqName, s.aeqSource, s.aeqRig, s.aeqTarget, s.aeqBass, s.aeqTilt, targets) {
        val tg = targets
        if (s.autoEqName.isBlank() || tg == null) { analysis = null; return@LaunchedEffect }
        delay(250)
        val m = withContext(Dispatchers.IO) { AutoEqMeasure.load(app, s.autoEqName, s.aeqSource, s.aeqRig) }
        if (m == null) { analysis = null; measured = false; return@LaunchedEffect }
        measured = true
        val a = withContext(Dispatchers.Default) { AutoEqFit.analyze(m, tg, s.aeqTarget, s.aeqBass, s.aeqTilt) }
        analysis = a
        val customized = s.aeqTarget.isNotEmpty() || s.aeqBass != 0f || s.aeqTilt != 0f
        if (customized) {
            val r = withContext(Dispatchers.Default) { AutoEqFit.fit(a.desired) }
            st.updateDsp { it.copy(aeqBands = r.bands, aeqPre = r.preampDb) }
        } else {
            // tutto predefinito: tornano i filtri originali di AutoEQ per questa cuffia
            val orig = withContext(Dispatchers.IO) {
                try {
                    AutoEqDb.all(app).firstOrNull { it.name == s.autoEqName && it.source == s.aeqSource && it.rig == s.aeqRig }
                        ?.let { AutoEqDb.resolve(it) }
                } catch (e: Exception) { null }
            }
            if (orig != null) {
                val ob = orig.bands
                if (ob != null && (ob != s.aeqBands || orig.preampDb != s.aeqPre)) {
                    st.updateDsp { it.copy(aeqBands = ob, aeqPre = orig.preampDb) }
                }
            }
        }
    }

    fun apply(e: AutoEqDb.Entry) {
        chooser = false
        busy = "Scarico ${e.name}…"
        scope.launch {
            try {
                val full = withContext(Dispatchers.IO) { AutoEqDb.resolve(e) }
                st.updateDsp {
                    it.copy(
                        autoEqOn = true, eq = false, master = true, autoEqName = full.name,
                        aeqSource = full.source, aeqRig = full.rig, aeqBands = full.bands ?: emptyList(), aeqPre = full.preampDb,
                    )
                }
                env.feedback.tapScreen()
            } catch (ex: Exception) {
                AppLog.w("AutoEQ", "Profilo non scaricato", ex)
                message = "Non riesco a scaricare il profilo di ${e.name}: serve internet (${ex.message})."
            }
            busy = null
        }
    }

    Column(Modifier.fillMaxSize().background(Ml.background).safeDrawingPadding()) {
        Row(Modifier.fillMaxWidth().height(56.dp).padding(start = 4.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { env.overlay = Overlay.None }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Indietro", tint = Ml.text)
            }
            Text("AutoEQ", color = Ml.text, fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            MlSwitch(s.autoEqOn) { on ->
                env.feedback.tapScreen()
                st.updateDsp { it.copy(autoEqOn = on, eq = if (on) false else it.eq, master = it.master || on) }
            }
        }
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // ---- cuffia
            Panel {
                Text(
                    if (s.autoEqName.isNotBlank()) s.autoEqName else "Nessuna cuffia scelta",
                    color = Ml.text, fontSize = 20.sp, fontWeight = FontWeight.Bold,
                )
                Text(
                    if (s.autoEqName.isNotBlank()) listOf(s.aeqSource, s.aeqRig).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { "Salvata da te" }
                    else "Cerca la tua cuffia tra gli oltre 8800 profili di AutoEQ.",
                    color = Ml.textDim, fontSize = 14.sp,
                )
                Row(Modifier.padding(top = 10.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pill("Scegli le cuffie", selected = true) { chooser = true }
                    Pill("Reimposta predefinito", selected = false) {
                        st.updateDsp { it.copy(aeqTarget = AutoEqTargets.LAB, aeqBass = 0f, aeqTilt = 0f) }
                    }
                }
                busy?.let { Text(it, color = Ml.primary, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp)) }
            }

            // ---- grafico
            Panel {
                Text("Risposta in frequenza", color = Ml.text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                val eq = remember(s.aeqBands) { AutoEqFit.response(s.aeqBands) }
                ResponseGraph(analysis, eq)
                Legend(analysis != null)
                if (s.autoEqName.isNotBlank() && !measured) {
                    Text(
                        "Per questa cuffia non c'è una misura (è salvata da te, oppure manca internet): il grafico mostra solo la " +
                            "correzione e il target non si applica.",
                        color = Ml.textFaint, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }

            // ---- target
            Panel {
                Text("Target", color = Ml.text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Text(
                    "Gli altri target sono applicati come differenza rispetto al target in stile Harman del laboratorio, poi ricalcolati.",
                    color = Ml.textDim, fontSize = 14.sp,
                )
                val tg = targets
                Box(Modifier.padding(top = 8.dp)) {
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(50)).background(Ml.chip)
                            .clickable { targetMenu = true }.padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            if (tg != null) AutoEqTargets.label(tg, s.aeqTarget) else AutoEqTargets.LAB_LABEL,
                            color = Ml.text, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1,
                            overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                        )
                        Text("▾", color = Ml.textDim, fontSize = 16.sp)
                    }
                    DropdownMenu(expanded = targetMenu, onDismissRequest = { targetMenu = false }, modifier = Modifier.background(Ml.dialog)) {
                        val opts = if (tg != null) AutoEqTargets.options(tg) else listOf(AutoEqTargets.LAB to AutoEqTargets.LAB_LABEL)
                        for ((key, label) in opts) {
                            DropdownMenuItem(
                                text = { Text(label, color = if (key == s.aeqTarget) Ml.primary else Ml.text, fontWeight = FontWeight.SemiBold) },
                                onClick = { targetMenu = false; st.updateDsp { it.copy(aeqTarget = key) } },
                            )
                        }
                    }
                }
                LabeledSlider("Bassi", s.aeqBass, DspSettings.AEQ_BASS_MIN..DspSettings.AEQ_BASS_MAX, fmtDb(s.aeqBass)) { v ->
                    st.updateDsp { it.copy(aeqBass = (v * 2).roundToInt() / 2f) }
                }
                LabeledSlider(
                    "Inclinazione", s.aeqTilt, -DspSettings.AEQ_TILT_MAX..DspSettings.AEQ_TILT_MAX,
                    String.format(Locale.ITALY, "%+.1f dB/oct", s.aeqTilt),
                ) { v -> st.updateDsp { it.copy(aeqTilt = (v * 10).roundToInt() / 10f) } }
            }

            // ---- filtri
            Panel {
                Text("Filtri", color = Ml.text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                if (s.aeqBands.isEmpty()) {
                    Text("Scegli una cuffia per vedere i filtri.", color = Ml.textDim, fontSize = 14.sp)
                } else {
                    Text("${s.aeqBands.count { it.on }} filtri · preamp ${fmtDb(s.aeqPre)}", color = Ml.textDim, fontSize = 14.sp)
                    for (b in s.aeqBands) {
                        Text(
                            "${PeqBand.code(b.type)}  ${fmtHz(b.freq)}  ${fmtDb(b.gain)}  Q ${fmt2(b.q)}",
                            color = Ml.text, fontSize = 13.sp, modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                }
                Row(Modifier.padding(top = 10.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (s.aeqBands.isNotEmpty()) {
                        Pill("Ritocca nel Parametrico", selected = false, accent = true) {
                            st.updateDsp {
                                it.copy(eq = true, master = true, eqMode = DspSettings.EQ_PARAMETRIC, peq = it.aeqBands, peqPreamp = it.aeqPre, autoEqOn = false)
                            }
                            env.overlay = Overlay.None
                        }
                        Pill("Salva come cuffia", selected = false) { saveDialog = true }
                    }
                    Pill("Aggiorna elenco", selected = false) {
                        busy = "Aggiorno l'elenco da GitHub…"
                        scope.launch {
                            try {
                                val n = withContext(Dispatchers.IO) { AutoEqDb.refresh(app) }
                                message = if (n == 0) "Elenco aggiornato: nessuna cuffia nuova." else "Elenco aggiornato: $n cuffie nuove (si scaricano quando le scegli)."
                                reload++
                            } catch (ex: Exception) {
                                AppLog.w("AutoEQ", "Aggiornamento elenco non riuscito", ex)
                                message = "Aggiornamento non riuscito: serve internet (${ex.message})."
                            }
                            busy = null
                        }
                    }
                }
            }

            Text(
                "Con AutoEQ acceso restano attivi solo Volume digitale, Dissolvenze anti-click, Filtro anti-DC, Saturazione morbida e Limiter. " +
                    "Profili e misure di AutoEq (Jaakko Pasanen, licenza MIT).",
                color = Ml.textFaint, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 8.dp),
            )
            Spacer(Modifier.height(24.dp))
        }
    }

    if (chooser) {
        HeadphoneDialog(all, s.autoEqName, onPick = { apply(it) }, onDelete = { delete = it }, onDismiss = { chooser = false })
    }
    if (saveDialog) {
        var name by remember { mutableStateOf(s.autoEqName.take(40)) }
        AlertDialog(
            onDismissRequest = { saveDialog = false },
            containerColor = Ml.dialog, titleContentColor = Ml.text, textContentColor = Ml.text,
            title = { Text("Salva come cuffia") },
            text = {
                OutlinedTextField(
                    value = name, onValueChange = { name = it.take(40) }, singleLine = true, label = { Text("Nome") },
                    colors = fieldColorsAeq(),
                )
            },
            confirmButton = {
                TextButton(enabled = name.isNotBlank(), onClick = {
                    AutoEqDb.saveCustom(app, name, s.copy(peq = s.aeqBands, peqPreamp = s.aeqPre))
                    saveDialog = false
                    reload++
                }) { Text("Salva") }
            },
            dismissButton = { TextButton(onClick = { saveDialog = false }) { Text("Annulla") } },
        )
    }
    delete?.let { e ->
        AlertDialog(
            onDismissRequest = { delete = null },
            containerColor = Ml.dialog, titleContentColor = Ml.text, textContentColor = Ml.text,
            title = { Text("Eliminare \"${e.name}\"?") },
            confirmButton = { TextButton(onClick = { AutoEqDb.deleteCustom(app, e.name); delete = null; reload++ }) { Text("Elimina") } },
            dismissButton = { TextButton(onClick = { delete = null }) { Text("Annulla") } },
        )
    }
    message?.let { m -> InfoDialog("AutoEQ", m) { message = null } }
}

@Composable
private fun Panel(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Ml.panel).padding(16.dp),
        content = content,
    )
}

@Composable
private fun fieldColorsAeq() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = Ml.text, unfocusedTextColor = Ml.text, focusedBorderColor = Ml.primary,
    unfocusedBorderColor = Ml.outlineVariant, focusedLabelColor = Ml.primary, unfocusedLabelColor = Ml.textDim, cursorColor = Ml.primary,
)

/** Scelta della cuffia: ricerca e elenco; tenendo premuta una cuffia salvata da te la si elimina. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HeadphoneDialog(
    list: List<AutoEqDb.Entry>?, current: String,
    onPick: (AutoEqDb.Entry) -> Unit, onDelete: (AutoEqDb.Entry) -> Unit, onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Ml.dialog, titleContentColor = Ml.text, textContentColor = Ml.text,
        title = { Text("Scegli le cuffie") },
        text = {
            Column {
                OutlinedTextField(
                    value = query, onValueChange = { query = it.take(60) }, singleLine = true,
                    label = { Text("Cerca (es. Sennheiser HD 650)") }, colors = fieldColorsAeq(),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (list == null) {
                    Text("Carico l'elenco…", color = Ml.textFaint, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
                } else {
                    val found = remember(list, query) { AutoEqDb.search(list, query, 40) }
                    if (found.isEmpty()) {
                        Text("Nessuna cuffia trovata. Prova \"Aggiorna elenco\" o un nome più corto.", color = Ml.textFaint, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
                    }
                    LazyColumn(Modifier.heightIn(max = 360.dp).padding(top = 8.dp)) {
                        items(found) { e ->
                            Column(
                                Modifier.fillMaxWidth().padding(vertical = 2.dp).clip(RoundedCornerShape(12.dp))
                                    .background(if (e.name == current) Ml.primaryContainer else Ml.chip)
                                    .combinedClickable(onClick = { onPick(e) }, onLongClick = { if (e.custom) onDelete(e) })
                                    .padding(horizontal = 12.dp, vertical = 7.dp)
                            ) {
                                Text(e.name, color = Ml.text, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    e.label + if (e.bands == null) " · da scaricare" else "",
                                    color = Ml.textDim, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    Text("${list.size} profili", color = Ml.textFaint, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Chiudi") } },
    )
}

@Composable
private fun Legend(withMeasure: Boolean) {
    val items = if (withMeasure) listOf("EQ" to Ml.primary, "Misurata" to Ml.textFaint, "Target" to Ml.tertiary, "Corretta" to Ml.text)
    else listOf("EQ" to Ml.primary)
    Row(Modifier.padding(top = 6.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        for ((label, color) in items) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(12.dp).clip(RoundedCornerShape(50)).background(color))
                Text(label, color = Ml.text, fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(start = 6.dp))
            }
        }
    }
}

/** Grafico 20 Hz - 20 kHz: la correzione (EQ), la misura, il target e il risultato (misura + EQ). */
@Composable
private fun ResponseGraph(a: AutoEqFit.Analysis?, eq: DoubleArray) {
    val cEq = Ml.primary
    val cRaw = Ml.textFaint
    val cTarget = Ml.tertiary
    val cCorr = Ml.text
    val grid = Ml.outlineVariant
    Canvas(Modifier.fillMaxWidth().height(220.dp).padding(top = 8.dp)) {
        val w = size.width
        val h = size.height
        val n = AutoEqFit.N
        val corr = if (a != null) DoubleArray(n) { a.raw[it] + eq[it] } else null
        var lo = Double.MAX_VALUE
        var hi = -Double.MAX_VALUE
        fun scan(v: DoubleArray?) {
            if (v == null) return
            for (x in v) { if (x < lo) lo = x; if (x > hi) hi = x }
        }
        scan(eq); scan(a?.raw); scan(a?.target); scan(corr)
        lo -= 2.0; hi += 2.0
        if (hi - lo < 16.0) { val mid = (hi + lo) / 2; lo = mid - 8.0; hi = mid + 8.0 }
        fun px(i: Int) = w * i / (n - 1f)
        fun py(v: Double) = (h * (1.0 - (v - lo) / (hi - lo))).toFloat()
        // griglia: 100 Hz, 1 kHz, 10 kHz e la riga dello 0 dB
        for (f in doubleArrayOf(100.0, 1000.0, 10000.0)) {
            val x = (w * ln(f / 20.0) / ln(1000.0)).toFloat()
            drawLine(grid, Offset(x, 0f), Offset(x, h), 1.dp.toPx())
        }
        if (lo < 0.0 && hi > 0.0) drawLine(grid, Offset(0f, py(0.0)), Offset(w, py(0.0)), 1.dp.toPx())
        fun draw(v: DoubleArray?, color: Color, width: Float, dashed: Boolean = false) {
            if (v == null) return
            val p = Path()
            for (i in 0 until n) { if (i == 0) p.moveTo(px(i), py(v[i])) else p.lineTo(px(i), py(v[i])) }
            drawPath(
                p, color,
                style = Stroke(
                    width = width, cap = StrokeCap.Round, join = StrokeJoin.Round,
                    pathEffect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(10f, 8f)) else null,
                ),
            )
        }
        draw(a?.raw, cRaw, 1.2.dp.toPx())
        draw(a?.target, cTarget, 1.6.dp.toPx(), dashed = true)
        draw(corr, cCorr, 1.4.dp.toPx())
        draw(eq, cEq, 2.8.dp.toPx())
    }
}
