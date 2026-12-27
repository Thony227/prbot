package com.thony.prbot

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.graphics.graphicsLayer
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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.ProvideTextStyle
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
import androidx.compose.runtime.mutableStateListOf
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
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Palette « kaléidoscope » : noir profond, rouge sang, cendre. Les noms de couleurs sont conservés. */
/** Signature « Thony Mbolatiana » : encre orange façon manga, trait de pinceau et petit shuriken (dessin original). */
@Composable
fun Signature(modifier: Modifier = Modifier, taille: Int = 22) {
    val orange = Color(0xFFFF8A1F)
    val orange2 = Color(0xFFFFC14D)
    Column(modifier, horizontalAlignment = Alignment.Start) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Canvas(Modifier.size((taille * 0.8f).dp)) {
                val c = center
                val r = size.minDimension / 2f
                val p = androidx.compose.ui.graphics.Path()
                for (i in 0 until 4) {
                    val a = Math.toRadians(i * 90.0 - 45.0)
                    val b = Math.toRadians(i * 90.0 + 45.0)
                    p.moveTo(c.x, c.y)
                    p.lineTo((c.x + r * Math.cos(a)).toFloat(), (c.y + r * Math.sin(a)).toFloat())
                    p.lineTo((c.x + r * 0.35f * Math.cos((a + b) / 2)).toFloat(), (c.y + r * 0.35f * Math.sin((a + b) / 2)).toFloat())
                    p.close()
                }
                rotate(20f) { drawPath(p, orange) }
                drawCircle(C.bg, r * 0.18f, c)
            }
            Spacer(Modifier.width(8.dp))
            Text(
                "Thony Mbolatiana",
                fontSize = taille.sp,
                fontFamily = FontFamily.Cursive,
                fontWeight = FontWeight.Bold,
                fontStyle = androidx.compose.ui.text.font.FontStyle.Italic,
                color = orange,
                style = TextStyle(shadow = androidx.compose.ui.graphics.Shadow(Color(0xFFB3123F), androidx.compose.ui.geometry.Offset(2f, 3f), 4f)),
            )
        }
        Canvas(Modifier.fillMaxWidth().height(6.dp).padding(top = 2.dp)) {
            val w = size.width
            val path = androidx.compose.ui.graphics.Path().apply {
                moveTo(0f, size.height * 0.7f)
                cubicTo(w * 0.25f, size.height * 0.1f, w * 0.6f, size.height * 1.0f, w, size.height * 0.3f)
            }
            drawPath(path, Brush.horizontalGradient(listOf(orange, orange2, Color.Transparent)), style = Stroke(width = 4f, cap = StrokeCap.Round))
        }
    }
}

object C {
    val bg = Color(0xFF050203)
    val surface = Color(0xFF0D0709)
    val surface2 = Color(0xFF160B0E)
    val line = Color(0xFF3B1218)
    val green = Color(0xFFE5192D)    // accent principal : rouge cramoisi
    val cyan = Color(0xFFFF6B4A)     // accent secondaire : braise
    val magenta = Color(0xFFB3123F)
    val amber = Color(0xFFFFB020)
    val red = Color(0xFFFF4D4D)
    val ok = Color(0xFF38D27A)       // réussite
    val blue = Color(0xFF5AA9FF)     // lecture
    val text = Color(0xFFF6EAEA)
    val dim = Color(0xFFA38A8D)
}

private val Mono = FontFamily.Monospace
private val sharp = RoundedCornerShape(20.dp)
private val pill = RoundedCornerShape(50)

@Composable
fun PrBotTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = C.green,
            secondary = C.cyan,
            background = C.bg,
            surface = C.surface,
            onBackground = C.text,
            onSurface = C.text,
            onPrimary = Color.Black,
        ),
    ) {
        ProvideTextStyle(TextStyle(fontFamily = FontFamily.SansSerif, color = C.text)) {
            content()
        }
    }
}

/** Rosace de kaléidoscope en filigrane (décor original). */
fun androidx.compose.ui.graphics.drawscope.DrawScope.rosette(c: Offset, r: Float, color: Color, sw: Float) {
    drawCircle(color, r, c, style = Stroke(sw))
    drawCircle(color, r * 0.62f, c, style = Stroke(sw))
    for (k in 0 until 6) {
        val ang = Math.toRadians(k * 60.0 - 90.0)
        val l = Math.toRadians(k * 60.0 - 120.0)
        val rg = Math.toRadians(k * 60.0 - 60.0)
        val tip = Offset(c.x + (r * Math.cos(ang)).toFloat(), c.y + (r * Math.sin(ang)).toFloat())
        val p1 = Offset(c.x + (r * 0.5 * Math.cos(l)).toFloat(), c.y + (r * 0.5 * Math.sin(l)).toFloat())
        val p2 = Offset(c.x + (r * 0.5 * Math.cos(rg)).toFloat(), c.y + (r * 0.5 * Math.sin(rg)).toFloat())
        drawPath(androidx.compose.ui.graphics.Path().apply {
            moveTo(c.x, c.y); lineTo(p1.x, p1.y); lineTo(tip.x, tip.y); lineTo(p2.x, p2.y); close()
        }, color, style = Stroke(sw))
    }
}

/** Un nuage stylisé (décor original) : bosses arrondies sur une base plate. */
fun androidx.compose.ui.graphics.drawscope.DrawScope.nuage(x: Float, y: Float, w: Float, color: Color) {
    val h = w * 0.42f
    drawRoundRect(color, Offset(x, y + h * 0.45f), Size(w, h * 0.55f), androidx.compose.ui.geometry.CornerRadius(h * 0.3f))
    drawCircle(color, h * 0.42f, Offset(x + w * 0.22f, y + h * 0.55f))
    drawCircle(color, h * 0.58f, Offset(x + w * 0.46f, y + h * 0.38f))
    drawCircle(color, h * 0.40f, Offset(x + w * 0.72f, y + h * 0.55f))
}

@Composable
fun RosetteBg() {
    Canvas(Modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        drawRect(Brush.verticalGradient(listOf(C.bg, Color(0xFF12050A), C.bg)))
        val c1 = Color(0xFFB3101F).copy(alpha = 0.10f)
        val c2 = Color(0xFFE5192D).copy(alpha = 0.06f)
        nuage(-w * 0.10f, h * 0.10f, w * 0.62f, c1)
        nuage(w * 0.55f, h * 0.34f, w * 0.60f, c2)
        nuage(-w * 0.15f, h * 0.62f, w * 0.70f, c2)
        nuage(w * 0.45f, h * 0.84f, w * 0.65f, c1)
    }
}

@Composable
fun AppRoot() {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    Scaffold(
        containerColor = C.bg,
        bottomBar = {
            Row(
                Modifier.fillMaxWidth().background(Color(0xF2070405)).padding(horizontal = 8.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                listOf("Tableau de bord" to Ico.DASH, "Journal" to Ico.LOG, "Réglages" to Ico.CONFIG).forEachIndexed { i, (label, ico) ->
                    val sel = tab == i
                    val fg by animateColorAsState(if (sel) C.green else C.dim, tween(260), label = "navfg")
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).clickable { tab = i }.padding(vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        GIcon(ico, fg, 22.dp)
                        Spacer(Modifier.height(2.dp))
                        Text(label, color = fg, fontSize = 12.sp, fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal)
                        Box(Modifier.padding(top = 3.dp).width(if (sel) 22.dp else 0.dp).height(2.dp).clip(pill).background(C.green))
                    }
                }
            }
        },
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(pad)) {
            RosetteBg()
            Crossfade(targetState = tab, animationSpec = tween(220), label = "tab") { t ->
                when (t) {
                    0 -> HomeScreen(onMenu = { tab = 3 })
                    1 -> JournalScreen()
                    2 -> SettingsScreen()
                    else -> ToolsScreen(onBack = { tab = 0 })
                }
            }
        }
    }
}

/** Fines lignes horizontales discrètes (effet écran CRT). */
@Composable
fun Scanlines() {
    Canvas(Modifier.fillMaxSize()) {
        val step = 4.dp.toPx()
        var y = 0f
        while (y < size.height) {
            // (effet CRT retiré pour un rendu plus moderne)
            y += step
        }
    }
}

@Composable
fun Cursor(color: Color = C.green, size: TextUnit = 24.sp) {
    val t = rememberInfiniteTransition(label = "cur")
    val a by t.animateFloat(0f, 1f, infiniteRepeatable(tween(650), RepeatMode.Reverse), label = "a")
    Text("_", color = color.copy(alpha = if (a > 0.5f) 1f else 0f), fontSize = size, fontWeight = FontWeight.Black)
}

/** Icônes dessinées (aucun emoji). */
enum class Ico { HOME, LOG, CONFIG, TOOLS, PLAY, PAUSE, STOP, CHECK, CROSS, MENU, DASH }

@Composable
fun GIcon(kind: Ico, color: Color, size: androidx.compose.ui.unit.Dp = 18.dp) {
    Canvas(Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = w * 0.11f
        val st = Stroke(width = sw, cap = StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round)
        when (kind) {
            Ico.PLAY -> drawPath(androidx.compose.ui.graphics.Path().apply {
                moveTo(w * 0.28f, h * 0.18f); lineTo(w * 0.82f, h * 0.5f); lineTo(w * 0.28f, h * 0.82f); close()
            }, color)
            Ico.PAUSE -> {
                drawRoundRect(color, Offset(w * 0.22f, h * 0.18f), Size(w * 0.2f, h * 0.64f), androidx.compose.ui.geometry.CornerRadius(2f))
                drawRoundRect(color, Offset(w * 0.58f, h * 0.18f), Size(w * 0.2f, h * 0.64f), androidx.compose.ui.geometry.CornerRadius(2f))
            }
            Ico.STOP -> drawRoundRect(color, Offset(w * 0.2f, h * 0.2f), Size(w * 0.6f, h * 0.6f), androidx.compose.ui.geometry.CornerRadius(3f))
            Ico.CHECK -> drawPath(androidx.compose.ui.graphics.Path().apply {
                moveTo(w * 0.18f, h * 0.55f); lineTo(w * 0.42f, h * 0.78f); lineTo(w * 0.84f, h * 0.24f)
            }, color, style = st)
            Ico.CROSS -> {
                drawLine(color, Offset(w * 0.22f, h * 0.22f), Offset(w * 0.78f, h * 0.78f), sw, StrokeCap.Round)
                drawLine(color, Offset(w * 0.78f, h * 0.22f), Offset(w * 0.22f, h * 0.78f), sw, StrokeCap.Round)
            }
            Ico.HOME -> {
                drawPath(androidx.compose.ui.graphics.Path().apply {
                    moveTo(w * 0.12f, h * 0.5f); lineTo(w * 0.5f, h * 0.16f); lineTo(w * 0.88f, h * 0.5f)
                    moveTo(w * 0.24f, h * 0.44f); lineTo(w * 0.24f, h * 0.84f); lineTo(w * 0.76f, h * 0.84f); lineTo(w * 0.76f, h * 0.44f)
                }, color, style = st)
            }
            Ico.LOG -> for (k in 0..2) {
                val y = h * (0.26f + k * 0.24f)
                drawLine(color, Offset(w * 0.16f, y), Offset(w * 0.84f - (if (k == 2) w * 0.3f else 0f), y), sw, StrokeCap.Round)
            }
            Ico.CONFIG -> for (k in 0..2) {
                val y = h * (0.24f + k * 0.26f)
                drawLine(color, Offset(w * 0.12f, y), Offset(w * 0.88f, y), sw * 0.7f, StrokeCap.Round)
                drawCircle(color, w * 0.1f, Offset(w * (0.3f + 0.22f * ((k * 2 + 1) % 3)), y))
            }
            Ico.MENU -> for (k in 0..2) {
                val y = h * (0.28f + k * 0.22f)
                drawLine(color, Offset(w * 0.16f, y), Offset(w * 0.84f, y), sw, StrokeCap.Round)
            }
            Ico.DASH -> {
                drawRoundRect(color, Offset(w * 0.14f, w * 0.14f), Size(w * 0.3f, h * 0.38f), androidx.compose.ui.geometry.CornerRadius(3f), style = st)
                drawRoundRect(color, Offset(w * 0.56f, w * 0.14f), Size(w * 0.3f, h * 0.22f), androidx.compose.ui.geometry.CornerRadius(3f), style = st)
                drawRoundRect(color, Offset(w * 0.56f, w * 0.48f), Size(w * 0.3f, h * 0.38f), androidx.compose.ui.geometry.CornerRadius(3f), style = st)
                drawRoundRect(color, Offset(w * 0.14f, w * 0.62f), Size(w * 0.3f, h * 0.24f), androidx.compose.ui.geometry.CornerRadius(3f), style = st)
            }
            Ico.TOOLS -> {
                drawCircle(color, w * 0.26f, Offset(w * 0.4f, h * 0.4f), style = st)
                drawLine(color, Offset(w * 0.58f, h * 0.58f), Offset(w * 0.86f, h * 0.86f), sw * 1.3f, StrokeCap.Round)
            }
        }
    }
}

/** Logo original : œil de kaléidoscope à six lames, sans rapport avec un personnage ou un symbole existant. */
@Composable
fun Emblem(size: androidx.compose.ui.unit.Dp = 36.dp, spin: Boolean = false) {
    val t = rememberInfiniteTransition(label = "emb")
    val a by t.animateFloat(0f, 360f, infiniteRepeatable(tween(16000, easing = LinearEasing)), label = "ea")
    Canvas(Modifier.size(size)) {
        val c = center
        val r = this.size.minDimension / 2f
        drawCircle(C.line, r * 0.98f, c, style = Stroke(width = 1.5.dp.toPx()))
        rotate(if (spin && !Bot.lite.value) a else 0f, c) {
            for (layer in 0..1) {
                val rr = if (layer == 0) 0.92f else 0.6f
                val off = if (layer == 0) 0f else 30f
                for (k in 0 until 6) {
                    val ang = Math.toRadians((k * 60.0 + off - 90.0))
                    val l = Math.toRadians((k * 60.0 + off - 90.0 - 30.0))
                    val rg = Math.toRadians((k * 60.0 + off - 90.0 + 30.0))
                    val tip = Offset(c.x + (r * rr * Math.cos(ang)).toFloat(), c.y + (r * rr * Math.sin(ang)).toFloat())
                    val p1 = Offset(c.x + (r * rr * 0.5 * Math.cos(l)).toFloat(), c.y + (r * rr * 0.5 * Math.sin(l)).toFloat())
                    val p2 = Offset(c.x + (r * rr * 0.5 * Math.cos(rg)).toFloat(), c.y + (r * rr * 0.5 * Math.sin(rg)).toFloat())
                    val inner = Offset(c.x + (r * 0.16 * Math.cos(ang)).toFloat(), c.y + (r * 0.16 * Math.sin(ang)).toFloat())
                    drawPath(androidx.compose.ui.graphics.Path().apply {
                        moveTo(inner.x, inner.y); lineTo(p1.x, p1.y); lineTo(tip.x, tip.y); lineTo(p2.x, p2.y); close()
                    }, if (layer == 0) C.green else C.line)
                }
            }
        }
        drawCircle(C.bg, r * 0.26f, c)
        drawCircle(C.green, r * 0.26f, c, style = Stroke(width = 1.5.dp.toPx()))
        drawCircle(C.green, r * 0.1f, c)
    }
}

// ============================================================================ briques

@Composable
fun TermBox(title: String, accent: Color = C.green, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(modifier.fillMaxWidth().padding(bottom = 14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 4.dp, bottom = 6.dp)) {
            Box(Modifier.size(7.dp).clip(RoundedCornerShape(50)).background(accent))
            Spacer(Modifier.width(7.dp))
            Text(title.uppercase(), color = C.dim, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.2.sp)
        }
        Column(
            Modifier.fillMaxWidth().clip(sharp)
                .background(Brush.verticalGradient(listOf(C.surface2, C.surface)))
                .border(1.dp, accent.copy(alpha = 0.22f), sharp).padding(14.dp),
        ) { content() }
    }
}

@Composable
fun TermButton(label: String, color: Color = C.green, enabled: Boolean = true, icon: Ico? = null, onClick: () -> Unit) {
    val c = if (enabled) color else C.dim
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val sc by animateFloatAsState(if (pressed) 0.94f else 1f, spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMedium), label = "btn")
    Row(
        Modifier.graphicsLayer { scaleX = sc; scaleY = sc }.clip(pill)
            .background(Brush.horizontalGradient(listOf(c.copy(alpha = 0.26f), c.copy(alpha = 0.10f))))
            .border(1.dp, c.copy(alpha = 0.55f), pill)
            .clickable(interactionSource = src, indication = null, enabled = enabled, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            GIcon(icon, c, 16.dp)
            Spacer(Modifier.width(7.dp))
        }
        Text(label, color = c, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun Tag(text: String, color: Color) {
    Box(Modifier.clip(pill).background(color.copy(alpha = 0.12f)).border(1.dp, color.copy(alpha = 0.5f), pill).padding(horizontal = 10.dp, vertical = 4.dp)) {
        Text(text, color = color, fontSize = 11.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun Metric(label: String, value: String, color: Color, modifier: Modifier = Modifier) {
    // Les nombres entiers défilent en douceur quand ils changent.
    val n = value.toIntOrNull()
    val shown = if (n != null) animateIntAsState(n, tween(450), label = "metric").value.toString() else value
    Column(
        modifier.clip(sharp).background(Brush.verticalGradient(listOf(C.surface2, C.surface)))
            .border(1.dp, color.copy(alpha = 0.30f), sharp).padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Text(label, color = C.dim, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp, maxLines = 1)
        Spacer(Modifier.height(3.dp))
        Text(shown, color = color, fontSize = 22.sp, fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

fun fmtDur(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%02d:%02d".format(m, sec)
}

fun asciiBar(frac: Float, width: Int = 20): String {
    val f = frac.coerceIn(0f, 1f)
    val n = (f * width).toInt()
    return "█".repeat(n) + "░".repeat(width - n)
}

private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)

private fun lvlColor(level: Int) = when (level) {
    1 -> C.green
    2 -> C.amber
    3 -> C.red
    else -> C.text
}

private fun lvlTag(level: Int) = when (level) {
    1 -> "ok  "
    2 -> "warn"
    3 -> "err "
    else -> "info"
}

// ============================================================================ ACCUEIL

@Composable
fun HomeScreen(onMenu: () -> Unit = {}) {
    val ctx = LocalContext.current
    val running by Bot.running.collectAsState()
    val paused by Bot.paused.collectAsState()
    val serviceOn by Bot.serviceOn.collectAsState()
    val status by Bot.status.collectAsState()
    val stats by Bot.stats.collectAsState()
    val logs by Bot.logs.collectAsState()
    val cfg by Cfg.state.collectAsState()
    var tick by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            tick = System.currentTimeMillis()
        }
    }

    // Mesures réelles du téléphone (une par seconde, seulement quand cet écran est affiché).
    var mon by remember { mutableStateOf<Monitor.Reading?>(null) }
    val rxHist = remember { mutableStateListOf<Float>() }
    val txHist = remember { mutableStateListOf<Float>() }
    LaunchedEffect(Unit) {
        while (true) {
            val r = Monitor.sample(ctx)
            mon = r
            rxHist.add(r.rxBps.toFloat()); if (rxHist.size > 40) rxHist.removeAt(0)
            txHist.add(r.txBps.toFloat()); if (txHist.size > 40) txHist.removeAt(0)
            delay(if (Bot.lite.value) 2000 else 1000)
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 14.dp)) {
        // En-tête
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Emblem(46.dp, spin = running && !paused)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Kaléidoscope", fontSize = 24.sp, fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Bold, color = C.text)
                Text("Gestionnaire de bot PR.SOCIAL", fontSize = 12.sp, color = C.dim)
                Signature(Modifier.padding(top = 2.dp), 18)
            }
            Box(
                Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(C.surface2)
                    .border(1.dp, C.line, RoundedCornerShape(14.dp)).clickable(onClick = onMenu),
                contentAlignment = Alignment.Center,
            ) { GIcon(Ico.MENU, C.text, 22.dp) }
        }

        Spacer(Modifier.height(22.dp))
        Text("Tableau de bord", fontSize = 32.sp, fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Bold, color = C.text)
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
            val dot by animateColorAsState(
                when { !serviceOn -> C.red; running && paused -> C.amber; running -> C.ok; else -> C.dim }, tween(300), label = "dot",
            )
            Box(Modifier.size(8.dp).clip(RoundedCornerShape(50)).background(dot))
            Spacer(Modifier.width(7.dp))
            Text(
                when {
                    !serviceOn -> "Service d'accessibilité inactif"
                    running && paused -> "Bot en pause"
                    running -> status.ifEmpty { "Bot en cours" }
                    cfg.testMode -> "Aucun bot en cours · mode test"
                    else -> "Aucun bot en cours"
                },
                fontSize = 14.sp, color = C.dim, maxLines = 1,
            )
        }

        // Boutons principaux
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val srcL = remember { MutableInteractionSource() }
            val prL by srcL.collectIsPressedAsState()
            val scL by animateFloatAsState(if (prL) 0.96f else 1f, spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMedium), label = "go")
            Box(
                Modifier.weight(1f).graphicsLayer { scaleX = scL; scaleY = scL }.height(54.dp).clip(RoundedCornerShape(16.dp))
                    .background(
                        Brush.verticalGradient(
                            if (running && paused) listOf(Color(0xFFFFB800), Color(0xFFB07A00))
                            else if (running) listOf(Color(0xFF3A1216), Color(0xFF220A0D))
                            else listOf(Color(0xFFFF3347), Color(0xFFC4121F)),
                        ),
                    )
                    .border(1.dp, C.green.copy(alpha = 0.7f), RoundedCornerShape(16.dp))
                    .clickable(interactionSource = srcL, indication = null) {
                        when {
                            !serviceOn -> ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            running -> Engine.togglePause()
                            else -> Engine.start(ctx)
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    GIcon(
                        when { !serviceOn -> Ico.CONFIG; running && !paused -> Ico.PAUSE; else -> Ico.PLAY },
                        Color.White, 20.dp,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        when { !serviceOn -> "Activer le service"; running && paused -> "Reprendre"; running -> "Pause"; else -> "Lancer le bot" },
                        color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            Box(
                Modifier.weight(0.8f).height(54.dp).clip(RoundedCornerShape(16.dp)).background(C.surface2)
                    .border(1.dp, C.line, RoundedCornerShape(16.dp))
                    .clickable(enabled = running) { Engine.stop() },
                contentAlignment = Alignment.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    GIcon(Ico.STOP, if (running) C.text else C.dim, 18.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("Arrêter", color = if (running) C.text else C.dim, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                }
            }
        }

        // Tuiles horizontales : processeur, mémoire, données, argent gagné
        Spacer(Modifier.height(18.dp))
        val m = mon
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatTile("CPU", "${m?.cpuApp ?: 0}%", if (running && !paused) "actif" else "repos", (m?.cpuApp ?: 0) / 100f, C.green, Modifier.weight(1f))
            StatTile(
                "RAM", "${m?.memPct ?: 0}%",
                if (m != null) "%.1f/%.1f Go".format(m.memUsedMb / 1024.0, m.memTotalMb / 1024.0) else "…",
                (m?.memPct ?: 0) / 100f, C.cyan, Modifier.weight(1f),
            )
            StatTile(
                "DATA", fmtBytes((m?.rxSession ?: 0) + (m?.txSession ?: 0)),
                fmtRate((m?.rxBps ?: 0) + (m?.txBps ?: 0)), -1f, C.blue, Modifier.weight(1f),
            )
            StatTile("GAINS", "$" + "%.4f".format(stats.earned), "${stats.ok} validées", -1f, C.ok, Modifier.weight(1f))
        }
        Spacer(Modifier.height(10.dp))
        InfoCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Internet", fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Box(Modifier.size(7.dp).clip(RoundedCornerShape(50)).background(C.green))
                Text("  réception ", fontSize = 11.sp, color = C.dim)
                Text(fmtRate(m?.rxBps ?: 0), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(10.dp))
                Box(Modifier.size(7.dp).clip(RoundedCornerShape(50)).background(Color(0xFFFFC9CF)))
                Text("  envoi ", fontSize = 11.sp, color = C.dim)
                Text(fmtRate(m?.txBps ?: 0), fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
            NetChart(rxHist, txHist, Modifier.fillMaxWidth().height(64.dp).padding(top = 6.dp))
        }

        if (!serviceOn) {
            Spacer(Modifier.height(16.dp))
            SetupCard(ctx)
        }

        Spacer(Modifier.height(14.dp))
        Text("Activité", fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 8.dp))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val w = Modifier.width(104.dp)
            Metric("DÉTECTÉES", stats.detected.toString(), C.blue, w)
            Metric("COMMENCÉES", stats.started.toString(), C.amber, w)
            Metric("VALIDÉES", stats.ok.toString(), C.ok, w)
            Metric("ÉCHECS", stats.fail.toString(), C.red, w)
            Metric("À VÉRIFIER", stats.review.toString(), C.cyan, w)
            Metric("SAUTÉES", stats.skipped.toString(), C.dim, w)
            Metric("DURÉE", if (stats.startedAt > 0 && running) fmtDur(tick - stats.startedAt) else "--:--", C.dim, w)
        }
        Text("validée = acceptée par PR.SOCIAL (comptée dès Vérifier, avant Tâche suivante)", color = C.dim, fontSize = 10.sp, modifier = Modifier.fillMaxWidth().padding(top = 4.dp), textAlign = TextAlign.Center)
        Spacer(Modifier.height(10.dp))

        TermBox("rate-limit / heure", C.cyan) {
            val frac = stats.hour.toFloat() / cfg.maxPerHour.coerceAtLeast(1)
            Text("[${asciiBar(frac, 22)}]", color = C.cyan, fontSize = 13.sp)
            Text(
                "${stats.hour}/${cfg.maxPerHour} actions  (${(frac * 100).toInt()}%)   blocks=${stats.blocks}",
                color = C.dim, fontSize = 11.sp,
            )
        }

        TermBox("live feed", C.green) {
            val last = logs.takeLast(9)
            if (last.isEmpty()) {
                Text("(aucun evenement)", color = C.dim, fontSize = 11.sp)
            } else {
                last.forEach { l ->
                    Row(Modifier.padding(vertical = 1.dp)) {
                        Text(timeFmt.format(Date(l.t)), color = C.dim, fontSize = 10.sp)
                        Spacer(Modifier.width(6.dp))
                        Text(l.msg, color = lvlColor(l.level), fontSize = 11.sp, lineHeight = 14.sp, fontFamily = Mono)
                    }
                }
            }
        }

        if (stats.byType.isNotEmpty()) {
            TermBox("par type", C.magenta) {
                stats.byType.entries.sortedByDescending { it.value }.forEach { (k, v) ->
                    val name = (Tasks.TYPE_LABELS[k] ?: k).lowercase()
                    Row(Modifier.fillMaxWidth().padding(vertical = 1.dp)) {
                        Text(name.padEnd(14, '.'), color = C.text, fontSize = 12.sp, modifier = Modifier.weight(1f))
                        Text(v.toString(), color = C.magenta, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        if (!running) {
            TermBox("avant de lancer", C.amber) {
                Text(
                    "1) ouvre pr.social dans Chrome (connecte)\n" +
                        "2) instagram connecte\n" +
                        "3) touche le bouton ci-dessus\n" +
                        "4) pastille en haut : touche=pause, appui long=stop",
                    color = C.dim, fontSize = 12.sp, lineHeight = 18.sp,
                )
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
fun StatTile(label: String, value: String, sub: String, frac: Float, color: Color, modifier: Modifier = Modifier) {
    Column(
        modifier.clip(RoundedCornerShape(16.dp))
            .background(Brush.verticalGradient(listOf(C.surface2, C.surface)))
            .border(1.dp, color.copy(alpha = 0.35f), RoundedCornerShape(16.dp)).padding(horizontal = 8.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(label, color = C.dim, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp, maxLines = 1)
        Spacer(Modifier.height(4.dp))
        Text(value, color = color, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
        Spacer(Modifier.height(5.dp))
        if (frac >= 0f) {
            val p by animateFloatAsState(frac.coerceIn(0f, 1f), tween(600), label = "tile")
            Box(Modifier.fillMaxWidth().height(4.dp).clip(pill).background(color.copy(alpha = 0.18f))) {
                Box(Modifier.fillMaxWidth(p).height(4.dp).clip(pill).background(color))
            }
            Spacer(Modifier.height(4.dp))
        }
        Text(sub, color = C.dim, fontSize = 9.sp, maxLines = 1, softWrap = false)
    }
}

@Composable
fun InfoCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp))
            .background(Brush.verticalGradient(listOf(Color(0xFF181012), Color(0xFF0F0A0B))))
            .border(1.dp, Color(0xFF2E1D20), RoundedCornerShape(22.dp)).padding(18.dp),
        content = content,
    )
}

@Composable
fun Gauge(pct: Int, dia: androidx.compose.ui.unit.Dp = 104.dp, color: Color = C.green) {
    val p by animateFloatAsState(pct.coerceIn(0, 100) / 100f, tween(700), label = "gauge")
    Box(Modifier.size(dia), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val sw = 11.dp.toPx()
            val tl = Offset(sw / 2, sw / 2)
            val sz = Size(this.size.width - sw, this.size.height - sw)
            drawArc(color.copy(alpha = 0.16f), -90f, 360f, false, tl, sz, style = Stroke(sw))
            drawArc(color, -90f, 360f * p, false, tl, sz, style = Stroke(sw, cap = StrokeCap.Round))
        }
        Text("$pct%", fontSize = 24.sp, fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun NetChart(rx: List<Float>, tx: List<Float>, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val n = maxOf(rx.size, tx.size)
        val w = size.width
        val h = size.height
        // lignes de repère
        for (k in 1..3) drawLine(Color(0x14FFFFFF), Offset(0f, h * k / 4f), Offset(w, h * k / 4f), 1f)
        if (n < 2) return@Canvas
        val mx = maxOf(rx.maxOrNull() ?: 1f, tx.maxOrNull() ?: 1f, 2048f)
        fun path(d: List<Float>, fill: Boolean): androidx.compose.ui.graphics.Path {
            val pth = androidx.compose.ui.graphics.Path()
            d.forEachIndexed { i, v ->
                val x = w * (i + (n - d.size)) / (n - 1).toFloat()
                val y = h - (v / mx) * h * 0.92f
                if (i == 0) { if (fill) pth.moveTo(x, h); pth.lineTo(x, y) } else pth.lineTo(x, y)
            }
            if (fill) { pth.lineTo(w, h); pth.close() }
            return pth
        }
        if (rx.size > 1) {
            drawPath(path(rx, true), Brush.verticalGradient(listOf(C.green.copy(alpha = 0.35f), Color.Transparent)))
            drawPath(path(rx, false), C.green, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round))
        }
        if (tx.size > 1) drawPath(path(tx, false), Color(0xFFFFC9CF), style = Stroke(1.6.dp.toPx(), cap = StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round))
    }
}

fun fmtRate(bps: Long): String = when {
    bps >= 1_048_576 -> "%.1f Mo/s".format(bps / 1_048_576.0)
    bps >= 1024 -> "%.1f Ko/s".format(bps / 1024.0)
    else -> "$bps o/s"
}

fun fmtBytes(b: Long): String = when {
    b >= 1_073_741_824 -> "%.1f Go".format(b / 1_073_741_824.0)
    b >= 1_048_576 -> "%.1f Mo".format(b / 1_048_576.0)
    b >= 1024 -> "%.0f Ko".format(b / 1024.0)
    else -> "$b o"
}

@Composable
fun SetupCard(ctx: Context) {
    TermBox("setup requis", C.amber) {
        Text(
            "Kaleidoscope doit pouvoir lire l'ecran et toucher a ta place.\n\n" +
                "Reglages > Accessibilite > Applications installees > Kaleidoscope > Activer.\n\n" +
                "Si l'option est grisee : Reglages > Applications > Kaleidoscope > menu des 3 points > \"Autoriser les parametres restreints\", puis recommence.",
            color = C.dim, fontSize = 12.sp, lineHeight = 18.sp,
        )
        Spacer(Modifier.height(10.dp))
        TermButton("OUVRIR ACCESSIBILITE", C.amber) {
            ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}

@Composable
fun PowerButton(running: Boolean, paused: Boolean, serviceOn: Boolean, onClick: () -> Unit) {
    val inf = rememberInfiniteTransition(label = "pw")
    val lite by Bot.lite.collectAsState()
    val angle by inf.animateFloat(0f, 360f, infiniteRepeatable(tween(6000, easing = LinearEasing)), label = "angle")
    val glow0 by inf.animateFloat(0.35f, 0.9f, infiniteRepeatable(tween(1600, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "glow")
    val glow = if (lite) 0.6f else glow0
    val target = when {
        !serviceOn -> C.red
        running && paused -> C.amber
        running -> C.green
        else -> C.cyan
    }
    val accent by animateColorAsState(target, tween(400), label = "acc")
    val label = when {
        !serviceOn -> "ACTIVER"
        running && paused -> "REPRENDRE"
        running -> "ARRETER"
        else -> "LANCER"
    }
    val live = running && !paused
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val sc by animateFloatAsState(if (pressed) 0.95f else 1f, spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMedium), label = "press")
    Box(
        Modifier.size(220.dp).graphicsLayer { scaleX = sc; scaleY = sc }
            .clickable(interactionSource = src, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val c = center
            val r = size.minDimension / 2f
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(accent.copy(alpha = if (live) glow * 0.40f else 0.14f), Color.Transparent),
                    center = c, radius = r,
                ),
                radius = r,
            )
            // anneau fin
            drawCircle(color = accent.copy(alpha = 0.25f), radius = r * 0.86f, center = c, style = Stroke(width = 2.dp.toPx()))
            // arc lumineux qui tourne (fluide) quand le bot travaille
            rotate(if (live && !lite) angle else -90f, c) {
                drawArc(
                    brush = Brush.sweepGradient(listOf(Color.Transparent, accent), center = c),
                    startAngle = 0f, sweepAngle = if (live) 300f else 360f, useCenter = false,
                    topLeft = Offset(c.x - r * 0.86f, c.y - r * 0.86f), size = Size(r * 1.72f, r * 1.72f),
                    style = Stroke(width = 5.dp.toPx(), cap = StrokeCap.Round),
                )
            }
            // disque central
            drawCircle(
                brush = Brush.verticalGradient(listOf(C.surface2, C.bg), startY = c.y - r * 0.7f, endY = c.y + r * 0.7f),
                radius = r * 0.7f, center = c,
            )
            drawCircle(color = accent.copy(alpha = 0.55f), radius = r * 0.7f, center = c, style = Stroke(width = 1.5.dp.toPx()))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            GIcon(
                when {
                    !serviceOn -> Ico.CONFIG
                    running && paused -> Ico.PLAY
                    running -> Ico.STOP
                    else -> Ico.PLAY
                },
                accent, 36.dp,
            )
            Spacer(Modifier.height(4.dp))
            Text(label, color = accent, fontSize = 15.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp)
            Text(
                when {
                    !serviceOn -> "service inactif"
                    live -> "en cours"
                    running -> "en pause"
                    else -> "touche pour lancer"
                },
                color = C.dim, fontSize = 11.sp,
            )
        }
    }
}

// ============================================================================ JOURNAL

@Composable
fun JournalScreen() {
    val ctx = LocalContext.current
    val logs by Bot.logs.collectAsState()
    val state = rememberLazyListState()
    LaunchedEffect(logs.size) {
        if (logs.isNotEmpty()) state.scrollToItem(logs.size - 1)
    }
    Column(Modifier.fillMaxSize().padding(14.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("> logs", fontSize = 20.sp, fontWeight = FontWeight.Black, color = C.green, modifier = Modifier.weight(1f))
            TermButton("COPY", C.cyan) { copyText(ctx, "Kaleidoscope journal", CrashLog.readLog().ifEmpty { logs.joinToString("\n") { it.msg } }) }
            Spacer(Modifier.width(6.dp))
            TermButton("SHARE", C.cyan) { shareText(ctx, CrashLog.readLog().ifEmpty { logs.joinToString("\n") { it.msg } }) }
            Spacer(Modifier.width(6.dp))
            TermButton("CLR", C.red) { Bot.logs.value = emptyList() }
        }
        Spacer(Modifier.height(10.dp))
        Box(Modifier.fillMaxSize().clip(sharp).background(Color.Black).border(1.dp, C.line, sharp)) {
            if (logs.isEmpty()) {
                Text("$ _  (journal vide)", color = C.dim, modifier = Modifier.align(Alignment.Center), fontSize = 12.sp)
            } else {
                LazyColumn(state = state, contentPadding = PaddingValues(10.dp)) {
                    items(logs) { l ->
                        Row(Modifier.padding(vertical = 1.dp)) {
                            Text(timeFmt.format(Date(l.t)), color = C.dim, fontSize = 10.sp)
                            Spacer(Modifier.width(6.dp))
                            Text("[${lvlTag(l.level)}]", color = lvlColor(l.level), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.width(6.dp))
                            Text(l.msg, color = lvlColor(l.level), fontSize = 11.sp, lineHeight = 15.sp)
                        }
                    }
                }
            }
        }
    }
}

fun copyText(ctx: Context, label: String, text: String) {
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
    android.widget.Toast.makeText(ctx, "Copie", android.widget.Toast.LENGTH_SHORT).show()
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
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp)) {
        Text("Réglages", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = C.text)
        Spacer(Modifier.height(12.dp))

        TermBox("vitesse", C.cyan) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("SAFE" to 62, "NORMAL" to 100, "TURBO" to 182, "MAX" to 300, "ULTRA" to 450).forEach { (label, pct) ->
                    val sel = cfg.speedPct == pct
                    Box(
                        Modifier.weight(1f).clip(sharp)
                            .background(if (sel) C.cyan else Color.Transparent)
                            .border(1.dp, C.cyan, sharp)
                            .clickable { Cfg.update { it.copy(speedPct = pct) } }
                            .padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) { Text(label, color = if (sel) Color.Black else C.cyan, fontWeight = FontWeight.Bold, fontSize = 13.sp) }
                }
            }
            Spacer(Modifier.height(6.dp))
            SliderRow("vitesse globale (%)", cfg.speedPct, 40, 600) { v -> Cfg.update { it.copy(speedPct = v) } }
            Text(
                "toutes les attentes du robot (clics, chargements, vérifications) sont multipliées par x${"%.2f".format(cfg.speed)}. Plus de % = plus rapide, mais plus de risque d'erreur si le téléphone est lent.",
                color = C.dim, fontSize = 11.sp,
            )
        }

        TermBox("performance (téléphone lent)", C.cyan) {
            Text("Lecture de l'écran", color = C.text, fontSize = 12.sp)
            ChoiceRow(listOf("Auto", "Toujours léger", "Jamais"), cfg.liteMode) { v -> Cfg.update { it.copy(liteMode = v) } }
            Text("Le mode léger lit moins d'éléments de l'écran : beaucoup plus rapide sur un A21s ou un téléphone d'entrée de gamme.", color = C.dim, fontSize = 11.sp, lineHeight = 15.sp)
            Spacer(Modifier.height(8.dp))
            Text("Méthode de clic", color = C.text, fontSize = 12.sp)
            ChoiceRow(listOf("Auto", "Appui tactile", "Clic accessibilité"), cfg.clickMode) { v -> Cfg.update { it.copy(clickMode = v) } }
            Text("Auto convient à presque tous. Si ton téléphone ignore les appuis, choisis « Clic accessibilité ».", color = C.dim, fontSize = 11.sp, lineHeight = 15.sp)
        }

        TermBox("vérification", C.green) {
            SliderRow("essais de Revérifier (« un peu trop vite »)", cfg.reverifyMax, 3, 60) { v -> Cfg.update { it.copy(reverifyMax = v) } }
            SecRow("délai avant Revérifier", cfg.reverifyDelay, 0, 50) { v -> Cfg.update { it.copy(reverifyDelay = v) } }
            SliderRow("force du tirage : longueur du geste (% de l'écran)", cfg.refreshLen, 30, 85) { v -> Cfg.update { it.copy(refreshLen = v) } }
            SliderRow("force du tirage : durée du geste (ms)", cfg.refreshMs, 200, 1500) { v -> Cfg.update { it.copy(refreshMs = v) } }
            SliderRow("attente entre deux actualisations de liste (×10 s)", cfg.takenRefresh, 2, 12) { v -> Cfg.update { it.copy(takenRefresh = v) } }
            SliderRow("marge après une limite horaire (s)", cfg.limitExtra, 0, 180) { v -> Cfg.update { it.copy(limitExtra = v) } }
            SliderRow("écran inconnu : actualiser après (s)", cfg.unknownReload, 5, 90) { v -> Cfg.update { it.copy(unknownReload = v) } }
        }

        TermBox("objectifs", C.amber) {
            SliderRow("arrêter après N tâches validées (0 = jamais)", cfg.stopAfter, 0, 500) { v -> Cfg.update { it.copy(stopAfter = v) } }
            SliderRow("ne pas refaire la même cible pendant (heures)", cfg.dedupHours, 1, 72) { v -> Cfg.update { it.copy(dedupHours = v) } }
        }

        TermBox("attentes (secondes)", C.green) {
            SecRow("pause entre 2 taches : min", cfg.betweenMin, 0, 200) { v -> Cfg.update { it.copy(betweenMin = v, betweenMax = maxOf(it.betweenMax, v)) } }
            SecRow("pause entre 2 taches : max", cfg.betweenMax, 0, 300) { v -> Cfg.update { it.copy(betweenMax = v, betweenMin = minOf(it.betweenMin, v)) } }
            SecRow("avant d'appuyer sur Commencer", cfg.startDelay, 0, 50) { v -> Cfg.update { it.copy(startDelay = v) } }
            SecRow("attente max du lien Instagram", cfg.linkWait, 30, 300) { v -> Cfg.update { it.copy(linkWait = v) } }
            SecRow("attente max d'ouverture d'Instagram", cfg.igLoadWait, 80, 450) { v -> Cfg.update { it.copy(igLoadWait = v) } }
            SecRow("pause avant d'agir dans Instagram", cfg.igSettle, 0, 80) { v -> Cfg.update { it.copy(igSettle = v) } }
            SecRow("duree max d'une action (suivre)", cfg.actionMax, 80, 450) { v -> Cfg.update { it.copy(actionMax = v) } }
            SecRow("pause au retour avant Verifier", cfg.verifyDelay, 0, 80) { v -> Cfg.update { it.copy(verifyDelay = v) } }
            SecRow("delai entre 2 actualisations", cfg.refreshWait, 20, 300) { v -> Cfg.update { it.copy(refreshWait = v) } }
            SecRow("attente max du chargement de pr.social", cfg.pageLoadWait, 50, 600) { v -> Cfg.update { it.copy(pageLoadWait = v) } }
            Spacer(Modifier.height(6.dp))
            TermButton("VALEURS PAR DEFAUT", C.amber) {
                Cfg.update { Config(types = it.types, browser = it.browser, siteUrl = it.siteUrl, testMode = it.testMode, overlay = it.overlay, igPackage = it.igPackage) }
            }
        }

        TermBox("limites", C.amber) {
            SliderRow("max actions / heure", cfg.maxPerHour, 20, 220) { v -> Cfg.update { it.copy(maxPerHour = v) } }
            SliderRow("pause longue toutes les N taches (0 = jamais)", cfg.pauseEvery, 0, 100) { v -> Cfg.update { it.copy(pauseEvery = v) } }
            SliderRow("pause longue min (s)", cfg.longPauseMin, 5, 120) { v ->
                Cfg.update { it.copy(longPauseMin = v, longPauseMax = maxOf(it.longPauseMax, v + 1)) }
            }
            SliderRow("pause longue max (s)", cfg.longPauseMax, 6, 180) { v ->
                Cfg.update { it.copy(longPauseMax = v, longPauseMin = minOf(it.longPauseMin, v - 1)) }
            }
        }

        TermBox("modules actifs", C.green) {
            Tasks.ALL_TYPES.forEach { t ->
                val on = t in cfg.types
                Row(Modifier.fillMaxWidth().padding(vertical = 1.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        (if (on) "[x] " else "[ ] ") + (Tasks.TYPE_LABELS[t] ?: t).lowercase(),
                        color = if (on) C.green else C.dim, fontSize = 13.sp, modifier = Modifier.weight(1f),
                    )
                    Switch(
                        checked = on,
                        onCheckedChange = { v -> Cfg.update { it.copy(types = if (v) it.types + t else it.types - t) } },
                        colors = neonSwitch(),
                    )
                }
            }
        }

        TermBox("comportement", C.magenta) {
            SwitchRow("mode test (dry-run)", "lit les taches et affiche ce qui serait fait, sans rien toucher sur Instagram.", cfg.testMode) { v ->
                Cfg.update { it.copy(testMode = v) }
            }
            SwitchRow("tâches avec capture d'écran", "faire aussi les tâches qui demandent une preuve (Android 11+).", cfg.proofTasks) { v ->
                Cfg.update { it.copy(proofTasks = v) }
            }
            SwitchRow("garder l'écran allumé", "l'écran ne s'éteint pas pendant que le bot travaille.", cfg.keepAwake) { v ->
                Cfg.update { it.copy(keepAwake = v) }
            }
            SwitchRow("pastille flottante", "indicateur par-dessus les autres applis (pause/arret) + ecran garde allume.", cfg.overlay) { v ->
                Cfg.update { it.copy(overlay = v) }
            }
        }

        TermBox("navigateur", C.green) {
            val ctxB = androidx.compose.ui.platform.LocalContext.current
            val liste = remember { Browsers.installed(ctxB) }
            val choix = listOf("" to "AUTO (Chrome)") + liste
            choix.forEach { (pkg, nom) ->
                val sel = cfg.browser == pkg
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 3.dp).clip(sharp)
                        .background(if (sel) C.green.copy(alpha = 0.15f) else Color.Transparent)
                        .border(1.dp, if (sel) C.green else C.line, sharp)
                        .clickable { Cfg.update { it.copy(browser = pkg) } }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text((if (sel) "(*) " else "( ) ") + nom, color = if (sel) C.green else C.text, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    if (pkg.isNotEmpty()) Text(pkg.substringAfterLast('.'), color = C.dim, fontSize = 10.sp)
                }
            }
            val absents = Browsers.KNOWN.filter { (p, _) -> liste.none { it.first == p } }.values
            if (absents.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                Text("# compatibles, non installes : " + absents.joinToString(", "), color = C.dim, fontSize = 10.sp, lineHeight = 14.sp)
            }
            Spacer(Modifier.height(8.dp))
            Text("autre navigateur (nom du paquet) :", color = C.text, fontSize = 12.sp)
            OutlinedTextField(
                value = cfg.browser,
                onValueChange = { v -> Cfg.update { it.copy(browser = v.trim()) } },
                singleLine = true,
                placeholder = { Text("ex : org.mozilla.firefox", fontSize = 12.sp, color = C.dim) },
                textStyle = TextStyle(fontFamily = Mono, fontSize = 12.sp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = C.green, unfocusedBorderColor = C.line, cursorColor = C.green,
                    focusedTextColor = C.text, unfocusedTextColor = C.text,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "# pris en compte au prochain demarrage. Opera Mini / UC Browser compressent les pages : le robot peut mal les lire, Chrome et Firefox sont les plus surs.",
                color = C.dim, fontSize = 11.sp, lineHeight = 15.sp,
            )
        }

        TermBox("comptes (rotation, 4 max)", C.amber) {
            val ctxA = androidx.compose.ui.platform.LocalContext.current
            val liste = remember { Browsers.installed(ctxA) }
            val lignes = remember(cfg.accounts) { (cfg.accounts.lines() + listOf("", "", "", "")).take(4).map { l -> l.split("|").let { (it.getOrNull(0) ?: "") to (it.getOrNull(1) ?: "") } } }
            fun save(i: Int, pkg: String, ps: String) {
                val m = lignes.toMutableList(); m[i] = pkg to ps
                Cfg.update { it.copy(accounts = m.joinToString("\n") { (a, b) -> if (a.isEmpty() && b.isEmpty()) "" else "$a|$b" }) }
            }
            Text("# un navigateur (connecté à un compte pr.social) + le pseudo Instagram correspondant. Laisse vide pour ne pas tourner.", color = C.dim, fontSize = 11.sp, lineHeight = 15.sp)
            for (i in 0 until 4) {
                val (pkg, ps) = lignes[i]
                val nom = liste.firstOrNull { it.first == pkg }?.second ?: if (pkg.isEmpty()) "navigateur : aucun" else pkg
                Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${i + 1}", color = C.amber, fontSize = 13.sp, modifier = Modifier.padding(end = 8.dp))
                    Text(nom, color = C.text, fontSize = 12.sp, modifier = Modifier.weight(1f).clip(sharp).border(1.dp, C.line, sharp)
                        .clickable {
                            val ids = listOf("") + liste.map { it.first }
                            save(i, ids[(ids.indexOf(pkg).coerceAtLeast(0) + 1) % ids.size], ps)
                        }.padding(10.dp))
                    OutlinedTextField(
                        value = ps, onValueChange = { v -> save(i, pkg, v.trim().removePrefix("@")) }, singleLine = true,
                        placeholder = { Text("pseudo Instagram", fontSize = 11.sp, color = C.dim) },
                        textStyle = TextStyle(fontFamily = Mono, fontSize = 12.sp),
                        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = C.amber, unfocusedBorderColor = C.line, cursorColor = C.amber, focusedTextColor = C.text, unfocusedTextColor = C.text),
                        modifier = Modifier.weight(1.2f).padding(start = 8.dp),
                    )
                }
            }
            SliderRow("changer de compte toutes les N tâches", cfg.rotateEvery, 5, 200) { v -> Cfg.update { it.copy(rotateEvery = v) } }
        }

        TermBox("navigateur intégré (profils séparés)", C.amber) {
            val ctxW = androidx.compose.ui.platform.LocalContext.current
            Text("# 4 profils, chacun avec sa propre connexion pr.social. Connecte chaque profil une fois. Touche DUMP dans le navigateur pour m'envoyer la structure réelle de la page.", color = C.dim, fontSize = 11.sp, lineHeight = 15.sp)
            for (i in 0 until 4) {
                Spacer(Modifier.height(6.dp))
                TermButton("OUVRIR PROFIL ${i + 1}", C.amber) {
                    val cls = when (i) { 0 -> WebProfile0::class.java; 1 -> WebProfile1::class.java; 2 -> WebProfile2::class.java; else -> WebProfile3::class.java }
                    ctxW.startActivity(android.content.Intent(ctxW, cls))
                }
            }
        }

        TermBox("cible", C.cyan) {
            OutlinedTextField(
                value = cfg.siteUrl,
                onValueChange = { v -> Cfg.update { it.copy(siteUrl = v.trim()) } },
                singleLine = true,
                textStyle = TextStyle(fontFamily = Mono, fontSize = 12.sp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = C.cyan, unfocusedBorderColor = C.line, cursorColor = C.cyan,
                    focusedTextColor = C.text, unfocusedTextColor = C.text,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (running) Text("# certains reglages s'appliquent a la prochaine tache", color = C.dim, fontSize = 11.sp)
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
fun neonSwitch() = SwitchDefaults.colors(
    checkedTrackColor = C.green, checkedThumbColor = Color.Black,
    uncheckedTrackColor = C.surface2, uncheckedThumbColor = C.dim, uncheckedBorderColor = C.line,
)

@Composable
fun ChoiceRow(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEachIndexed { i, label ->
            val sel = i == selected
            Box(
                Modifier.weight(1f).clip(pill)
                    .background(if (sel) C.green else Color.Transparent)
                    .border(1.dp, if (sel) C.green else C.line, pill)
                    .clickable { onSelect(i) }.padding(vertical = 9.dp),
                contentAlignment = Alignment.Center,
            ) { Text(label, color = if (sel) Color.White else C.dim, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1) }
        }
    }
}

@Composable
fun SliderRow(label: String, value: Int, min: Int, max: Int, onChange: (Int) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Row(Modifier.fillMaxWidth()) {
            Text(label, color = C.text, fontSize = 12.sp, modifier = Modifier.weight(1f))
            Text(value.toString(), color = C.amber, fontWeight = FontWeight.Bold, fontSize = 12.sp)
        }
        Slider(
            value = value.toFloat(),
            onValueChange = { onChange(it.toInt().coerceIn(min, max)) },
            valueRange = min.toFloat()..max.toFloat(),
            colors = SliderDefaults.colors(thumbColor = C.amber, activeTrackColor = C.amber, inactiveTrackColor = C.surface2),
        )
    }
}

@Composable
fun SecRow(label: String, tenths: Int, min: Int, max: Int, onChange: (Int) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Row(Modifier.fillMaxWidth()) {
            Text(label, color = C.text, fontSize = 12.sp, modifier = Modifier.weight(1f))
            Text("%.1f s".format(tenths / 10.0), color = C.green, fontWeight = FontWeight.Bold, fontSize = 12.sp)
        }
        Slider(
            value = tenths.toFloat(),
            onValueChange = { onChange(it.toInt().coerceIn(min, max)) },
            valueRange = min.toFloat()..max.toFloat(),
            colors = SliderDefaults.colors(thumbColor = C.green, activeTrackColor = C.green, inactiveTrackColor = C.surface2),
        )
    }
}

@Composable
fun SwitchRow(title: String, desc: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 10.dp)) {
            Text(title, color = C.text, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            Text(desc, color = C.dim, fontSize = 11.sp, lineHeight = 15.sp)
        }
        Switch(checked = checked, onCheckedChange = onChange, colors = neonSwitch())
    }
}

// ============================================================================ OUTILS

@Composable
fun ToolsScreen(onBack: () -> Unit = {}) {
    val ctx = LocalContext.current
    val serviceOn by Bot.serviceOn.collectAsState()
    var memCount by remember { mutableIntStateOf(Mem.taille()) }
    var dumpInfo by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Outils", fontSize = 26.sp, fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Bold, color = C.text, modifier = Modifier.weight(1f))
            TermButton("Retour", C.dim, onClick = onBack)
        }
        Spacer(Modifier.height(10.dp))
        Spacer(Modifier.height(12.dp))

        TermBox("dump ecran (diagnostic)", C.cyan) {
            Text(
                "Capture ce que Kaleidoscope lit a l'ecran (arbre d'accessibilite). Lance un dump, puis ouvre en quelques " +
                    "secondes la page voulue (pr.social avec une tache ouverte, ou un profil / une publication Instagram). " +
                    "Le resultat est copie : colle-le dans la conversation.",
                color = C.dim, fontSize = 11.sp, lineHeight = 16.sp,
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TermButton("DUMP +6s", C.cyan, serviceOn) { Engine.dumpLater(ctx, 6) }
                TermButton("DUMP +15s", C.cyan, serviceOn) { Engine.dumpLater(ctx, 15) }
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TermButton("COPY LAST", C.green) {
                    val f = java.io.File(ctx.filesDir, "dump.txt")
                    if (f.exists()) {
                        copyText(ctx, "Kaleidoscope diagnostic", f.readText())
                        dumpInfo = "${f.length()} octets copies"
                    } else dumpInfo = "aucun dump"
                }
                TermButton("SHARE", C.green) {
                    val f = java.io.File(ctx.filesDir, "dump.txt")
                    if (f.exists()) shareText(ctx, f.readText())
                }
            }
            if (dumpInfo.isNotEmpty()) Text("# $dumpInfo", color = C.dim, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp))
        }

        TermBox("memoire anti-doublon", C.magenta) {
            Text("$memCount cibles retenues (6 h)", color = C.dim, fontSize = 12.sp)
            Spacer(Modifier.height(8.dp))
            TermButton("FLUSH", C.magenta) {
                Mem.vider()
                memCount = Mem.taille()
            }
        }

        TermBox("journal fichier", C.amber) {
            Text("Le journal est aussi ecrit dans un fichier pour comprendre un probleme apres coup.", color = C.dim, fontSize = 11.sp)
            Spacer(Modifier.height(8.dp))
            TermButton("SHARE LOG", C.amber) { shareText(ctx, CrashLog.readLog().ifEmpty { "(vide)" }) }
        }

        TermBox("about", C.green) {
            Signature(Modifier.padding(bottom = 8.dp), 26)
            Text(
                "Kaleidoscope 1.0 :: service d'accessibilite Android.\n" +
                    "Donnees 100% locales.\n" +
                    "# Instagram peut limiter un compte qui agit trop vite : garde des limites raisonnables.",
                color = C.dim, fontSize = 11.sp, lineHeight = 16.sp,
            )
        }
        Spacer(Modifier.height(16.dp))
    }
}
