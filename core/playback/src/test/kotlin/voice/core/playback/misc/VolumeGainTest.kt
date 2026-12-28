package voice.core.playback.misc

import io.mockk.mockk
import voice.core.data.audio.AudioEffectPreference
import voice.core.data.audio.AudioEffectPreset
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VolumeGainTest {

  private class FakeBackend(
    override val isFallback: Boolean,
    private val failOnApply: Boolean = false,
  ) : AudioEffectBackend {
    var applyCount: Int = 0
    var released: Boolean = false
    var lastGain: Decibel? = null
    var lastPreference: AudioEffectPreference? = null

    override fun apply(
      gain: Decibel,
      preference: AudioEffectPreference,
    ) {
      if (failOnApply) throw IllegalStateException("HAL error")
      applyCount++
      lastGain = gain
      lastPreference = preference
    }

    override fun release() {
      released = true
    }
  }

  @Test
  fun `neutral preference and zero gain detach audio effect without creating backend`() {
    val factory = mockk<AudioEffectBackendFactory>()
    val setter = VolumeGainSetter(factory)
    val volumeGain = VolumeGain(setter)

    volumeGain.audioSessionId = 42
    assertFalse(volumeGain.fallbackActive.value)
  }

  @Test
  fun `dynamics processing updates in place and switches sessions cleanly`() {
    val backends = mutableMapOf<Int, FakeBackend>()
    val factory = object : AudioEffectBackendFactory {
      override fun createDynamicsProcessing(audioSession: Int): AudioEffectBackend {
        return FakeBackend(isFallback = false).also { backends[audioSession] = it }
      }

      override fun createLoudnessEnhancer(audioSession: Int): AudioEffectBackend? = null
    }
    val volumeGain = VolumeGain(VolumeGainSetter(factory))

    volumeGain.audioSessionId = 10
    volumeGain.effectPreference = AudioEffectPreference.Default.withPreset(AudioEffectPreset.VOICE_CLARITY)
    val firstBackend = backends.getValue(10)
    assertEquals(1, firstBackend.applyCount)
    assertFalse(volumeGain.fallbackActive.value)

    volumeGain.gain = Decibel(4.5F)
    volumeGain.effectPreference = volumeGain.effectPreference.copy(smartLeveling = true)
    assertEquals(3, firstBackend.applyCount)
    assertFalse(firstBackend.released)
    assertEquals(Decibel(4.5F), firstBackend.lastGain)
    assertTrue(firstBackend.lastPreference!!.smartLeveling)

    volumeGain.audioSessionId = 20
    assertTrue(firstBackend.released)
    val secondBackend = backends.getValue(20)
    assertEquals(1, secondBackend.applyCount)
    assertEquals(Decibel(4.5F), secondBackend.lastGain)

    volumeGain.gain = Decibel.Zero
    volumeGain.effectPreference = AudioEffectPreference.Default
    assertTrue(secondBackend.released)
  }

  @Test
  fun `falls back to loudness enhancer when dynamics processing fails and recovers on valid session`() {
    var dpShouldFail = true
    val fallbackBackends = mutableMapOf<Int, FakeBackend>()
    val dpBackends = mutableMapOf<Int, FakeBackend>()
    val factory = object : AudioEffectBackendFactory {
      override fun createDynamicsProcessing(audioSession: Int): AudioEffectBackend? {
        if (dpShouldFail) return null
        return FakeBackend(isFallback = false).also { dpBackends[audioSession] = it }
      }

      override fun createLoudnessEnhancer(audioSession: Int): AudioEffectBackend {
        return FakeBackend(isFallback = true).also { fallbackBackends[audioSession] = it }
      }
    }
    val volumeGain = VolumeGain(VolumeGainSetter(factory))

    volumeGain.audioSessionId = 7
    volumeGain.gain = Decibel(6F)
    assertTrue(volumeGain.fallbackActive.value)
    assertEquals(Decibel(6F), fallbackBackends.getValue(7).lastGain)

    dpShouldFail = false
    volumeGain.audioSessionId = 8
    assertFalse(volumeGain.fallbackActive.value)
    assertTrue(fallbackBackends.getValue(7).released)
    assertEquals(Decibel(6F), dpBackends.getValue(8).lastGain)
  }

  @Test
  fun `mid session apply failure transitions to loudness enhancer fallback`() {
    val failingDp = FakeBackend(isFallback = false, failOnApply = true)
    val fallback = FakeBackend(isFallback = true)
    val factory = object : AudioEffectBackendFactory {
      override fun createDynamicsProcessing(audioSession: Int): AudioEffectBackend = failingDp
      override fun createLoudnessEnhancer(audioSession: Int): AudioEffectBackend = fallback
    }
    val volumeGain = VolumeGain(VolumeGainSetter(factory))

    volumeGain.audioSessionId = 15
    volumeGain.gain = Decibel(3F)

    assertTrue(failingDp.released)
    assertTrue(volumeGain.fallbackActive.value)
    assertEquals(Decibel(3F), fallback.lastGain)
  }

  @Test
  fun `invalid audio session id detaches safely`() {
    val backend = FakeBackend(isFallback = false)
    val factory = object : AudioEffectBackendFactory {
      override fun createDynamicsProcessing(audioSession: Int): AudioEffectBackend = backend
      override fun createLoudnessEnhancer(audioSession: Int): AudioEffectBackend? = null
    }
    val volumeGain = VolumeGain(VolumeGainSetter(factory))
    volumeGain.gain = Decibel(5F)
    volumeGain.audioSessionId = 0
    assertFalse(volumeGain.fallbackActive.value)
    assertEquals(0, backend.applyCount)

    volumeGain.audioSessionId = 12
    assertEquals(1, backend.applyCount)
    volumeGain.audioSessionId = null
    assertTrue(backend.released)
    assertFalse(volumeGain.fallbackActive.value)
  }

  @Test
  fun `eq cutoff edges and preference normalization clamp invalid values`() {
    val edges = AudioEffectDynamicsConfig.eqCutoffFrequenciesHz
    assertEquals(5, edges.size)
    assertEquals(sqrt(60F * 250F), edges[0])
    assertEquals(20_000F, edges.last())

    val dirty = AudioEffectPreference(
      preset = AudioEffectPreset.CUSTOM,
      smartLeveling = false,
      bandGainsDb = listOf(Float.NaN, 99F, -50F),
    ).normalized()
    assertEquals(listOf(0F, 12F, -12F, 0F, 0F), dirty.bandGainsDb)

    val custom = dirty.withBandGain(0, 4.5F)
    assertEquals(AudioEffectPreset.CUSTOM, custom.preset)
    assertEquals(4.5F, custom.bandGainsDb[0])

    AudioEffectPreset.entries.forEach { preset ->
      assertEquals(AudioEffectPreference.BAND_COUNT, preset.bandGainsDb.size, "Preset $preset band count")
      preset.bandGainsDb.forEach { gain ->
        assertTrue(
          gain in AudioEffectPreference.MIN_BAND_GAIN_DB..AudioEffectPreference.MAX_BAND_GAIN_DB,
          "Preset $preset gain $gain out of range",
        )
      }
    }
  }
}
