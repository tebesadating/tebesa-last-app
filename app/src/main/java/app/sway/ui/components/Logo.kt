package app.sway.ui.components

import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp

// The Tebesa emblem. The opening animation (SplashScreen) and the logo (SwayMark) both draw these shapes.
internal val LOGO_LEFT = listOf(
    "M114 63a28 28 0 1 0 56 0a28 28 0 1 0 -56 0Z",
    "M65 246 C65 175 91 126 142 126 C188 126 220 157 230 194 C211 169 191 158 168 158 C144 158 126 172 119 195 L119 246 C119 258 111 266 98 266 C78 266 65 258 65 246Z",
    "M168 158 C201 158 220 180 220 205 C220 231 203 249 182 260 C171 266 160 259 160 248 C160 239 166 231 175 225 C185 218 190 211 190 202 C190 191 181 184 168 184 C151 184 140 193 134 205 C126 219 116 220 108 211 C101 203 104 190 113 180 C126 165 144 158 168 158Z",
)
internal val LOGO_RIGHT = listOf(
    "M274 63a28 28 0 1 0 56 0a28 28 0 1 0 -56 0Z",
    "M230 194 C240 157 272 126 318 126 C369 126 395 175 395 246 C395 258 382 266 362 266 C349 266 341 258 341 246 L341 195 C334 172 316 158 292 158 C269 158 249 169 230 194Z",
    "M292 158 C316 158 334 165 347 180 C356 190 359 203 352 211 C344 220 334 219 326 205 C320 193 309 184 292 184 C279 184 270 191 270 202 C270 211 275 218 285 225 C294 231 300 239 300 248 C300 259 289 266 278 260 C257 249 240 231 240 205 C240 180 259 158 292 158Z",
)
internal const val LOGO_HEART = "M230 158 C247 139 274 139 292 158 C310 139 337 139 354 158 C376 183 359 213 334 233 L292 268 L250 233 C225 213 208 183 230 158Z"
internal val LOGO_PURPLE = intArrayOf(0xFF4536CF.toInt(), 0xFF5B4CF0.toInt(), 0xFF7B6FF6.toInt())
internal val LOGO_TEAL = intArrayOf(0xFF0E9F92.toInt(), 0xFF14B8A6.toInt(), 0xFF3CD3C0.toInt())

internal class LogoShape(val path: android.graphics.Path, val paint: Paint)

internal fun logoPath(d: String) = PathParser().parsePathString(d).toPath().asAndroidPath()

internal fun logoShapes(list: List<String>, colors: IntArray, middle: Float) = list.map { d ->
    val path = logoPath(d)
    val b = RectF().also { path.computeBounds(it, true) }
    LogoShape(path, Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(b.left, b.top, b.right, b.bottom, colors, floatArrayOf(0f, middle, 1f), Shader.TileMode.CLAMP)
    })
}

/** The logo: the emblem cropped onto a white rounded tile, so it reads on any background. */
@Composable
fun SwayMark(size: Dp) {
    val left = remember { logoShapes(LOGO_LEFT, LOGO_PURPLE, .48f) }
    val right = remember { logoShapes(LOGO_RIGHT, LOGO_TEAL, .55f) }
    val heart = remember { logoPath(LOGO_HEART) }
    val white = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE } }
    Canvas(Modifier.size(size)) {
        val k = this.size.width / 440f
        val r = CornerRadius(104f * k)
        drawRoundRect(Color.White, cornerRadius = r)
        drawRoundRect(Color(0xFFE6E1F7), Offset(2f * k, 2f * k), Size(436f * k, 436f * k), r, Stroke(4f * k))
        drawIntoCanvas {
            val c = it.nativeCanvas
            c.save(); c.scale(k, k); c.translate(-10f, 70f)
            (left + right).forEach { s -> c.drawPath(s.path, s.paint) }
            c.drawPath(heart, white)
            c.restore()
        }
    }
}
