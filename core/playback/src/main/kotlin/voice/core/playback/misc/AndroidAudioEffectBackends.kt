package voice.core.playback.misc

import android.media.audiofx.AudioEffect
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import voice.core.data.audio.AudioEffectPreference
import voice.core.logging.api.Logger
import kotlin.math.ln
import kotlin.math.roundToInt

internal fun mapUiBandGainsToHardwareLevelsMb(
  uiGainsDb: List<Float>,
  uiCenterFrequenciesHz: List<Int>,
  hardwareCenterFrequenciesHz: List<Float>,
  minLevelMb: Short,
  maxLevelMb: Short,
): List<Short> {
  if (hardwareCenterFrequenciesHz.isEmpty()) return emptyList()
  val safeUiGains = if (uiGainsDb.isEmpty()) listOf(0F) else uiGainsDb
  val safeUiFreqs = uiCenterFrequenciesHz.take(safeUiGains.size)
  if (safeUiFreqs.isEmpty()) return List(hardwareCenterFrequenciesHz.size) { 0 }

  val logUiFreqs = safeUiFreqs.map { ln(it.coerceAtLeast(1).toFloat()) }
  return hardwareCenterFrequenciesHz.map { hwFreqHz ->
    val logHw = ln(hwFreqHz.coerceAtLeast(1F))
    val interpolatedDb = when {
      logHw <= logUiFreqs.first() -> safeUiGains.first()
      logHw >= logUiFreqs.last() -> safeUiGains.last()
      else -> {
        var idx = 0
        while (idx < logUiFreqs.lastIndex - 1 && logHw > logUiFreqs[idx + 1]) {
          idx++
        }
        val f0 = logUiFreqs[idx]
        val f1 = logUiFreqs[idx + 1]
        val t = if (f1 > f0) ((logHw - f0) / (f1 - f0)).coerceIn(0F, 1F) else 0F
        safeUiGains[idx] + (safeUiGains[idx + 1] - safeUiGains[idx]) * t
      }
    }
    val safeDb = if (interpolatedDb.isFinite()) interpolatedDb else 0F
    (safeDb * 100F).roundToInt().coerceIn(minLevelMb.toInt(), maxLevelMb.toInt()).toShort()
  }
}

internal class AndroidAudioEffectBackendFactory : AudioEffectBackendFactory {

  override fun createDynamicsProcessing(audioSession: Int): AudioEffectBackend? {
    var effect: DynamicsProcessing? = null
    return try {
      effect = DynamicsProcessing(0, audioSession, AudioEffectDynamicsConfig.buildConfig())
      val status = effect.setEnabled(true)
      check(status == AudioEffect.SUCCESS) { "DynamicsProcessing enable failed with status=$status" }
      DynamicsProcessingBackend(effect)
    } catch (e: Throwable) {
      if (e is VirtualMachineError) throw e
      releaseSafely { effect?.release() }
      Logger.w(e, "DynamicsProcessing unavailable for session=$audioSession; falling back to legacy Equalizer")
      null
    }
  }

  override fun createLegacyEqualizer(audioSession: Int): AudioEffectBackend? {
    var equalizer: Equalizer? = null
    return try {
      equalizer = Equalizer(0, audioSession)
      val bandCount = equalizer.numberOfBands.toInt()
      val range = equalizer.bandLevelRange
      check(bandCount > 0 && range != null && range.size >= 2 && range[1] > range[0]) {
        "Invalid Equalizer capabilities: bands=$bandCount, range=${range?.contentToString()}"
      }
      val centerFreqsHz = List(bandCount) { band ->
        (equalizer.getCenterFreq(band.toShort()) / 1_000F).coerceAtLeast(1F)
      }
      val status = equalizer.setEnabled(true)
      check(status == AudioEffect.SUCCESS) { "Equalizer enable failed with status=$status" }
      LegacyEqualizerBackend(
        audioSession = audioSession,
        equalizer = equalizer,
        centerFrequenciesHz = centerFreqsHz,
        minLevelMb = range[0],
        maxLevelMb = range[1],
      )
    } catch (e: Throwable) {
      if (e is VirtualMachineError) throw e
      releaseSafely { equalizer?.release() }
      Logger.w(e, "Legacy Equalizer unavailable for session=$audioSession; falling back to LoudnessEnhancer")
      null
    }
  }

  override fun createLoudnessEnhancer(audioSession: Int): AudioEffectBackend? {
    return createEnabledLoudnessEnhancer(audioSession)?.let(::LoudnessEnhancerBackend)
  }

  private class DynamicsProcessingBackend(private val processing: DynamicsProcessing) : AudioEffectBackend {
    override val tier: AudioEffectTier = AudioEffectTier.FULL

    override fun apply(
      gain: Decibel,
      preference: AudioEffectPreference,
    ) {
      val normalized = preference.normalized()
      processing.setInputGainAllChannelsTo(gain.clamped().value)
      processing.setPreEqAllChannelsTo(AudioEffectDynamicsConfig.buildPreEq(normalized.bandGainsDb))
      processing.setMbcAllChannelsTo(AudioEffectDynamicsConfig.buildMbc(normalized.smartLeveling))
      processing.setLimiterAllChannelsTo(AudioEffectDynamicsConfig.buildLimiter())
      ensureEnabled(processing.enabled, "DynamicsProcessing") { processing.setEnabled(true) }
    }

    override fun release() {
      releaseSafely { processing.release() }
    }
  }

  private class LegacyEqualizerBackend(
    private val audioSession: Int,
    private val equalizer: Equalizer,
    private val centerFrequenciesHz: List<Float>,
    private val minLevelMb: Short,
    private val maxLevelMb: Short,
  ) : AudioEffectBackend {
    override val tier: AudioEffectTier = AudioEffectTier.LEGACY_EQ
    private var loudnessEnhancer: LoudnessEnhancer? = null
    private var loudnessEnhancerUnavailable: Boolean = false

    override fun apply(
      gain: Decibel,
      preference: AudioEffectPreference,
    ) {
      val normalized = preference.normalized()
      val bandLevelsMb = mapUiBandGainsToHardwareLevelsMb(
        uiGainsDb = normalized.bandGainsDb,
        uiCenterFrequenciesHz = AudioEffectPreference.BAND_CENTER_FREQUENCIES_HZ,
        hardwareCenterFrequenciesHz = centerFrequenciesHz,
        minLevelMb = minLevelMb,
        maxLevelMb = maxLevelMb,
      )
      bandLevelsMb.forEachIndexed { index, levelMb ->
        equalizer.setBandLevel(index.toShort(), levelMb)
      }
      ensureEnabled(equalizer.enabled, "Equalizer") { equalizer.setEnabled(true) }
      applyGainIfSupported(gain)
    }

    private fun applyGainIfSupported(gain: Decibel) {
      val clampedGain = gain.clamped()
      if (loudnessEnhancer == null) {
        if (clampedGain == Decibel.Zero || loudnessEnhancerUnavailable) return
        loudnessEnhancer = createEnabledLoudnessEnhancer(audioSession)
        if (loudnessEnhancer == null) {
          loudnessEnhancerUnavailable = true
          return
        }
      }
      try {
        loudnessEnhancer?.setTargetGain(clampedGain.milliBel)
      } catch (e: VirtualMachineError) {
        throw e
      } catch (e: Throwable) {
        releaseSafely { loudnessEnhancer?.release() }
        loudnessEnhancer = null
        loudnessEnhancerUnavailable = true
        Logger.w(e, "Companion LoudnessEnhancer apply failed for session=$audioSession")
      }
    }

    override fun release() {
      releaseSafely { equalizer.release() }
      releaseSafely { loudnessEnhancer?.release() }
      loudnessEnhancer = null
    }
  }

  private class LoudnessEnhancerBackend(private val enhancer: LoudnessEnhancer) : AudioEffectBackend {
    override val tier: AudioEffectTier = AudioEffectTier.GAIN_ONLY

    override fun apply(
      gain: Decibel,
      preference: AudioEffectPreference,
    ) {
      enhancer.setTargetGain(gain.clamped().milliBel)
    }

    override fun release() {
      releaseSafely { enhancer.release() }
    }
  }
}

private fun createEnabledLoudnessEnhancer(audioSession: Int): LoudnessEnhancer? {
  var enhancer: LoudnessEnhancer? = null
  return try {
    enhancer = LoudnessEnhancer(audioSession)
    val status = enhancer.setEnabled(true)
    check(status == AudioEffect.SUCCESS) { "LoudnessEnhancer enable failed with status=$status" }
    enhancer
  } catch (e: Throwable) {
    if (e is VirtualMachineError) throw e
    releaseSafely { enhancer?.release() }
    Logger.w(e, "LoudnessEnhancer unavailable for session=$audioSession")
    null
  }
}

private inline fun ensureEnabled(
  currentlyEnabled: Boolean,
  label: String,
  enable: () -> Int,
) {
  if (!currentlyEnabled) {
    val status = enable()
    check(status == AudioEffect.SUCCESS) { "$label re-enable failed with status=$status" }
  }
}

private inline fun releaseSafely(block: () -> Unit) {
  try {
    block()
  } catch (e: VirtualMachineError) {
    throw e
  } catch (e: Throwable) {
    Logger.d(e)
  }
}
