package voice.features.playbackScreen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue.Expanded
import androidx.compose.material3.SheetValue.Hidden
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import voice.core.data.audio.AudioEffectPreset
import voice.core.playback.misc.AudioEffectTier
import voice.core.playback.misc.Decibel
import voice.features.playbackScreen.view.CloseIcon
import voice.core.strings.R as StringsR

@Composable
internal fun VolumeGainDialog(
  dialogState: BookPlayDialogViewState.VolumeGainDialog,
  viewModel: BookPlayViewModel,
) {
  val sheetState = rememberBottomSheetState(
    initialValue = Hidden,
    enabledValues = setOf(Hidden, Expanded),
  )
  val windowHeight = with(LocalDensity.current) {
    LocalWindowInfo.current.containerSize.height.toDp()
  }
  val preference = dialogState.effectPreference.normalized()
  val eqEnabled = dialogState.effectTier != AudioEffectTier.GAIN_ONLY
  val levelingSupported = dialogState.effectTier == AudioEffectTier.FULL
  val noticeRes = when (dialogState.effectTier) {
    AudioEffectTier.FULL -> null
    AudioEffectTier.LEGACY_EQ -> StringsR.string.playback_audio_effect_legacy_eq_notice
    AudioEffectTier.GAIN_ONLY -> StringsR.string.playback_audio_effect_fallback_notice
  }
  val canReset = dialogState.gain != Decibel.Zero ||
    !preference.isNeutral ||
    preference.preset != AudioEffectPreset.ORIGINAL

  ModalBottomSheet(
    onDismissRequest = viewModel::dismissDialog,
    sheetState = sheetState,
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .heightIn(max = windowHeight * 0.90F)
        .navigationBarsPadding(),
    ) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(start = 20.dp, end = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = stringResource(StringsR.string.playback_audio_effect_title),
          style = MaterialTheme.typography.titleLarge,
          modifier = Modifier.weight(1F),
        )
        TextButton(
          onClick = viewModel::onResetAudioEffect,
          enabled = canReset,
        ) {
          Text(text = stringResource(StringsR.string.playback_audio_effect_reset))
        }
        CloseIcon(onCloseClick = viewModel::dismissDialog)
      }

      Column(
        modifier = Modifier
          .fillMaxWidth()
          .weight(1F, fill = false)
          .verticalScroll(rememberScrollState())
          .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        if (noticeRes != null) {
          Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.secondaryContainer,
          ) {
            Text(
              text = stringResource(noticeRes),
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSecondaryContainer,
              modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            )
          }
        }

        // Studio Console Deck: Arc Gain Dial (left) + Live EQ Curve & Smart Leveling (right)
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          GainArcDialCard(
            gain = dialogState.gain,
            maxGain = dialogState.maxGain,
            valueFormatted = dialogState.valueFormatted,
            onGainChange = viewModel::onVolumeGainChanged,
            modifier = Modifier.weight(0.45F),
          )
          Column(
            modifier = Modifier.weight(0.55F),
            verticalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            FrequencyResponseCard(
              bandGainsDb = preference.bandGainsDb,
              enabled = eqEnabled,
              modifier = Modifier.fillMaxWidth(),
            )
            SmartLevelingConsoleCard(
              enabled = preference.smartLeveling,
              supported = levelingSupported,
              onChange = viewModel::onSmartLevelingChanged,
              modifier = Modifier.fillMaxWidth(),
            )
          }
        }

        PresetPillStrip(
          selectedPreset = preference.preset,
          customBandGainsDb = preference.bandGainsDb,
          enabled = eqEnabled,
          onPresetSelect = viewModel::onAudioEffectPresetSelected,
        )

        VerticalFaderBank(
          bandGainsDb = preference.bandGainsDb,
          enabled = eqEnabled,
          onBandChange = viewModel::onEqualizerBandChanged,
        )

        Spacer(modifier = Modifier.height(10.dp))
      }
    }
  }
}
