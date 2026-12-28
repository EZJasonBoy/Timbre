package voice.core.playback.misc

import io.mockk.mockk
import voice.core.data.BookId
import voice.core.data.audio.AudioEffectPreference
import voice.core.data.audio.AudioEffectPreset
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VolumeGainTest {

  private class FakeBackend(
    override val tier: AudioEffectTier,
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
    assertEquals(AudioEffectTier.FULL, volumeGain.activeTier.value)
  }

  @Test
  fun `dynamics processing updates in place and switches sessions cleanly`() {
    val backends = mutableMapOf<Int, FakeBackend>()
    val factory = object : AudioEffectBackendFactory {
      override fun createDynamicsProcessing(audioSession: Int): AudioEffectBackend {
        return FakeBackend(tier = AudioEffectTier.FULL).also { backends[audioSession] = it }
      }

      override fun createLegacyEqualizer(audioSession: Int): AudioEffectBackend? = null
      override fun createLoudnessEnhancer(audioSession: Int): AudioEffectBackend? = null
    }
    val volumeGain = VolumeGain(VolumeGainSetter(factory))

    volumeGain.audioSessionId = 10
    volumeGain.effectPreference = AudioEffectPreference.Default.withPreset(AudioEffectPreset.VOICE_CLARITY)
    val firstBackend = backends.getValue(10)
    assertEquals(1, firstBackend.applyCount)
    assertEquals(AudioEffectTier.FULL, volumeGain.activeTier.value)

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
  fun `falls back through legacy equalizer before loudness enhancer and recovers on new session`() {
    var dpShouldFail = true
    var legacyEqShouldFail = false
    val legacyBackends = mutableMapOf<Int, FakeBackend>()
    val gainOnlyBackends = mutableMapOf<Int, FakeBackend>()
    val dpBackends = mutableMapOf<Int, FakeBackend>()
    val factory = object : AudioEffectBackendFactory {
      override fun createDynamicsProcessing(audioSession: Int): AudioEffectBackend? {
        if (dpShouldFail) return null
        return FakeBackend(tier = AudioEffectTier.FULL).also { dpBackends[audioSession] = it }
      }

      override fun createLegacyEqualizer(audioSession: Int): AudioEffectBackend? {
        if (legacyEqShouldFail) return null
        return FakeBackend(tier = AudioEffectTier.LEGACY_EQ).also { legacyBackends[audioSession] = it }
      }

      override fun createLoudnessEnhancer(audioSession: Int): AudioEffectBackend {
        return FakeBackend(tier = AudioEffectTier.GAIN_ONLY).also { gainOnlyBackends[audioSession] = it }
      }
    }
    val volumeGain = VolumeGain(VolumeGainSetter(factory))

    // Tier 2: DynamicsProcessing unavailable -> Legacy Equalizer keeps EQ active.
    volumeGain.audioSessionId = 7
    volumeGain.gain = Decibel(6F)
    assertEquals(AudioEffectTier.LEGACY_EQ, volumeGain.activeTier.value)
    assertEquals(Decibel(6F), legacyBackends.getValue(7).lastGain)

    // Tier 3: both DynamicsProcessing and Equalizer unavailable -> Gain only.
    legacyEqShouldFail = true
    volumeGain.audioSessionId = 8
    assertEquals(AudioEffectTier.GAIN_ONLY, volumeGain.activeTier.value)
    assertTrue(legacyBackends.getValue(7).released)
    assertEquals(Decibel(6F), gainOnlyBackends.getValue(8).lastGain)

    // Recovery on new session when DynamicsProcessing works again.
    dpShouldFail = false
    volumeGain.audioSessionId = 9
    assertEquals(AudioEffectTier.FULL, volumeGain.activeTier.value)
    assertTrue(gainOnlyBackends.getValue(8).released)
    assertEquals(Decibel(6F), dpBackends.getValue(9).lastGain)
  }

  @Test
  fun `mid session apply failure cascades cleanly down tiers`() {
    val failingDp = FakeBackend(tier = AudioEffectTier.FULL, failOnApply = true)
    val failingLegacyEq = FakeBackend(tier = AudioEffectTier.LEGACY_EQ, failOnApply = true)
    val gainOnly = FakeBackend(tier = AudioEffectTier.GAIN_ONLY)
    val factory = object : AudioEffectBackendFactory {
      override fun createDynamicsProcessing(audioSession: Int): AudioEffectBackend = failingDp
      override fun createLegacyEqualizer(audioSession: Int): AudioEffectBackend = failingLegacyEq
      override fun createLoudnessEnhancer(audioSession: Int): AudioEffectBackend = gainOnly
    }
    val volumeGain = VolumeGain(VolumeGainSetter(factory))

    volumeGain.audioSessionId = 15
    volumeGain.gain = Decibel(3F)

    assertTrue(failingDp.released)
    assertTrue(failingLegacyEq.released)
    assertEquals(AudioEffectTier.GAIN_ONLY, volumeGain.activeTier.value)
    assertEquals(Decibel(3F), gainOnly.lastGain)
  }

  @Test
  fun `invalid audio session id detaches safely`() {
    val backend = FakeBackend(tier = AudioEffectTier.FULL)
    val factory = object : AudioEffectBackendFactory {
      override fun createDynamicsProcessing(audioSession: Int): AudioEffectBackend = backend
      override fun createLegacyEqualizer(audioSession: Int): AudioEffectBackend? = null
      override fun createLoudnessEnhancer(audioSession: Int): AudioEffectBackend? = null
    }
    val volumeGain = VolumeGain(VolumeGainSetter(factory))
    volumeGain.gain = Decibel(5F)
    volumeGain.audioSessionId = 0
    assertEquals(AudioEffectTier.FULL, volumeGain.activeTier.value)
    assertEquals(0, backend.applyCount)

    volumeGain.audioSessionId = 12
    assertEquals(1, backend.applyCount)
    volumeGain.audioSessionId = null
    assertTrue(backend.released)
    assertEquals(AudioEffectTier.FULL, volumeGain.activeTier.value)
  }

  @Test
  fun `hardware equalizer frequency mapping interpolates and clamps safely`() {
    val mapped = mapUiBandGainsToHardwareLevelsMb(
      uiGainsDb = listOf(-6F, 0F, 6F, 12F, -12F),
      uiCenterFrequenciesHz = AudioEffectPreference.BAND_CENTER_FREQUENCIES_HZ,
      hardwareCenterFrequenciesHz = listOf(40F, 60F, 250F, 1_000F, 4_000F, 14_000F),
      minLevelMb = -900,
      maxLevelMb = 900,
    )
    assertEquals(
      listOf<Short>(-600, -600, 0, 600, 900, -900),
      mapped,
    )
  }

  @Test
  fun `exhausted session avoids recreating backends until session changes or resets`() {
    var dpAttempts = 0
    var eqAttempts = 0
    var leAttempts = 0
    val factory = object : AudioEffectBackendFactory {
      override fun createDynamicsProcessing(audioSession: Int): AudioEffectBackend? {
        dpAttempts++
        return null
      }

      override fun createLegacyEqualizer(audioSession: Int): AudioEffectBackend? {
        eqAttempts++
        return null
      }

      override fun createLoudnessEnhancer(audioSession: Int): AudioEffectBackend? {
        leAttempts++
        return null
      }
    }
    val volumeGain = VolumeGain(VolumeGainSetter(factory))
    volumeGain.audioSessionId = 33
    volumeGain.gain = Decibel(2F)
    volumeGain.gain = Decibel(4F)
    volumeGain.gain = Decibel(6F)

    assertEquals(1, dpAttempts)
    assertEquals(1, eqAttempts)
    assertEquals(1, leAttempts)
    assertEquals(AudioEffectTier.GAIN_ONLY, volumeGain.activeTier.value)

    volumeGain.audioSessionId = 34
    assertEquals(2, dpAttempts)
    assertEquals(2, eqAttempts)
    assertEquals(2, leAttempts)
  }

  @Test
  fun `book preference lookup isolates books and defaults missing ones`() {
    val overrides = mapOf(
      "book-a" to AudioEffectPreference(preset = AudioEffectPreset.NIGHT_SLEEP),
    )
    assertEquals(AudioEffectPreset.NIGHT_SLEEP, bookAudioEffectPreference(BookId("book-a"), overrides).preset)
    assertEquals(AudioEffectPreset.ORIGINAL, bookAudioEffectPreference(BookId("book-b"), overrides).preset)
    assertEquals(AudioEffectPreset.ORIGINAL, bookAudioEffectPreference(null, overrides).preset)
  }

  @Test
  fun `route change clears exhausted session and retries tiers`() {
    var dpAvailable = false
    var dpAttempts = 0
    val factory = object : AudioEffectBackendFactory {
      override fun createDynamicsProcessing(audioSession: Int): AudioEffectBackend? {
        dpAttempts++
        return if (dpAvailable) FakeBackend(tier = AudioEffectTier.FULL) else null
      }

      override fun createLegacyEqualizer(audioSession: Int): AudioEffectBackend? = null
      override fun createLoudnessEnhancer(audioSession: Int): AudioEffectBackend? = null
    }
    val volumeGain = VolumeGain(VolumeGainSetter(factory))

    volumeGain.audioSessionId = 51
    volumeGain.gain = Decibel(3F)
    assertEquals(AudioEffectTier.GAIN_ONLY, volumeGain.activeTier.value)
    assertEquals(1, dpAttempts)

    dpAvailable = true
    volumeGain.onAudioRouteChanged()
    assertEquals(AudioEffectTier.FULL, volumeGain.activeTier.value)
    assertEquals(2, dpAttempts)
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
