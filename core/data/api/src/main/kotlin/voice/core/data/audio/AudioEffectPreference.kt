package voice.core.data.audio

import kotlinx.serialization.Serializable

@Serializable
public enum class AudioEffectPreset(public val bandGainsDb: List<Float>) {
  ORIGINAL(listOf(0F, 0F, 0F, 0F, 0F)),
  VOICE_CLARITY(listOf(-4.0F, -1.5F, 2.0F, 4.5F, 1.5F)),
  AUDIO_DRAMA(listOf(3.0F, 0.5F, 1.5F, 3.0F, 2.0F)),
  PODCAST_WARMTH(listOf(-1.5F, 2.5F, 1.0F, 3.5F, 1.5F)),
  NIGHT_SLEEP(listOf(-2.0F, 1.5F, 1.0F, -1.5F, -4.5F)),
  CAR_ENHANCE(listOf(-6.0F, -2.5F, 2.5F, 5.0F, 2.0F)),
  BASS_DEPTH(listOf(5.0F, 3.0F, 0.0F, -0.5F, 0.5F)),
  TREBLE_AIR(listOf(-1.0F, -0.5F, 1.0F, 3.5F, 5.5F)),
  OPEN_HALL(listOf(2.0F, -0.5F, 0.5F, 2.0F, 3.5F)),
  VINTAGE_TAPE(listOf(-3.0F, 2.0F, 2.5F, -1.0F, -4.0F)),
  CUSTOM(listOf(0F, 0F, 0F, 0F, 0F)),
}

@Serializable
public data class AudioEffectPreference(
  val preset: AudioEffectPreset = AudioEffectPreset.ORIGINAL,
  val smartLeveling: Boolean = false,
  val bandGainsDb: List<Float> = DEFAULT_BAND_GAINS_DB,
) {

  public val isNeutral: Boolean
    get() = !smartLeveling && normalized().bandGainsDb.all { it == 0F }

  public fun normalized(): AudioEffectPreference {
    val sanitizedBands = List(BAND_COUNT) { index ->
      val raw = bandGainsDb.getOrElse(index) { 0F }
      if (raw.isFinite()) {
        raw.coerceIn(MIN_BAND_GAIN_DB, MAX_BAND_GAIN_DB)
      } else {
        0F
      }
    }
    return copy(bandGainsDb = sanitizedBands)
  }

  public fun withPreset(selected: AudioEffectPreset): AudioEffectPreference {
    val bands = if (selected == AudioEffectPreset.CUSTOM) {
      normalized().bandGainsDb
    } else {
      selected.bandGainsDb
    }
    return copy(preset = selected, bandGainsDb = bands).normalized()
  }

  public fun withBandGain(
    bandIndex: Int,
    gainDb: Float,
  ): AudioEffectPreference {
    val current = normalized().bandGainsDb.toMutableList()
    if (bandIndex !in current.indices) return normalized()
    val clamped = if (gainDb.isFinite()) gainDb.coerceIn(MIN_BAND_GAIN_DB, MAX_BAND_GAIN_DB) else 0F
    current[bandIndex] = clamped
    return copy(preset = AudioEffectPreset.CUSTOM, bandGainsDb = current)
  }

  public companion object {
    public const val BAND_COUNT: Int = 5
    public const val MIN_BAND_GAIN_DB: Float = -12F
    public const val MAX_BAND_GAIN_DB: Float = 12F
    public val BAND_CENTER_FREQUENCIES_HZ: List<Int> = listOf(60, 250, 1_000, 4_000, 12_000)
    public val DEFAULT_BAND_GAINS_DB: List<Float> = listOf(0F, 0F, 0F, 0F, 0F)
    public val Default: AudioEffectPreference = AudioEffectPreference()
  }
}
