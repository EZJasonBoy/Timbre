package voice.core.playback.misc

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import voice.core.data.BookId
import voice.core.data.audio.AudioEffectPreference
import voice.core.logging.api.Logger
import kotlin.properties.Delegates

public enum class AudioEffectTier {
  FULL,
  LEGACY_EQ,
  GAIN_ONLY,
}

internal interface AudioEffectBackend {
  val tier: AudioEffectTier
  fun apply(
    gain: Decibel,
    preference: AudioEffectPreference,
  )
  fun release()
}

internal interface AudioEffectBackendFactory {
  fun createDynamicsProcessing(audioSession: Int): AudioEffectBackend?
  fun createLegacyEqualizer(audioSession: Int): AudioEffectBackend?
  fun createLoudnessEnhancer(audioSession: Int): AudioEffectBackend?
}

internal fun Decibel.clamped(): Decibel {
  return Decibel(value.takeIf { it.isFinite() }?.coerceIn(0F, VolumeGain.MAX_GAIN.value) ?: 0F)
}

internal fun bookAudioEffectPreference(
  bookId: BookId?,
  overrides: Map<String, AudioEffectPreference>,
): AudioEffectPreference {
  return bookId?.let { overrides[it.value] } ?: AudioEffectPreference.Default
}

class VolumeGainSetter internal constructor(private val backendFactory: AudioEffectBackendFactory) {

  @Inject
  constructor() : this(AndroidAudioEffectBackendFactory())

  private var currentConfiguration: CurrentConfiguration? = null
  private var exhaustedSession: Int? = null

  fun set(
    gain: Decibel,
    audioSession: Int,
    preference: AudioEffectPreference = AudioEffectPreference.Default,
  ): AudioEffectTier {
    val sanitizedGain = gain.clamped()
    val normalizedPreference = preference.normalized()
    Logger.v(
      "set gain=$sanitizedGain, session=$audioSession, preset=${normalizedPreference.preset}, smart=${normalizedPreference.smartLeveling}",
    )
    if (audioSession <= 0) {
      reset()
      return AudioEffectTier.FULL
    }
    if (sanitizedGain == Decibel.Zero && normalizedPreference.isNeutral) {
      reset()
      Logger.v("Neutral audio effect settings. Detach the effect.")
      return AudioEffectTier.FULL
    }
    if (exhaustedSession == audioSession) {
      return AudioEffectTier.GAIN_ONLY
    }

    val existing = currentConfiguration
    if (existing != null && existing.audioSession == audioSession) {
      if (existing.gain == sanitizedGain && existing.preference == normalizedPreference) {
        return existing.backend.tier
      }
      if (tryApply(existing.backend, sanitizedGain, normalizedPreference)) {
        currentConfiguration = existing.copy(gain = sanitizedGain, preference = normalizedPreference)
        return existing.backend.tier
      }
      val nextTier = when (existing.backend.tier) {
        AudioEffectTier.FULL -> AudioEffectTier.LEGACY_EQ
        AudioEffectTier.LEGACY_EQ -> AudioEffectTier.GAIN_ONLY
        AudioEffectTier.GAIN_ONLY -> AudioEffectTier.GAIN_ONLY
      }
      reset()
      return createAndApply(audioSession, sanitizedGain, normalizedPreference, startingTier = nextTier)
    }

    reset()
    return createAndApply(audioSession, sanitizedGain, normalizedPreference, startingTier = AudioEffectTier.FULL)
  }

  fun reset() {
    Logger.v("reset")
    currentConfiguration?.backend?.release()
    currentConfiguration = null
    exhaustedSession = null
  }

  private fun createAndApply(
    audioSession: Int,
    gain: Decibel,
    preference: AudioEffectPreference,
    startingTier: AudioEffectTier,
  ): AudioEffectTier {
    val candidates = buildList {
      if (startingTier == AudioEffectTier.FULL) {
        add { backendFactory.createDynamicsProcessing(audioSession) }
      }
      if (startingTier != AudioEffectTier.GAIN_ONLY) {
        add { backendFactory.createLegacyEqualizer(audioSession) }
      }
      add { backendFactory.createLoudnessEnhancer(audioSession) }
    }
    for (create in candidates) {
      val backend = create() ?: continue
      if (tryApply(backend, gain, preference)) {
        currentConfiguration = CurrentConfiguration(backend, gain, preference, audioSession)
        exhaustedSession = null
        return backend.tier
      }
      backend.release()
    }
    exhaustedSession = audioSession
    return AudioEffectTier.GAIN_ONLY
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
      Logger.w(e, "Audio effect apply failed for tier=${backend.tier}")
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

  private val _activeTier = MutableStateFlow(AudioEffectTier.FULL)
  val activeTier: StateFlow<AudioEffectTier> = _activeTier.asStateFlow()

  var gain: Decibel by Delegates.observable(Decibel(0F)) { _, _, _ -> updateAudioEffects() }
  var effectPreference: AudioEffectPreference by Delegates.observable(AudioEffectPreference.Default) { _, _, _ ->
    updateAudioEffects()
  }
  var audioSessionId: Int? by Delegates.observable(null) { _, _, _ -> updateAudioEffects() }

  /** Output devices changed (wired / Bluetooth / speaker): retry tiers for the current session. */
  fun onAudioRouteChanged() {
    val sessionId = audioSessionId ?: return
    if (sessionId <= 0) return
    volumeGainSetter.reset()
    updateAudioEffects()
  }

  private fun updateAudioEffects() {
    Logger.v("updateAudioEffects(audioSessionId=$audioSessionId, gain=$gain, preset=${effectPreference.preset})")
    val sessionId = audioSessionId
    if (sessionId != null && sessionId > 0) {
      _activeTier.value = volumeGainSetter.set(gain, sessionId, effectPreference)
    } else {
      volumeGainSetter.reset()
      _activeTier.value = AudioEffectTier.FULL
    }
  }

  companion object {
    val MAX_GAIN = Decibel(12F)
  }
}
