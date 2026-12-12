package com.thony.prbot

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object C {
    val bg = Color(0xFF0B0F1A)
    val surface = Color(0xFF141A2B)
    val surface2 = Color(0xFF1B2338)
    val line = Color(0xFF263050)
    val cyan = Color(0xFF22D3EE)
    val violet = Color(0xFF8B5CF6)
    val green = Color(0xFF34D399)
    val amber = Color(0xFFFBBF24)
    val red = Color(0xFFF87171)
    val text = Color(0xFFE6EAF5)
    val dim = Color(0xFF8A94AD)
}

@Composable
fun PrBotTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = C.cyan,
            secondary = C.violet,
            background = C.bg,
            surface = C.surface,
            onBackground = C.text,
            onSurface = C.text,
            onPrimary = Color.Black,
        ),
        content = content,
    )
}

@Composable
fun AppRoot() {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    Scaffold(
        containerColor = C.bg,
        bottomBar = {
            NavigationBar(containerColor = C.surface) {
                val items = listOf("Accueil", "Journal", "Réglages", "Outils")
                val icons = listOf(Icons.Filled.Home, Icons.Filled.Menu, Icons.Filled.Settings, Icons.Filled.Build)
                items.forEachIndexed { i, label ->
                    NavigationBarItem(
                        selected = tab == i,
                        onClick = { tab = i },
                        icon = { Icon(icons[i], contentDescription = label) },
                        label = { Text(label, fontSize = 11.sp) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = Color.Black,
                            selectedTextColor = C.cyan,
                            indicatorColor = C.cyan,
                            unselectedIconColor = C.dim,
                            unselectedTextColor = C.dim,
                        ),
                    )
                }
            }
        },
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(pad).background(C.bg)) {
            when (tab) {
                0 -> HomeScreen()
                1 -> JournalScreen()
                2 -> SettingsScreen()
                else -> ToolsScreen()
            }
        }
    }
}

// ============================================================================ ACCUEIL

@Composable
fun HomeScreen() {
    val ctx = LocalContext.current
    val running by Bot.running.collectAsState()
    val paused by Bot.paused.collectAsState()
    val serviceOn by Bot.serviceOn.collectAsState()
    val status by Bot.status.collectAsState()
    val stats by Bot.stats.collectAsState()
    val cfg by Cfg.state.collectAsState()
    var tick by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            tick = System.currentTimeMillis()
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("PRBot", fontSize = 28.sp, fontWeight = FontWeight.Black, color = C.text)
                Text("Automatisation PR.SOCIAL × Instagram", fontSize = 12.sp, color = C.dim)
            }
            Pill(
                text = if (serviceOn) "Service actif" else "Service inactif",
                color = if (serviceOn) C.green else C.red,
            )
        }

        Spacer(Modifier.height(22.dp))
        PowerButton(running = running, paused = paused) {
            when {
                !serviceOn -> ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                running -> Engine.stop()
                else -> Engine.start(ctx)
            }
        }
        Spacer(Modifier.height(14.dp))
        Text(
            when {
                !serviceOn -> "Active le service d'accessibilité"
                running && paused -> "En pause"
                running -> "En marche"
                else -> "Touche pour démarrer"
            },
            fontSize = 20.sp, fontWeight = FontWeight.Bold,
            color = if (running) C.cyan else C.text,
        )
        Text(
            if (running) status else if (cfg.testMode) "Mode test activé : aucune action réelle" else "Prêt",
            fontSize = 13.sp, color = C.dim, textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 4.dp),
        )
        if (running) {
            Spacer(Modifier.height(10.dp))
            OutlinedButton(
                onClick = { Engine.togglePause() },
                shape = RoundedCornerShape(50),
            ) { Text(if (paused) "Reprendre" else "Mettre en pause", color = C.text) }
        }

        if (!serviceOn) {
            Spacer(Modifier.height(18.dp))
            SetupCard(ctx)
        }

        Spacer(Modifier.height(22.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StatCard("Validées", stats.ok.toString(), C.green, Modifier.weight(1f))
            StatCard("Échecs", stats.fail.toString(), C.red, Modifier.weight(1f))
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StatCard("Ignorées", stats.skipped.toString(), C.amber, Modifier.weight(1f))
            StatCard(
                "Durée",
                if (stats.startedAt > 0 && running) fmtDur(tick - stats.startedAt) else "—",
                C.violet, Modifier.weight(1f),
            )
        }

        Spacer(Modifier.height(16.dp))
        Box(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(C.surface).padding(16.dp)
        ) {
            Column {
                Row(Modifier.fillMaxWidth()) {
                    Text("Cette heure", color = C.dim, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    Text("${stats.hour} / ${cfg.maxPerHour}", color = C.text, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }
                Spacer(Modifier.height(8.dp))
                val frac = (stats.hour.toFloat() / cfg.maxPerHour.coerceAtLeast(1)).coerceIn(0f, 1f)
                Box(Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(50)).background(C.surface2)) {
                    Box(
                        Modifier.fillMaxWidth(frac).height(10.dp).clip(RoundedCornerShape(50))
                            .background(Brush.horizontalGradient(listOf(C.cyan, C.violet)))
                    )
                }
            }
        }

        if (stats.byType.isNotEmpty()) {
            Spacer(Modifier.height(16.dp))
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(C.surface).padding(16.dp)) {
                Column {
                    Text("Par type", color = C.dim, fontSize = 13.sp)
                    Spacer(Modifier.height(8.dp))
                    stats.byType.entries.sortedByDescending { it.value }.forEach { (k, v) ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                            Text(Tasks.TYPE_LABELS[k] ?: k, color = C.text, modifier = Modifier.weight(1f))
                            Text(v.toString(), color = C.cyan, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        if (!running) {
            Spacer(Modifier.height(16.dp))
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(C.surface).padding(16.dp)) {
                Column {
                    Text("Avant de démarrer", color = C.text, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "1. Ouvre pr.social dans Chrome et connecte-toi.\n" +
                            "2. Vérifie qu'Instagram est connecté.\n" +
                            "3. Reviens ici et touche le bouton. PRBot bascule tout seul entre Chrome et Instagram.\n" +
                            "4. La pastille en haut de l'écran : touche = pause, appui long = arrêt.",
                        color = C.dim, fontSize = 13.sp, lineHeight = 19.sp,
                    )
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

fun fmtDur(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%02d:%02d".format(m, sec)
}

@Composable
fun Pill(text: String, color: Color) {
    Row(
        Modifier.clip(RoundedCornerShape(50)).background(color.copy(alpha = 0.14f))
            .border(1.dp, color.copy(alpha = 0.5f), RoundedCornerShape(50))
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(7.dp))
        Text(text, color = color, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun StatCard(label: String, value: String, color: Color, modifier: Modifier = Modifier) {
    Column(
        modifier.clip(RoundedCornerShape(20.dp)).background(C.surface).padding(16.dp),
    ) {
        Text(label, color = C.dim, fontSize = 12.sp)
        Spacer(Modifier.height(4.dp))
        Text(value, color = color, fontSize = 30.sp, fontWeight = FontWeight.Black)
    }
}

@Composable
fun SetupCard(ctx: Context) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(C.surface)
            .border(1.dp, C.amber.copy(alpha = 0.5f), RoundedCornerShape(20.dp)).padding(16.dp),
    ) {
        Text("Une seule étape de configuration", color = C.amber, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        Text(
            "Android doit autoriser PRBot à lire l'écran et à toucher à ta place.\n\n" +
                "Réglages > Accessibilité > Applications installées (ou Services téléchargés) > PRBot > Activer.\n\n" +
                "Si Android bloque l'option : Réglages > Applications > PRBot > ⋮ > « Autoriser les paramètres restreints », puis recommence.",
            color = C.dim, fontSize = 13.sp, lineHeight = 19.sp,
        )
        Spacer(Modifier.height(12.dp))
        Button(
            onClick = { ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) },
            colors = ButtonDefaults.buttonColors(containerColor = C.amber, contentColor = Color.Black),
            shape = RoundedCornerShape(14.dp),
        ) { Text("Ouvrir les réglages d'accessibilité", fontWeight = FontWeight.Bold) }
    }
}

@Composable
fun PowerButton(running: Boolean, paused: Boolean, onClick: () -> Unit) {
    val inf = rememberInfiniteTransition(label = "pw")
    val angle by inf.animateFloat(
        0f, 360f, infiniteRepeatable(tween(3200, easing = LinearEasing)), label = "angle",
    )
    val glow by inf.animateFloat(
        0.35f, 0.85f, infiniteRepeatable(tween(1500, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "glow",
    )
    Box(
        Modifier.size(210.dp).clip(CircleShape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val c = center
            val r = size.minDimension / 2f
            val live = running && !paused
            drawCircle(
                brush = Brush.radialGradient(
                    listOf((if (running) C.cyan else C.violet).copy(alpha = if (live) glow * 0.45f else 0.16f), Color.Transparent),
                    center = c, radius = r,
                ),
                radius = r,
            )
            rotate(if (live) angle else 0f, c) {
                drawCircle(
                    brush = Brush.sweepGradient(listOf(C.cyan, C.violet, C.cyan), center = c),
                    radius = r * 0.78f,
                    center = c,
                    style = Stroke(width = 9.dp.toPx()),
                )
            }
            drawCircle(color = C.surface, radius = r * 0.69f, center = c)
            drawCircle(color = C.surface2, radius = r * 0.62f, center = c)

            val ic = if (running) C.cyan else C.text
            val sw = 9.dp.toPx()
            if (running && paused) {
                val h = r * 0.30f
                drawLine(ic, Offset(c.x - r * 0.10f, c.y - h), Offset(c.x - r * 0.10f, c.y + h), sw, StrokeCap.Round)
                drawLine(ic, Offset(c.x + r * 0.10f, c.y - h), Offset(c.x + r * 0.10f, c.y + h), sw, StrokeCap.Round)
            } else {
                val ir = r * 0.30f
                drawArc(
                    color = ic, startAngle = -55f, sweepAngle = 290f, useCenter = false,
                    topLeft = Offset(c.x - ir, c.y - ir + r * 0.04f), size = Size(ir * 2, ir * 2),
                    style = Stroke(width = sw, cap = StrokeCap.Round),
                )
                drawLine(ic, Offset(c.x, c.y - ir * 1.15f), Offset(c.x, c.y - ir * 0.1f), sw, StrokeCap.Round)
            }
        }
    }
}

// ============================================================================ JOURNAL

private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)

@Composable
fun JournalScreen() {
    val ctx = LocalContext.current
    val logs by Bot.logs.collectAsState()
    val state = rememberLazyListState()
    LaunchedEffect(logs.size) {
        if (logs.isNotEmpty()) state.scrollToItem(logs.size - 1)
    }
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Journal", fontSize = 24.sp, fontWeight = FontWeight.Black, color = C.text, modifier = Modifier.weight(1f))
            SmallBtn("Copier") { copyText(ctx, "PRBot journal", CrashLog.readLog().ifEmpty { logs.joinToString("\n") { it.msg } }) }
            Spacer(Modifier.width(8.dp))
            SmallBtn("Partager") { shareText(ctx, CrashLog.readLog().ifEmpty { logs.joinToString("\n") { it.msg } }) }
            Spacer(Modifier.width(8.dp))
            SmallBtn("Vider") { Bot.logs.value = emptyList() }
        }
        Spacer(Modifier.height(10.dp))
        Box(Modifier.fillMaxSize().clip(RoundedCornerShape(18.dp)).background(C.surface)) {
            if (logs.isEmpty()) {
                Text("Rien pour l'instant.", color = C.dim, modifier = Modifier.align(Alignment.Center))
            } else {
                LazyColumn(state = state, contentPadding = PaddingValues(12.dp)) {
                    items(logs) { l ->
                        val col = when (l.level) {
                            1 -> C.green
                            2 -> C.amber
                            3 -> C.red
                            else -> C.text
                        }
                        Row(Modifier.padding(vertical = 2.dp)) {
                            Text(timeFmt.format(Date(l.t)), color = C.dim, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                            Spacer(Modifier.width(8.dp))
                            Text(l.msg, color = col, fontSize = 12.sp, fontFamily = FontFamily.Monospace, lineHeight = 16.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SmallBtn(label: String, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(50)).background(C.surface2).clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
    ) { Text(label, color = C.cyan, fontSize = 12.sp, fontWeight = FontWeight.SemiBold) }
}

fun copyText(ctx: Context, label: String, text: String) {
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
    android.widget.Toast.makeText(ctx, "Copié", android.widget.Toast.LENGTH_SHORT).show()
}

fun shareText(ctx: Context, text: String) {
    val i = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text.takeLast(200_000))
    }
    ctx.startActivity(Intent.createChooser(i, "Partager").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

// ============================================================================ RÉGLAGES

@Composable
fun SettingsScreen() {
    val cfg by Cfg.state.collectAsState()
    val running by Bot.running.collectAsState()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Text("Réglages", fontSize = 24.sp, fontWeight = FontWeight.Black, color = C.text)
        Spacer(Modifier.height(14.dp))

        Section("Vitesse") {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Prudent", "Normal", "Rapide").forEachIndexed { i, label ->
                    val sel = cfg.profile == i
                    Box(
                        Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                            .background(if (sel) C.cyan else C.surface2)
                            .clickable { Cfg.update { it.copy(profile = i) } }
                            .padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) { Text(label, color = if (sel) Color.Black else C.text, fontWeight = FontWeight.Bold) }
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                when (cfg.profile) {
                    0 -> "Délais allongés : le plus discret."
                    2 -> "Délais courts : plus de tâches, plus de risque de blocage Instagram."
                    else -> "Équilibre entre vitesse et discrétion."
                },
                color = C.dim, fontSize = 12.sp,
            )
        }

        Section("Limites") {
            SliderRow("Actions max par heure", cfg.maxPerHour, 20, 220) { v -> Cfg.update { it.copy(maxPerHour = v) } }
            SliderRow("Pause longue toutes les N tâches", cfg.pauseEvery, 3, 40) { v -> Cfg.update { it.copy(pauseEvery = v) } }
            SliderRow("Pause longue mini (s)", cfg.longPauseMin, 5, 120) { v ->
                Cfg.update { it.copy(longPauseMin = v, longPauseMax = maxOf(it.longPauseMax, v + 1)) }
            }
            SliderRow("Pause longue maxi (s)", cfg.longPauseMax, 6, 180) { v ->
                Cfg.update { it.copy(longPauseMax = v, longPauseMin = minOf(it.longPauseMin, v - 1)) }
            }
        }

        Section("Types de tâches") {
            Tasks.ALL_TYPES.forEach { t ->
                val on = t in cfg.types
                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(Tasks.TYPE_LABELS[t] ?: t, color = C.text, modifier = Modifier.weight(1f))
                    Switch(
                        checked = on,
                        onCheckedChange = { v -> Cfg.update { it.copy(types = if (v) it.types + t else it.types - t) } },
                        colors = SwitchDefaults.colors(checkedTrackColor = C.cyan, checkedThumbColor = Color.Black),
                    )
                }
            }
        }

        Section("Comportement") {
            SwitchRow("Mode test", "Lit les tâches et affiche ce qui serait fait, sans rien toucher sur Instagram.", cfg.testMode) { v ->
                Cfg.update { it.copy(testMode = v) }
            }
            SwitchRow("Pastille flottante", "Petit indicateur par-dessus les autres applis (pause / arrêt) et écran gardé allumé.", cfg.overlay) { v ->
                Cfg.update { it.copy(overlay = v) }
            }
        }

        Section("Adresse de PR.SOCIAL") {
            OutlinedTextField(
                value = cfg.siteUrl,
                onValueChange = { v -> Cfg.update { it.copy(siteUrl = v.trim()) } },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (running) {
            Text("Certains réglages s'appliquent dès la prochaine tâche.", color = C.dim, fontSize = 12.sp)
        }
        Spacer(Modifier.height(20.dp))
    }
}

@Composable
fun Section(title: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(bottom = 14.dp).clip(RoundedCornerShape(20.dp)).background(C.surface).padding(16.dp)) {
        Text(title, color = C.cyan, fontWeight = FontWeight.Bold, fontSize = 13.sp)
        Spacer(Modifier.height(10.dp))
        content()
    }
}

@Composable
fun SliderRow(label: String, value: Int, min: Int, max: Int, onChange: (Int) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(Modifier.fillMaxWidth()) {
            Text(label, color = C.text, fontSize = 13.sp, modifier = Modifier.weight(1f))
            Text(value.toString(), color = C.cyan, fontWeight = FontWeight.Bold, fontSize = 13.sp)
        }
        Slider(
            value = value.toFloat(),
            onValueChange = { onChange(it.toInt().coerceIn(min, max)) },
            valueRange = min.toFloat()..max.toFloat(),
            colors = SliderDefaults.colors(thumbColor = C.cyan, activeTrackColor = C.cyan, inactiveTrackColor = C.surface2),
        )
    }
}

@Composable
fun SwitchRow(title: String, desc: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, color = C.text, fontWeight = FontWeight.SemiBold)
            Text(desc, color = C.dim, fontSize = 12.sp, lineHeight = 16.sp)
        }
        Switch(
            checked = checked, onCheckedChange = onChange,
            colors = SwitchDefaults.colors(checkedTrackColor = C.cyan, checkedThumbColor = Color.Black),
        )
    }
}

// ============================================================================ OUTILS

@Composable
fun ToolsScreen() {
    val ctx = LocalContext.current
    val serviceOn by Bot.serviceOn.collectAsState()
    var memCount by remember { mutableIntStateOf(Mem.taille()) }
    var dumpInfo by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Text("Outils", fontSize = 24.sp, fontWeight = FontWeight.Black, color = C.text)
        Spacer(Modifier.height(14.dp))

        Section("Diagnostic de l'écran") {
            Text(
                "Capture ce que PRBot « voit » à l'écran (textes, boutons). Touche un bouton, puis ouvre en moins de quelques secondes " +
                    "la page à capturer (pr.social avec une tâche ouverte, ou une publication / un profil Instagram). " +
                    "Le résultat est copié : colle-le dans la conversation pour que je puisse ajuster la lecture.",
                color = C.dim, fontSize = 12.sp, lineHeight = 17.sp,
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { Engine.dumpLater(ctx, 6) },
                    enabled = serviceOn,
                    colors = ButtonDefaults.buttonColors(containerColor = C.cyan, contentColor = Color.Black),
                    shape = RoundedCornerShape(14.dp),
                ) { Text("Capturer dans 6 s") }
                OutlinedButton(onClick = { Engine.dumpLater(ctx, 15) }, enabled = serviceOn, shape = RoundedCornerShape(14.dp)) {
                    Text("dans 15 s", color = C.text)
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SmallBtn("Copier la dernière capture") {
                    val f = java.io.File(ctx.filesDir, "dump.txt")
                    if (f.exists()) {
                        copyText(ctx, "PRBot diagnostic", f.readText())
                        dumpInfo = "${f.length()} octets"
                    } else dumpInfo = "Aucune capture"
                }
                SmallBtn("Partager") {
                    val f = java.io.File(ctx.filesDir, "dump.txt")
                    if (f.exists()) shareText(ctx, f.readText())
                }
            }
            if (dumpInfo.isNotEmpty()) Text(dumpInfo, color = C.dim, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
        }

        Section("Mémoire anti-doublon") {
            Text("$memCount cibles retenues (6 h). PRBot évite de refaire la même cible.", color = C.dim, fontSize = 13.sp)
            Spacer(Modifier.height(8.dp))
            SmallBtn("Vider la mémoire") {
                Mem.vider()
                memCount = Mem.taille()
            }
        }

        Section("Journal complet") {
            Text("Le journal est aussi enregistré dans un fichier, utile pour comprendre un problème après coup.", color = C.dim, fontSize = 13.sp)
            Spacer(Modifier.height(8.dp))
            SmallBtn("Partager le journal") { shareText(ctx, CrashLog.readLog().ifEmpty { "(vide)" }) }
        }

        Section("À propos") {
            Text(
                "PRBot 1.0 — service d'accessibilité Android. Les données restent sur ton téléphone.\n" +
                    "Instagram peut limiter un compte qui agit trop vite : garde des limites raisonnables.",
                color = C.dim, fontSize = 13.sp, lineHeight = 18.sp,
            )
        }
        Spacer(Modifier.height(20.dp))
    }
}
