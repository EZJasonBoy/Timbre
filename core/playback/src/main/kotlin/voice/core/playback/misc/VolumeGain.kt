package voice.core.playback.misc

import android.media.audiofx.AudioEffect
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.LoudnessEnhancer
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import voice.core.data.audio.AudioEffectPreference
import voice.core.logging.api.Logger
import kotlin.properties.Delegates

internal interface AudioEffectBackend {
  val isFallback: Boolean
  fun apply(
    gain: Decibel,
    preference: AudioEffectPreference,
  )
  fun release()
}

internal interface AudioEffectBackendFactory {
  fun createDynamicsProcessing(audioSession: Int): AudioEffectBackend?
  fun createLoudnessEnhancer(audioSession: Int): AudioEffectBackend?
}

private class AndroidAudioEffectBackendFactory : AudioEffectBackendFactory {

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
      Logger.w(e, "DynamicsProcessing unavailable for session=$audioSession; falling back to LoudnessEnhancer")
      null
    }
  }

  override fun createLoudnessEnhancer(audioSession: Int): AudioEffectBackend? {
    var enhancer: LoudnessEnhancer? = null
    return try {
      enhancer = LoudnessEnhancer(audioSession)
      val status = enhancer.setEnabled(true)
      check(status == AudioEffect.SUCCESS) { "LoudnessEnhancer enable failed with status=$status" }
      LoudnessEnhancerBackend(enhancer)
    } catch (e: Throwable) {
      if (e is VirtualMachineError) throw e
      releaseSafely { enhancer?.release() }
      Logger.d(e)
      null
    }
  }

  private class DynamicsProcessingBackend(private val processing: DynamicsProcessing) : AudioEffectBackend {
    override val isFallback: Boolean = false

    override fun apply(
      gain: Decibel,
      preference: AudioEffectPreference,
    ) {
      val clampedGain = gain.value.coerceIn(0F, VolumeGain.MAX_GAIN.value)
      val normalized = preference.normalized()
      processing.setInputGainAllChannelsTo(clampedGain)
      processing.setPreEqAllChannelsTo(AudioEffectDynamicsConfig.buildPreEq(normalized.bandGainsDb))
      processing.setMbcAllChannelsTo(AudioEffectDynamicsConfig.buildMbc(normalized.smartLeveling))
      processing.setLimiterAllChannelsTo(AudioEffectDynamicsConfig.buildLimiter())
      if (!processing.enabled) {
        val status = processing.setEnabled(true)
        check(status == AudioEffect.SUCCESS) { "DynamicsProcessing re-enable failed with status=$status" }
      }
    }

    override fun release() {
      releaseSafely { processing.release() }
    }
  }

  private class LoudnessEnhancerBackend(private val enhancer: LoudnessEnhancer) : AudioEffectBackend {
    override val isFallback: Boolean = true

    override fun apply(
      gain: Decibel,
      preference: AudioEffectPreference,
    ) {
      val clampedGain = Decibel(gain.value.coerceIn(0F, VolumeGain.MAX_GAIN.value))
      enhancer.setTargetGain(clampedGain.milliBel)
    }

    override fun release() {
      releaseSafely { enhancer.release() }
    }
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

class VolumeGainSetter internal constructor(private val backendFactory: AudioEffectBackendFactory) {

  @Inject
  constructor() : this(AndroidAudioEffectBackendFactory())

  private var currentConfiguration: CurrentConfiguration? = null
  private var sessionFallbackActive: Boolean = false

  fun set(
    gain: Decibel,
    audioSession: Int,
    preference: AudioEffectPreference = AudioEffectPreference.Default,
  ): Boolean {
    val sanitizedGain = Decibel(gain.value.takeIf { it.isFinite() }?.coerceIn(0F, VolumeGain.MAX_GAIN.value) ?: 0F)
    val normalizedPreference = preference.normalized()
    Logger.v(
      "set gain=$sanitizedGain, session=$audioSession, preset=${normalizedPreference.preset}, smart=${normalizedPreference.smartLeveling}",
    )
    if (audioSession <= 0) {
      reset()
      return false
    }
    if (sanitizedGain == Decibel.Zero && normalizedPreference.isNeutral) {
      reset()
      Logger.v("Neutral audio effect settings. Detach the effect.")
      return false
    }

    val existing = currentConfiguration
    if (existing != null && existing.audioSession == audioSession) {
      if (existing.gain == sanitizedGain && existing.preference == normalizedPreference) {
        return existing.backend.isFallback
      }
      if (tryApply(existing.backend, sanitizedGain, normalizedPreference)) {
        currentConfiguration = existing.copy(gain = sanitizedGain, preference = normalizedPreference)
        return existing.backend.isFallback
      }
      // Existing backend failed mid-session; fall back or re-create cleanly.
      val preferFallback = !existing.backend.isFallback
      reset(keepFallbackFlag = preferFallback)
      return createAndApply(audioSession, sanitizedGain, normalizedPreference, forceFallback = preferFallback)
    }

    reset()
    return createAndApply(audioSession, sanitizedGain, normalizedPreference, forceFallback = false)
  }

  fun reset() {
    reset(keepFallbackFlag = false)
  }

  private fun reset(keepFallbackFlag: Boolean) {
    Logger.v("reset")
    currentConfiguration?.backend?.release()
    currentConfiguration = null
    if (!keepFallbackFlag) {
      sessionFallbackActive = false
    }
  }

  private fun createAndApply(
    audioSession: Int,
    gain: Decibel,
    preference: AudioEffectPreference,
    forceFallback: Boolean,
  ): Boolean {
    if (!forceFallback) {
      val dpBackend = backendFactory.createDynamicsProcessing(audioSession)
      if (dpBackend != null) {
        if (tryApply(dpBackend, gain, preference)) {
          currentConfiguration = CurrentConfiguration(dpBackend, gain, preference, audioSession)
          sessionFallbackActive = false
          return false
        }
        dpBackend.release()
      }
    }
    sessionFallbackActive = true
    val fallbackBackend = backendFactory.createLoudnessEnhancer(audioSession) ?: return sessionFallbackActive
    if (tryApply(fallbackBackend, gain, preference)) {
      currentConfiguration = CurrentConfiguration(fallbackBackend, gain, preference, audioSession)
    } else {
      fallbackBackend.release()
    }
    return sessionFallbackActive
  }

  private fun tryApply(
    backend: AudioEffectBackend,
    gain: Decibel,
    preference: AudioEffectPreference,
  ): Boolean {
    return try {
      backend.apply(gain, preference)
      true
    } catch (e: Throwable) {
      if (e is VirtualMachineError) throw e
      Logger.w(e, "Audio effect apply failed")
      false
    }
  }

  private data class CurrentConfiguration(
    val backend: AudioEffectBackend,
    val gain: Decibel,
    val preference: AudioEffectPreference,
    val audioSession: Int,
  )
}

@SingleIn(AppScope::class)
@Inject
class VolumeGain(private val volumeGainSetter: VolumeGainSetter) {

  private val _fallbackActive = MutableStateFlow(false)
  val fallbackActive: StateFlow<Boolean> = _fallbackActive.asStateFlow()

  var gain: Decibel by Delegates.observable(Decibel(0F)) { _, _, _ -> updateAudioEffects() }
  var effectPreference: AudioEffectPreference by Delegates.observable(AudioEffectPreference.Default) { _, _, _ ->
    updateAudioEffects()
  }
  var audioSessionId: Int? by Delegates.observable(null) { _, _, _ -> updateAudioEffects() }

  private fun updateAudioEffects() {
    Logger.v("updateAudioEffects(audioSessionId=$audioSessionId, gain=$gain, preset=${effectPreference.preset})")
    val sessionId = audioSessionId
    if (sessionId != null && sessionId > 0) {
      _fallbackActive.value = volumeGainSetter.set(gain, sessionId, effectPreference)
    } else {
      volumeGainSetter.reset()
      _fallbackActive.value = false
    }
  }

  companion object {
    val MAX_GAIN = Decibel(12F)
  }
}
