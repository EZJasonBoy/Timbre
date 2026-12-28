package voice.core.playback.misc

import android.media.audiofx.DynamicsProcessing
import voice.core.data.audio.AudioEffectPreference
import kotlin.math.sqrt

internal object AudioEffectDynamicsConfig {

  const val CHANNEL_COUNT: Int = 2
  const val MBC_BAND_COUNT: Int = 3
  private const val MAX_FREQ_HZ: Float = 20_000F

  val eqCutoffFrequenciesHz: List<Float> by lazy {
    val centers = AudioEffectPreference.BAND_CENTER_FREQUENCIES_HZ
    List(centers.size) { index ->
      if (index < centers.lastIndex) {
        sqrt(centers[index].toFloat() * centers[index + 1].toFloat())
      } else {
        MAX_FREQ_HZ
      }
    }
  }

  val mbcCutoffFrequenciesHz: List<Float> = listOf(250F, 3_500F, MAX_FREQ_HZ)

  fun buildConfig(): DynamicsProcessing.Config {
    return DynamicsProcessing.Config.Builder(
      DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
      CHANNEL_COUNT,
      true,
      AudioEffectPreference.BAND_COUNT,
      true,
      MBC_BAND_COUNT,
      false,
      0,
      true,
    ).build()
  }

  fun buildPreEq(bandGainsDb: List<Float>): DynamicsProcessing.Eq {
    val normalizedGains = AudioEffectPreference(bandGainsDb = bandGainsDb).normalized().bandGainsDb
    return DynamicsProcessing.Eq(true, true, AudioEffectPreference.BAND_COUNT).apply {
      eqCutoffFrequenciesHz.forEachIndexed { index, cutoffHz ->
        setBand(index, DynamicsProcessing.EqBand(true, cutoffHz, normalizedGains[index]))
      }
    }
  }

  fun buildMbc(smartLeveling: Boolean): DynamicsProcessing.Mbc {
    return DynamicsProcessing.Mbc(true, smartLeveling, MBC_BAND_COUNT).apply {
      mbcCutoffFrequenciesHz.forEachIndexed { index, cutoffHz ->
        val band = when (index) {
          0 -> DynamicsProcessing.MbcBand(
            smartLeveling,
            cutoffHz,
            10F,
            150F,
            2.5F,
            -20F,
            6F,
            -80F,
            1.0F,
            0F,
            if (smartLeveling) 1.5F else 0F,
          )
          1 -> DynamicsProcessing.MbcBand(
            smartLeveling,
            cutoffHz,
            6F,
            140F,
            3.0F,
            -24F,
            6F,
            -80F,
            1.0F,
            0F,
            if (smartLeveling) 4.0F else 0F,
          )
          else -> DynamicsProcessing.MbcBand(
            smartLeveling,
            cutoffHz,
            5F,
            120F,
            2.5F,
            -22F,
            6F,
            -80F,
            1.0F,
            0F,
            if (smartLeveling) 2.5F else 0F,
          )
        }
        setBand(index, band)
      }
    }
  }

  fun buildLimiter(): DynamicsProcessing.Limiter {
    return DynamicsProcessing.Limiter(
      true,
      true,
      0,
      1F,
      60F,
      10F,
      -1F,
      0F,
    )
  }
}
