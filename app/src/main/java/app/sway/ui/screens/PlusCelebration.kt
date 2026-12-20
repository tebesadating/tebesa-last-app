package app.sway.ui.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.graphics.drawscope.rotate as rotateDraw
import app.sway.R
import kotlin.random.Random

private val Gold1 = Color(0xFFFFD66B); private val Gold2 = Color(0xFFF5A524); private val Gold3 = Color(0xFFE8762C)
private val Indigo = Color(0xFF5B4CF0); private val Teal = Color(0xFF14B8A6)

/** For members: "Active until 27 December 2026" (or "Tebesa Plus · active" when the end date isn't known). */
@Composable
fun plusUntilLabel(untilIso: String?): String {
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    val day = untilIso?.let {
        runCatching { java.time.format.DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.LONG).withLocale(locale)
            .format(java.time.Instant.parse(it).atZone(java.time.ZoneId.systemDefault())) }.getOrNull()
    }
    return if (day != null) stringResource(R.string.plus_until, day) else "Tebesa Plus · " + stringResource(R.string.plus_active)
}

/** "You got Tebesa Plus!" — shown once when Plus switches on (or gets longer). Same design as the bot and web app. */
@Composable
fun PlusCelebration(untilIso: String, onClose: () -> Unit) {
    val haptics = LocalHapticFeedback.current
    LaunchedEffect(Unit) { haptics.performHapticFeedback(HapticFeedbackType.LongPress) }
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    val day = remember(untilIso) {
        runCatching {
            java.time.format.DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.LONG).withLocale(locale)
                .format(java.time.Instant.parse(untilIso).atZone(java.time.ZoneId.systemDefault()))
        }.getOrDefault(untilIso.take(10))
    }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            Modifier.fillMaxSize()
                .background(Brush.radialGradient(listOf(Color(0x8C5B4CF0), Color(0xEB0A061E)), radius = 1400f))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClose),
            contentAlignment = Alignment.Center,
        ) {
            Confetti()
            val pop = remember { Animatable(0.6f) }
            LaunchedEffect(Unit) { pop.animateTo(1f, spring(dampingRatio = 0.55f, stiffness = 260f)) }
            Box(Modifier.padding(20.dp).widthIn(max = 380.dp).scale(pop.value), contentAlignment = Alignment.TopCenter) {
                Column(
                    Modifier.padding(top = 56.dp).fillMaxWidth().clip(RoundedCornerShape(28.dp))
                        .background(Brush.linearGradient(listOf(Color(0xFF5141E0), Color(0xFF2E2290), Color(0xFF1C1557))))
                        .border(1.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(28.dp))
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                        .padding(start = 22.dp, end = 22.dp, top = 70.dp, bottom = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(stringResource(R.string.plus_welcome_title), color = Color.White, fontSize = 24.sp, lineHeight = 30.sp,
                        fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(6.dp))
                    Text(stringResource(R.string.plus_until, day), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clip(RoundedCornerShape(14.dp)).background(Color.White.copy(alpha = 0.16f)).padding(horizontal = 12.dp, vertical = 5.dp))
                    Spacer(Modifier.height(16.dp))
                    listOf(R.string.perk_unlimited_likes, R.string.perk_likes, R.string.perk_rewind, R.string.perk_messages, R.string.perk_global)
                        .forEachIndexed { i, res -> PerkRow(stringResource(res), i) }
                    Spacer(Modifier.height(12.dp))
                    Text(stringResource(R.string.plus_start), color = Color(0xFF2B1600), fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Brush.linearGradient(listOf(Color(0xFFFFE08A), Gold2)))
                            .clickable(onClick = onClose).padding(vertical = 15.dp))
                }
                Medal()
            }
        }
    }
}

@Composable
private fun PerkRow(text: String, index: Int) {
    val a = remember { Animatable(0f) }
    LaunchedEffect(Unit) { kotlinx.coroutines.delay(350L + index * 90L); a.animateTo(1f, tween(380)) }
    Row(Modifier.fillMaxWidth().padding(vertical = 4.5.dp).graphicsLayer { alpha = a.value; translationX = (1f - a.value) * -24f },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(24.dp).clip(CircleShape).background(Brush.linearGradient(listOf(Indigo, Teal))), contentAlignment = Alignment.Center) {
            Text("✓", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold)
        }
        Text(text, color = Color.White, fontSize = 14.5.sp)
    }
}

/** Gold medal with a crown, a soft pulse and slowly turning light rays behind it. */
@Composable
private fun Medal() {
    val inf = rememberInfiniteTransition(label = "medal")
    val turn by inf.animateFloat(0f, 360f, infiniteRepeatable(tween(6000, easing = LinearEasing)), label = "turn")
    val pulse by inf.animateFloat(1f, 1.06f, infiniteRepeatable(tween(1100), RepeatMode.Reverse), label = "pulse")
    Box(Modifier.size(180.dp).offset(y = (-34).dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(180.dp).rotate(turn)) {
            val c = Offset(size.width / 2, size.height / 2)
            for (k in 0 until 3) drawArc(Brush.sweepGradient(listOf(Color.Transparent, Gold1.copy(alpha = 0.45f), Color.Transparent), c),
                startAngle = k * 120f, sweepAngle = 70f, useCenter = true)
        }
        Box(Modifier.size(112.dp).scale(pulse).clip(CircleShape).background(Brush.linearGradient(listOf(Gold1, Gold2, Gold3)))
            .border(6.dp, Color.White.copy(alpha = 0.18f), CircleShape), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(58.dp)) {   // crown (same shape as the bot and web app)
                val s = size.width / 24f
                val crown = Path().apply {
                    moveTo(3 * s, 7 * s); lineTo(7.5f * s, 11 * s); lineTo(12 * s, 4 * s); lineTo(16.5f * s, 11 * s); lineTo(21 * s, 7 * s)
                    lineTo(19 * s, 16 * s); lineTo(5 * s, 16 * s); close()
                }
                drawPath(crown, Color.White)
                drawRect(Color.White, topLeft = Offset(3 * s, 18 * s), size = Size(18 * s, 2 * s))
            }
        }
    }
}

/** Falling confetti. */
@Composable
private fun Confetti() {
    val pieces = remember { List(46) { Triple(Random.nextFloat(), Random.nextFloat() * 0.9f, 2.6f + Random.nextFloat() * 2.4f) } }
    val colors = listOf(Gold1, Gold2, Indigo, Teal, Color(0xFFFF6B9A), Color.White)
    val t = remember { Animatable(0f) }
    LaunchedEffect(Unit) { t.animateTo(6f, tween(6000, easing = LinearEasing)) }
    Canvas(Modifier.fillMaxSize()) {
        pieces.forEachIndexed { i, (x, delay, dur) ->
            val p = ((t.value - delay) / dur).coerceIn(0f, 1f)
            if (p <= 0f || p >= 1f) return@forEachIndexed
            val y = -20f + p * (size.height + 40f)
            rotateDraw(p * 720f + i * 37f, pivot = Offset(x * size.width, y)) {
                drawRect(colors[i % colors.size], topLeft = Offset(x * size.width - 4.5f * density, y - 7f * density), size = Size(9f * density, 14f * density))
            }
        }
    }
}
