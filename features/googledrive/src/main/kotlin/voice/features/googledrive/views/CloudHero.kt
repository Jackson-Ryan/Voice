@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package voice.features.googledrive.views

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import voice.core.ui.R as UiR
import voice.core.ui.ShapedIcon

@Composable
internal fun CloudHero(
  clock: () -> Float,
  modifier: Modifier = Modifier,
  syncing: Boolean = false,
  onTap: (() -> Unit)? = null,
) {
  val colors = MaterialTheme.colorScheme
  val haptics = LocalHapticFeedback.current
  val scope = rememberCoroutineScope()
  val toss = remember { Animatable(0F) }
  val sparklePath = remember { Path() }
  LaunchedEffect(toss) {
    // ux: says hello once the screen has floated in
    delay(450)
    val _ = toss.animateTo(0.65F, spring(dampingRatio = 0.45F, stiffness = 420F))
    val _ = toss.animateTo(0F, spring(dampingRatio = 0.42F, stiffness = 220F))
  }
  BoxWithConstraints(
    modifier =
      modifier
        // a11y: tapping is just for fun, so it's hidden from accessibility services
        .clearAndSetSemantics {}
        .pointerInput(onTap) {
          detectTapGestures {
            haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
            scope.launch {
              toss.snapTo(0F)
              val _ = toss.animateTo(1F, spring(dampingRatio = 0.35F, stiffness = 420F))
              val _ = toss.animateTo(0F, spring(dampingRatio = 0.42F, stiffness = 220F))
            }
            onTap?.invoke()
          }
        },
    contentAlignment = Alignment.Center,
  ) {
    val size = min(min(maxWidth, maxHeight) * 0.62F, 220.dp)
    val orbitSpeed = if (syncing) 0.95F else 0.42F
    Canvas(Modifier.size(size * 1.55F)) {
      val seconds = clock()
      val burst = toss.value
      val center = Offset(this.size.width / 2F, this.size.height / 2F)
      val rx = this.size.minDimension / 2F * (0.92F + burst * 0.12F)
      val ry = rx * 0.46F
      drawOrbitRing(
        center = center,
        rx = rx,
        ry = ry,
        color = colors.outlineVariant.copy(alpha = if (syncing) 0.6F else 0.35F),
        seconds = seconds,
      )
      drawSparkles(
        path = sparklePath,
        center = center,
        radius = rx,
        seconds = seconds,
        burst = burst,
        colors = colors,
      )
      drawOrbitingBooks(
        center = center,
        rx = rx,
        ry = ry,
        seconds = seconds,
        orbitSpeed = orbitSpeed,
        burst = burst,
        colors = colors,
        frontLayer = false,
      )
    }
    ShapedIcon(
      icon = UiR.drawable.ic_cloud,
      shape = MaterialShapes.Clover4Leaf,
      containerColor = colors.primaryContainer,
      contentColor = colors.onPrimaryContainer,
      size = size * 0.72F,
      shapeRotation = clock() * (if (syncing) 28F else 10F) + toss.value * 18F,
      modifier =
        Modifier.graphicsLayer {
          val seconds = clock()
          val burst = toss.value
          translationY = sin(seconds * 1.6F) * 5.dp.toPx() - burst * 10.dp.toPx()
          scaleX = 1F + burst * 0.14F
          scaleY = 1F + burst * 0.14F
          rotationZ = -burst * 8F
        },
    )
    Canvas(Modifier.size(size * 1.55F)) {
      val seconds = clock()
      val burst = toss.value
      val center = Offset(this.size.width / 2F, this.size.height / 2F)
      val rx = this.size.minDimension / 2F * (0.92F + burst * 0.12F)
      val ry = rx * 0.46F
      drawOrbitingBooks(
        center = center,
        rx = rx,
        ry = ry,
        seconds = seconds,
        orbitSpeed = orbitSpeed,
        burst = burst,
        colors = colors,
        frontLayer = true,
      )
    }
  }
}

private fun DrawScope.drawOrbitRing(
  center: Offset,
  rx: Float,
  ry: Float,
  color: Color,
  seconds: Float,
) {
  rotate(degrees = -10F, pivot = center) {
    drawOval(
      color = color,
      topLeft = Offset(center.x - rx, center.y - ry),
      size = Size(rx * 2F, ry * 2F),
      style =
        Stroke(
          width = 1.5.dp.toPx(),
          pathEffect = PathEffect.dashPathEffect(floatArrayOf(10F, 12F), phase = seconds * 24F),
        ),
    )
  }
}

private fun DrawScope.drawSparkles(
  path: Path,
  center: Offset,
  radius: Float,
  seconds: Float,
  burst: Float,
  colors: ColorScheme,
) {
  SPARKLES.forEachIndexed { index, sparkle ->
    val pulse = 0.55F + 0.45F * sin(seconds * 2.4F + index * 1.7F)
    val starSize = radius * sparkle.scale * (0.65F + pulse * 0.45F + burst * 0.35F)
    val pos =
      Offset(
        x = center.x + sparkle.x * radius * (1F + burst * 0.16F),
        y = center.y + sparkle.y * radius * (1F + burst * 0.16F),
      )
    val tint = sparkle.color(colors).copy(alpha = (0.45F + 0.55F * pulse).coerceIn(0F, 1F))
    path.reset()
    path.moveTo(pos.x, pos.y - starSize)
    path.quadraticTo(pos.x, pos.y, pos.x + starSize, pos.y)
    path.quadraticTo(pos.x, pos.y, pos.x, pos.y + starSize)
    path.quadraticTo(pos.x, pos.y, pos.x - starSize, pos.y)
    path.quadraticTo(pos.x, pos.y, pos.x, pos.y - starSize)
    path.close()
    drawPath(path = path, color = tint)
  }
}

private fun DrawScope.drawOrbitingBooks(
  center: Offset,
  rx: Float,
  ry: Float,
  seconds: Float,
  orbitSpeed: Float,
  burst: Float,
  colors: ColorScheme,
  frontLayer: Boolean,
) {
  ORBIT_BOOKS.forEachIndexed { index, book ->
    val angle = seconds * orbitSpeed + index * 2F * PI.toFloat() / ORBIT_BOOKS.size
    val sinAngle = sin(angle)
    val isFront = sinAngle >= 0F
    if (isFront != frontLayer) return@forEachIndexed
    val depth = (sinAngle + 1F) / 2F
    val scale = 0.78F + depth * 0.36F
    val bob = sin(seconds * 2.1F + index * 1.9F) * rx * 0.045F - burst * rx * 0.16F
    val position =
      Offset(
        x = center.x + cos(angle) * rx,
        y = center.y + sinAngle * ry + bob,
      )
    val width = rx * 0.2F * scale
    val height = rx * 0.27F * scale
    val (coverColor, inkColor) = book.colors(colors)
    val alpha = 0.78F + depth * 0.22F
    val topLeft = Offset(position.x - width / 2F, position.y - height / 2F)
    rotate(
      degrees = sin(seconds * 1.4F + index) * 8F + book.tilt * (1F + burst),
      pivot = position,
    ) {
      drawRoundRect(
        color = coverColor.copy(alpha = alpha),
        topLeft = topLeft,
        size = Size(width, height),
        cornerRadius = CornerRadius(width * 0.22F),
      )
      drawRoundRect(
        color = inkColor.copy(alpha = alpha * 0.28F),
        topLeft = Offset(topLeft.x + width * 0.14F, topLeft.y + height * 0.12F),
        size = Size(width * 0.11F, height * 0.76F),
        cornerRadius = CornerRadius(width * 0.05F),
      )
      val barWidth = width * 0.1F
      val gap = width * 0.07F
      val barsLeft = topLeft.x + width * 0.38F
      repeat(3) { bar ->
        val level = 0.45F + 0.55F * sin(seconds * (4F + bar * 0.7F) + index + bar * 1.5F)
        val barHeight = height * (0.16F + 0.3F * level)
        drawRoundRect(
          color = inkColor.copy(alpha = alpha * 0.9F),
          topLeft =
            Offset(
              x = barsLeft + bar * (barWidth + gap),
              y = topLeft.y + height * 0.5F - barHeight / 2F,
            ),
          size = Size(barWidth, barHeight),
          cornerRadius = CornerRadius(barWidth / 2F),
        )
      }
    }
  }
}

private enum class OrbitBookColor {
  Tertiary,
  Secondary,
  Primary,
}

private data class OrbitBook(
  val tilt: Float,
  val color: OrbitBookColor,
) {
  fun colors(scheme: ColorScheme): Pair<Color, Color> =
    when (color) {
      OrbitBookColor.Tertiary -> scheme.tertiary to scheme.onTertiary
      OrbitBookColor.Secondary -> scheme.secondary to scheme.onSecondary
      OrbitBookColor.Primary -> scheme.primary to scheme.onPrimary
    }
}

private val ORBIT_BOOKS =
  listOf(
    OrbitBook(tilt = -8F, color = OrbitBookColor.Tertiary),
    OrbitBook(tilt = 6F, color = OrbitBookColor.Secondary),
    OrbitBook(tilt = -4F, color = OrbitBookColor.Primary),
  )

private data class HeroSparkle(
  val x: Float,
  val y: Float,
  val scale: Float,
  val color: OrbitBookColor,
) {
  fun color(scheme: ColorScheme): Color =
    when (color) {
      OrbitBookColor.Tertiary -> scheme.tertiary
      OrbitBookColor.Secondary -> scheme.secondary
      OrbitBookColor.Primary -> scheme.primary
    }
}

private val SPARKLES =
  listOf(
    HeroSparkle(x = -0.82F, y = -0.58F, scale = 0.085F, color = OrbitBookColor.Tertiary),
    HeroSparkle(x = 0.86F, y = -0.5F, scale = 0.07F, color = OrbitBookColor.Primary),
    HeroSparkle(x = -0.75F, y = 0.62F, scale = 0.065F, color = OrbitBookColor.Secondary),
    HeroSparkle(x = 0.78F, y = 0.56F, scale = 0.08F, color = OrbitBookColor.Tertiary),
  )
