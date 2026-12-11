package app.sway.ui.screens

import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.res.ResourcesCompat
import app.sway.R
import app.sway.ui.components.LOGO_HEART
import app.sway.ui.components.LOGO_LEFT
import app.sway.ui.components.LOGO_PURPLE
import app.sway.ui.components.LOGO_RIGHT
import app.sway.ui.components.LOGO_TEAL
import app.sway.ui.components.logoPath
import app.sway.ui.components.logoShapes
import kotlinx.coroutines.delay

// The opening animation: two people come together, the heart appears, then the word.
// Shapes, colors and timing match tools/splash.html (the web version).
private val WORD = intArrayOf(0xFF5B4CF0.toInt(), 0xFF3C7BD0.toInt(), 0xFF14B8A6.toInt())
private const val VIEW_X = 35f
private const val VIEW_Y = 10f
private const val VIEW_W = 647f
private const val VIEW_H = 290f
private const val END_MS = 2100

private val Smooth = CubicBezierEasing(.22f, .8f, .25f, 1f)
private val EaseOut = CubicBezierEasing(0f, 0f, .58f, 1f)

private fun part(t: Float, start: Float, length: Float, easing: Easing) = easing.transform(((t - start) / length).coerceIn(0f, 1f))

@Composable
fun SplashScreen(onDone: () -> Unit) {
    val time = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        time.animateTo(END_MS.toFloat(), tween(END_MS, easing = LinearEasing))
        delay(600)
        onDone()
    }
    val context = LocalContext.current
    val left = remember { logoShapes(LOGO_LEFT, LOGO_PURPLE, .48f) }
    val right = remember { logoShapes(LOGO_RIGHT, LOGO_TEAL, .55f) }
    val heart = remember { logoPath(LOGO_HEART) }
    val white = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE } }
    val word = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = ResourcesCompat.getFont(context, R.font.tebesa_rounded)
            textSize = 132f
            letterSpacing = -7f / 132f
            shader = LinearGradient(425f, 0f, 425f + measureText("besa"), 0f, WORD, floatArrayOf(0f, .55f, 1f), Shader.TileMode.CLAMP)
        }
    }

    Box(Modifier.fillMaxSize().background(Color.White), contentAlignment = Alignment.Center) {
        Canvas(Modifier.widthIn(max = 560.dp).fillMaxWidth(.84f).aspectRatio(VIEW_W / VIEW_H)) {
            val t = time.value
            val join = part(t, 0f, 1350f, Smooth)
            val beat = part(t, 1050f, 550f, EaseOut)
            val text = part(t, 1350f, 750f, Smooth)
            drawIntoCanvas {
                val c = it.nativeCanvas
                c.save()
                c.scale(size.width / VIEW_W, size.width / VIEW_W)
                c.translate(-VIEW_X, -VIEW_Y)

                c.save(); c.translate(-115f * (1 - join), 0f); left.forEach { s -> c.drawPath(s.path, s.paint) }; c.restore()
                c.save(); c.translate(115f * (1 - join), 0f); right.forEach { s -> c.drawPath(s.path, s.paint) }; c.restore()

                white.alpha = (255 * beat).toInt()
                val k = .65f + .35f * beat
                c.save(); c.scale(k, k, 292f, 206f); c.drawPath(heart, white); c.restore()

                word.alpha = (255 * text).toInt()
                c.save(); c.translate(24f * (1 - text), 0f); c.drawText("besa", 425f, 225f, word); c.restore()
                c.restore()
            }
        }
    }
}
