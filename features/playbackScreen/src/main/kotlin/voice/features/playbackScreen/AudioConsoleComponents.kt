package voice.features.playbackScreen

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import voice.core.data.audio.AudioEffectPreference
import voice.core.data.audio.AudioEffectPreset
import voice.core.playback.misc.Decibel
import voice.core.ui.icons.VoiceIcons
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import voice.core.strings.R as StringsR

@Composable
internal fun GainArcDialCard(
  gain: Decibel,
  maxGain: Decibel,
  valueFormatted: String,
  onGainChange: (Decibel) -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val clampedGain = gain.value.coerceIn(0F, maxGain.value)
  val animatedFraction by animateFloatAsState(
    targetValue = if (maxGain.value > 0F) clampedGain / maxGain.value else 0F,
    label = "gainArc",
  )
  val currentOnGainChanged by rememberUpdatedState(onGainChange)
  val gainLabel = stringResource(StringsR.string.a11y_slider_volume_gain)

  fun applyFraction(fraction: Float) {
    val raw = fraction.coerceIn(0F, 1F) * maxGain.value
    currentOnGainChanged(Decibel(raw.snapHalfDb().coerceIn(0F, maxGain.value)))
  }

  Surface(
    modifier = modifier.height(166.dp),
    shape = RoundedCornerShape(18.dp),
    color = colors.surfaceContainerHigh,
  ) {
    Column(
      modifier = Modifier
        .fillMaxSize()
        .padding(horizontal = 10.dp, vertical = 10.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.SpaceBetween,
    ) {
      Box(
        modifier = Modifier
          .size(116.dp)
          .semantics {
            contentDescription = gainLabel
            stateDescription = valueFormatted
          }
          .pointerInput(maxGain.value) {
            awaitEachGesture {
              val down = awaitFirstDown(requireUnconsumed = false)
              down.consume()

              fun updateAt(offset: Offset) {
                val cx = size.width / 2F
                val cy = size.height / 2F
                val dx = offset.x - cx
                val dy = offset.y - cy
                if (dx * dx + dy * dy < 64F) return
                val deg = ((atan2(dy, dx) * 180.0 / PI).toFloat() + 360F) % 360F
                val rel = (deg - 150F + 360F) % 360F
                val arcDeg = when {
                  rel <= 240F -> rel
                  rel >= 300F -> 0F
                  else -> 240F
                }
                applyFraction(arcDeg / 240F)
              }

              updateAt(down.position)
              while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                change.consume()
                if (!change.pressed) break
                updateAt(change.position)
              }
            }
          },
        contentAlignment = Alignment.Center,
      ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
          val strokeWidth = 8.dp.toPx()
          val inset = strokeWidth / 2F + 8.dp.toPx()
          val arcSize = Size(size.width - inset * 2F, size.height - inset * 2F)
          val topLeft = Offset(inset, inset)
          val radius = arcSize.width / 2F
          val center = Offset(size.width / 2F, size.height / 2F)

          // Outer 25 tick marks around the 240-degree sweep
          val tickCount = 24
          for (i in 0..tickCount) {
            val tickFraction = i.toFloat() / tickCount
            val angleRad = Math.toRadians((150F + tickFraction * 240F).toDouble())
            val isMajor = i % 4 == 0
            val innerR = radius + strokeWidth * 0.72F
            val outerR = innerR + if (isMajor) 4.5.dp.toPx() else 2.5.dp.toPx()
            val start = Offset(
              center.x + (innerR * cos(angleRad)).toFloat(),
              center.y + (innerR * sin(angleRad)).toFloat(),
            )
            val end = Offset(
              center.x + (outerR * cos(angleRad)).toFloat(),
              center.y + (outerR * sin(angleRad)).toFloat(),
            )
            val lit = tickFraction <= animatedFraction + 0.005F && animatedFraction > 0F
            drawLine(
              color = if (lit) colors.primary else colors.outlineVariant.copy(alpha = 0.55F),
              start = start,
              end = end,
              strokeWidth = if (isMajor) 1.6.dp.toPx() else 1.dp.toPx(),
              cap = StrokeCap.Round,
            )
          }

          // Background track
          drawArc(
            color = colors.surfaceContainerHighest,
            startAngle = 150F,
            sweepAngle = 240F,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = Stroke(width = strokeWidth, cap = StrokeCap.Round),
          )

          // Active sweep arc (linear gradient avoids sweep-angle seam at 0 deg)
          if (animatedFraction > 0F) {
            drawArc(
              brush = Brush.linearGradient(
                colors = listOf(
                  colors.primary.copy(alpha = 0.72F),
                  colors.primary,
                  colors.tertiary,
                ),
              ),
              startAngle = 150F,
              sweepAngle = 240F * animatedFraction,
              useCenter = false,
              topLeft = topLeft,
              size = arcSize,
              style = Stroke(width = strokeWidth, cap = StrokeCap.Round),
            )
          }

          // Indicator bead at current angle
          val indicatorAngle = Math.toRadians((150F + 240F * animatedFraction).toDouble())
          val beadOffset = Offset(
            center.x + (radius * cos(indicatorAngle)).toFloat(),
            center.y + (radius * sin(indicatorAngle)).toFloat(),
          )
          drawCircle(
            color = colors.onPrimary,
            radius = 5.dp.toPx(),
            center = beadOffset,
          )
          drawCircle(
            color = colors.primary,
            radius = 3.dp.toPx(),
            center = beadOffset,
          )
        }

        Column(horizontalAlignment = Alignment.CenterHorizontally) {
          Text(
            text = if (clampedGain > 0F) "+$valueFormatted" else valueFormatted,
            style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
            fontWeight = FontWeight.Bold,
            color = if (clampedGain > 0F) colors.primary else colors.onSurface,
          )
          Text(
            text = stringResource(StringsR.string.playback_option_volume_boost),
            style = MaterialTheme.typography.labelSmall,
            color = colors.onSurfaceVariant,
          )
        }
      }

      // Precision 0.5 dB step buttons tucked cleanly under the arc opening
      Row(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        StepIconButton(
          icon = VoiceIcons.Remove,
          enabled = clampedGain > 0F,
          onClick = {
            onGainChange(Decibel((clampedGain - 0.5F).coerceIn(0F, maxGain.value)))
          },
        )
        StepIconButton(
          icon = VoiceIcons.Add,
          enabled = clampedGain < maxGain.value,
          onClick = {
            onGainChange(Decibel((clampedGain + 0.5F).coerceIn(0F, maxGain.value)))
          },
        )
      }
    }
  }
}

@Composable
private fun StepIconButton(
  icon: androidx.compose.ui.graphics.vector.ImageVector,
  enabled: Boolean,
  onClick: () -> Unit,
) {
  FilledTonalIconButton(
    onClick = onClick,
    enabled = enabled,
    modifier = Modifier.size(28.dp),
    colors = IconButtonDefaults.filledTonalIconButtonColors(
      containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
    ),
  ) {
    Icon(
      imageVector = icon,
      contentDescription = null,
      modifier = Modifier.size(16.dp),
    )
  }
}

@Composable
internal fun FrequencyResponseCard(
  bandGainsDb: List<Float>,
  enabled: Boolean,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val anim0 by animateFloatAsState(bandGainsDb.getOrElse(0) { 0F }, label = "b0")
  val anim1 by animateFloatAsState(bandGainsDb.getOrElse(1) { 0F }, label = "b1")
  val anim2 by animateFloatAsState(bandGainsDb.getOrElse(2) { 0F }, label = "b2")
  val anim3 by animateFloatAsState(bandGainsDb.getOrElse(3) { 0F }, label = "b3")
  val anim4 by animateFloatAsState(bandGainsDb.getOrElse(4) { 0F }, label = "b4")
  val gains = listOf(anim0, anim1, anim2, anim3, anim4)

  Surface(
    modifier = modifier.height(86.dp),
    shape = RoundedCornerShape(18.dp),
    color = colors.surfaceContainerHigh,
  ) {
    Canvas(
      modifier = Modifier
        .fillMaxSize()
        .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
      val midY = size.height / 2F
      val maxAmp = (size.height / 2F) - 6.dp.toPx()

      // 0 dB horizontal reference line
      drawLine(
        color = colors.outlineVariant.copy(alpha = 0.6F),
        start = Offset(0F, midY),
        end = Offset(size.width, midY),
        strokeWidth = 1.dp.toPx(),
        pathEffect = PathEffect.dashPathEffect(floatArrayOf(6F, 6F)),
      )

      val points = gains.mapIndexed { index, gain ->
        val x = if (gains.size > 1) size.width * index / (gains.size - 1) else size.width / 2F
        val norm = (gain / AudioEffectPreference.MAX_BAND_GAIN_DB).coerceIn(-1F, 1F)
        val y = midY - norm * maxAmp
        Offset(x, y)
      }

      points.forEach { pt ->
        drawLine(
          color = colors.outlineVariant.copy(alpha = 0.25F),
          start = Offset(pt.x, 0F),
          end = Offset(pt.x, size.height),
          strokeWidth = 1.dp.toPx(),
        )
      }

      val lineColor = if (enabled) colors.primary else colors.onSurfaceVariant.copy(alpha = 0.45F)
      val curvePath = Path().apply {
        moveTo(points.first().x, points.first().y)
        for (i in 0 until points.lastIndex) {
          val p0 = points[i]
          val p1 = points[i + 1]
          val midX = (p0.x + p1.x) / 2F
          cubicTo(midX, p0.y, midX, p1.y, p1.x, p1.y)
        }
      }

      val fillPath = Path().apply {
        addPath(curvePath)
        lineTo(points.last().x, midY)
        lineTo(points.first().x, midY)
        close()
      }

      drawPath(
        path = fillPath,
        brush = Brush.verticalGradient(
          colors = listOf(
            lineColor.copy(alpha = 0.25F),
            lineColor.copy(alpha = 0.04F),
          ),
        ),
      )

      drawPath(
        path = curvePath,
        color = lineColor,
        style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round),
      )

      points.forEachIndexed { index, pt ->
        val active = abs(gains[index]) >= 0.05F
        drawCircle(
          color = lineColor,
          radius = if (active) 4.dp.toPx() else 2.8.dp.toPx(),
          center = pt,
        )
        if (active) {
          drawCircle(
            color = colors.onPrimary,
            radius = 1.8.dp.toPx(),
            center = pt,
          )
        }
      }
    }
  }
}

@Composable
internal fun SmartLevelingConsoleCard(
  enabled: Boolean,
  supported: Boolean,
  onChange: (Boolean) -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val active = enabled && supported
  Surface(
    modifier = modifier.height(70.dp),
    shape = RoundedCornerShape(18.dp),
    color = if (active) colors.primaryContainer.copy(alpha = 0.55F) else colors.surfaceContainerHigh,
    border = if (active) BorderStroke(1.dp, colors.primary.copy(alpha = 0.45F)) else null,
  ) {
    Row(
      modifier = Modifier
        .fillMaxSize()
        .clickable(enabled = supported, role = Role.Switch) { onChange(!enabled) }
        .padding(horizontal = 12.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Column(
        modifier = Modifier.weight(1F),
        verticalArrangement = Arrangement.spacedBy(2.dp),
      ) {
        Text(
          text = stringResource(StringsR.string.playback_audio_effect_smart_leveling),
          style = MaterialTheme.typography.titleSmall,
          color = if (supported) colors.onSurface else colors.onSurfaceVariant.copy(alpha = 0.55F),
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          text = stringResource(
            when {
              !supported -> StringsR.string.playback_audio_effect_smart_leveling_unsupported
              active -> StringsR.string.playback_audio_effect_smart_leveling_on
              else -> StringsR.string.playback_audio_effect_smart_leveling_off
            },
          ),
          style = MaterialTheme.typography.labelSmall,
          color = when {
            !supported -> colors.onSurfaceVariant.copy(alpha = 0.45F)
            active -> colors.onPrimaryContainer.copy(alpha = 0.85F)
            else -> colors.onSurfaceVariant
          },
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      Switch(
        checked = active,
        enabled = supported,
        onCheckedChange = null,
      )
    }
  }
}

@Composable
internal fun PresetPillStrip(
  selectedPreset: AudioEffectPreset,
  customBandGainsDb: List<Float>,
  enabled: Boolean = true,
  onPresetSelect: (AudioEffectPreset) -> Unit,
) {
  val colors = MaterialTheme.colorScheme
  val listState = rememberLazyListState()
  LaunchedEffect(selectedPreset) {
    val idx = AudioEffectPreset.entries.indexOf(selectedPreset)
    if (idx >= 0) listState.animateScrollToItem(idx)
  }
  Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    LazyRow(
      state = listState,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      contentPadding = PaddingValues(horizontal = 2.dp),
    ) {
      items(AudioEffectPreset.entries, key = { it.name }) { preset ->
        val selected = preset == selectedPreset
        val highlighted = selected && enabled
        val previewGains = if (preset == AudioEffectPreset.CUSTOM && selected) {
          customBandGainsDb
        } else {
          preset.bandGainsDb
        }
        Surface(
          shape = CircleShape,
          color = if (highlighted) colors.primaryContainer else colors.surfaceContainerHigh,
          contentColor = if (highlighted) {
            colors.onPrimaryContainer
          } else {
            colors.onSurfaceVariant.copy(alpha = if (enabled) 1F else 0.45F)
          },
          border = if (highlighted) BorderStroke(1.dp, colors.primary) else null,
          enabled = enabled,
          onClick = { onPresetSelect(preset) },
        ) {
          Row(
            modifier = Modifier.padding(horizontal = 13.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
          ) {
            PresetMiniBars(
              bandGainsDb = previewGains,
              color = if (highlighted) colors.primary else colors.onSurfaceVariant.copy(alpha = if (enabled) 0.65F else 0.3F),
            )
            Text(
              text = stringResource(preset.titleRes()),
              style = MaterialTheme.typography.labelLarge,
              fontWeight = if (highlighted) FontWeight.SemiBold else FontWeight.Medium,
            )
          }
        }
      }
    }
    Text(
      text = stringResource(selectedPreset.descriptionRes()),
      style = MaterialTheme.typography.bodySmall,
      color = colors.onSurfaceVariant.copy(alpha = if (enabled) 1F else 0.45F),
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.padding(horizontal = 4.dp),
    )
  }
}

@Composable
private fun PresetMiniBars(
  bandGainsDb: List<Float>,
  color: Color,
) {
  Canvas(modifier = Modifier.size(width = 14.dp, height = 12.dp)) {
    val barCount = AudioEffectPreference.BAND_COUNT
    val gap = 1.5.dp.toPx()
    val barWidth = ((size.width - gap * (barCount - 1)) / barCount).coerceAtLeast(1F)
    val minH = 2.dp.toPx()
    val scale = if (bandGainsDb.any { abs(it) > 6F }) AudioEffectPreference.MAX_BAND_GAIN_DB else 6F
    for (i in 0 until barCount) {
      val gain = bandGainsDb.getOrElse(i) { 0F }
      val norm = ((gain + scale) / (scale * 2F)).coerceIn(0F, 1F)
      val barH = minH + norm * (size.height - minH)
      val x = i * (barWidth + gap)
      val y = size.height - barH
      drawRoundRect(
        color = color,
        topLeft = Offset(x, y),
        size = Size(barWidth, barH),
        cornerRadius = CornerRadius(barWidth / 2F, barWidth / 2F),
      )
    }
  }
}

@Composable
internal fun VerticalFaderBank(
  bandGainsDb: List<Float>,
  enabled: Boolean,
  onBandChange: (Int, Float) -> Unit,
) {
  val colors = MaterialTheme.colorScheme
  Surface(
    modifier = Modifier.fillMaxWidth(),
    shape = RoundedCornerShape(20.dp),
    color = colors.surfaceContainerHigh,
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 14.dp, vertical = 12.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = stringResource(StringsR.string.playback_audio_effect_eq_title),
          style = MaterialTheme.typography.titleSmall,
          modifier = Modifier.weight(1F),
        )
        Text(
          text = stringResource(StringsR.string.playback_audio_effect_eq_double_tap_hint),
          style = MaterialTheme.typography.labelSmall,
          color = colors.onSurfaceVariant,
        )
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        AudioEffectPreference.BAND_CENTER_FREQUENCIES_HZ.forEachIndexed { index, frequencyHz ->
          VerticalFaderChannel(
            frequencyLabel = formatFrequencyLabel(frequencyHz),
            gainDb = bandGainsDb.getOrElse(index) { 0F },
            enabled = enabled,
            onGainChange = { newDb -> onBandChange(index, newDb) },
            modifier = Modifier.weight(1F),
          )
        }
      }
    }
  }
}

@Composable
private fun VerticalFaderChannel(
  frequencyLabel: String,
  gainDb: Float,
  enabled: Boolean,
  onGainChange: (Float) -> Unit,
  modifier: Modifier = Modifier,
) {
  val colors = MaterialTheme.colorScheme
  val clamped = gainDb.coerceIn(AudioEffectPreference.MIN_BAND_GAIN_DB, AudioEffectPreference.MAX_BAND_GAIN_DB)
  val formattedGain = formatBandGainShort(clamped)
  val a11yLabel = stringResource(StringsR.string.a11y_slider_eq_band, frequencyLabel)
  val nonZero = abs(clamped) >= 0.05F
  val currentOnGainChanged by rememberUpdatedState(onGainChange)
  var lastTapUpMillis by remember { mutableLongStateOf(0L) }

  Column(
    modifier = modifier,
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    Text(
      text = formattedGain,
      style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
      color = when {
        !enabled -> colors.onSurfaceVariant.copy(alpha = 0.45F)
        clamped > 0.05F -> colors.primary
        clamped < -0.05F -> colors.tertiary
        else -> colors.onSurfaceVariant
      },
      fontWeight = if (nonZero) FontWeight.SemiBold else FontWeight.Normal,
      textAlign = TextAlign.Center,
      maxLines = 1,
    )

    Box(
      modifier = Modifier
        .fillMaxWidth()
        .height(148.dp)
        .clip(RoundedCornerShape(12.dp))
        .semantics {
          contentDescription = a11yLabel
          stateDescription = "$formattedGain dB"
        }
        .pointerInput(enabled) {
          if (!enabled) return@pointerInput
          awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            down.consume()

            fun updateFromY(y: Float) {
              val padPx = 10.dp.toPx()
              val usable = (size.height - padPx * 2F).coerceAtLeast(1F)
              val fractionTopToBottom = ((y - padPx) / usable).coerceIn(0F, 1F)
              val raw = AudioEffectPreference.MAX_BAND_GAIN_DB -
                fractionTopToBottom * (AudioEffectPreference.MAX_BAND_GAIN_DB - AudioEffectPreference.MIN_BAND_GAIN_DB)
              val snapped = raw.snapHalfDb().coerceIn(
                AudioEffectPreference.MIN_BAND_GAIN_DB,
                AudioEffectPreference.MAX_BAND_GAIN_DB,
              )
              currentOnGainChanged(snapped)
            }

            var dragged = false
            while (true) {
              val event = awaitPointerEvent()
              val change = event.changes.firstOrNull { it.id == down.id } ?: break
              if (!change.pressed) {
                change.consume()
                if (!dragged) {
                  val now = change.uptimeMillis
                  if (now - lastTapUpMillis <= 280L) {
                    lastTapUpMillis = 0L
                    currentOnGainChanged(0F)
                  } else {
                    lastTapUpMillis = now
                    updateFromY(change.position.y)
                  }
                } else {
                  lastTapUpMillis = 0L
                }
                break
              }
              if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) {
                dragged = true
              }
              change.consume()
              if (dragged) {
                updateFromY(change.position.y)
              }
            }
          }
        },
      contentAlignment = Alignment.Center,
    ) {
      Canvas(modifier = Modifier.fillMaxSize()) {
        val pad = 10.dp.toPx()
        val usable = (size.height - pad * 2F).coerceAtLeast(1F)
        val cx = size.width / 2F
        val midY = pad + usable / 2F

        // Scale notches along the sides of the fader track
        for (step in -2..2) {
          val y = midY - (step / 2F) * (usable / 2F)
          val tickLen = if (step == 0) 14.dp.toPx() else 7.dp.toPx()
          drawLine(
            color = if (step == 0) colors.outlineVariant else colors.outlineVariant.copy(alpha = 0.45F),
            start = Offset(cx - tickLen, y),
            end = Offset(cx + tickLen, y),
            strokeWidth = if (step == 0) 1.5.dp.toPx() else 1.dp.toPx(),
            cap = StrokeCap.Round,
          )
        }

        // Recessed fader groove
        val grooveWidth = 6.dp.toPx()
        drawRoundRect(
          color = colors.surfaceContainerHighest,
          topLeft = Offset(cx - grooveWidth / 2F, pad),
          size = Size(grooveWidth, usable),
          cornerRadius = CornerRadius(grooveWidth / 2F, grooveWidth / 2F),
        )

        // Normalized knob center
        val norm = (clamped - AudioEffectPreference.MIN_BAND_GAIN_DB) /
          (AudioEffectPreference.MAX_BAND_GAIN_DB - AudioEffectPreference.MIN_BAND_GAIN_DB)
        val knobY = pad + (1F - norm) * usable

        // Bidirectional fill from 0 dB center line
        if (nonZero) {
          val topY = minOf(midY, knobY)
          val fillH = abs(knobY - midY)
          val barColor = when {
            !enabled -> colors.onSurfaceVariant.copy(alpha = 0.35F)
            clamped > 0F -> colors.primary
            else -> colors.tertiary
          }
          drawRoundRect(
            color = barColor,
            topLeft = Offset(cx - grooveWidth / 2F, topY),
            size = Size(grooveWidth, fillH),
            cornerRadius = CornerRadius(grooveWidth / 2F, grooveWidth / 2F),
          )
        }

        // Console fader cap
        val capW = 28.dp.toPx()
        val capH = 14.dp.toPx()
        val capTop = knobY - capH / 2F
        val capLeft = cx - capW / 2F
        val capColor = when {
          !enabled -> colors.surfaceContainer
          nonZero -> colors.primaryContainer
          else -> colors.surfaceBright
        }
        drawRoundRect(
          color = capColor,
          topLeft = Offset(capLeft, capTop),
          size = Size(capW, capH),
          cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx()),
        )
        drawLine(
          color = if (nonZero) colors.primary else colors.onSurfaceVariant,
          start = Offset(capLeft + 5.dp.toPx(), knobY),
          end = Offset(capLeft + capW - 5.dp.toPx(), knobY),
          strokeWidth = 2.dp.toPx(),
          cap = StrokeCap.Round,
        )
      }
    }

    Text(
      text = frequencyLabel,
      style = MaterialTheme.typography.labelSmall,
      color = colors.onSurfaceVariant,
      maxLines = 1,
    )
  }
}

private fun Float.snapHalfDb(): Float = (this * 2F).roundToInt() / 2F

private fun formatFrequencyLabel(frequencyHz: Int): String {
  return if (frequencyHz >= 1_000) {
    "${frequencyHz / 1_000}kHz"
  } else {
    "${frequencyHz}Hz"
  }
}

private fun formatBandGainShort(gainDb: Float): String {
  val clean = if (abs(gainDb) < 0.05F) 0F else gainDb
  val formatted = String.format(Locale.US, "%.1f", clean)
  return if (clean > 0F) "+$formatted" else formatted
}

internal fun AudioEffectPreset.titleRes(): Int = when (this) {
  AudioEffectPreset.ORIGINAL -> StringsR.string.playback_audio_effect_preset_original
  AudioEffectPreset.VOICE_CLARITY -> StringsR.string.playback_audio_effect_preset_voice_clarity
  AudioEffectPreset.AUDIO_DRAMA -> StringsR.string.playback_audio_effect_preset_audio_drama
  AudioEffectPreset.PODCAST_WARMTH -> StringsR.string.playback_audio_effect_preset_podcast_warmth
  AudioEffectPreset.NIGHT_SLEEP -> StringsR.string.playback_audio_effect_preset_night_sleep
  AudioEffectPreset.CAR_ENHANCE -> StringsR.string.playback_audio_effect_preset_car_enhance
  AudioEffectPreset.BASS_DEPTH -> StringsR.string.playback_audio_effect_preset_bass_depth
  AudioEffectPreset.TREBLE_AIR -> StringsR.string.playback_audio_effect_preset_treble_air
  AudioEffectPreset.OPEN_HALL -> StringsR.string.playback_audio_effect_preset_open_hall
  AudioEffectPreset.VINTAGE_TAPE -> StringsR.string.playback_audio_effect_preset_vintage_tape
  AudioEffectPreset.CUSTOM -> StringsR.string.playback_audio_effect_preset_custom
}

internal fun AudioEffectPreset.descriptionRes(): Int = when (this) {
  AudioEffectPreset.ORIGINAL -> StringsR.string.playback_audio_effect_preset_original_desc
  AudioEffectPreset.VOICE_CLARITY -> StringsR.string.playback_audio_effect_preset_voice_clarity_desc
  AudioEffectPreset.AUDIO_DRAMA -> StringsR.string.playback_audio_effect_preset_audio_drama_desc
  AudioEffectPreset.PODCAST_WARMTH -> StringsR.string.playback_audio_effect_preset_podcast_warmth_desc
  AudioEffectPreset.NIGHT_SLEEP -> StringsR.string.playback_audio_effect_preset_night_sleep_desc
  AudioEffectPreset.CAR_ENHANCE -> StringsR.string.playback_audio_effect_preset_car_enhance_desc
  AudioEffectPreset.BASS_DEPTH -> StringsR.string.playback_audio_effect_preset_bass_depth_desc
  AudioEffectPreset.TREBLE_AIR -> StringsR.string.playback_audio_effect_preset_treble_air_desc
  AudioEffectPreset.OPEN_HALL -> StringsR.string.playback_audio_effect_preset_open_hall_desc
  AudioEffectPreset.VINTAGE_TAPE -> StringsR.string.playback_audio_effect_preset_vintage_tape_desc
  AudioEffectPreset.CUSTOM -> StringsR.string.playback_audio_effect_preset_custom_desc
}
