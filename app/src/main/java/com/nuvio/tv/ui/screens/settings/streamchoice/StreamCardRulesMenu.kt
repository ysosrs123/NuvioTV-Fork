package com.nuvio.tv.ui.screens.settings.streamchoice

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.nuvio.tv.R
import com.nuvio.tv.core.streamrules.AudioFormat
import com.nuvio.tv.core.streamrules.Choice
import com.nuvio.tv.core.streamrules.HdrFormat
import com.nuvio.tv.core.streamrules.LikeThis
import com.nuvio.tv.core.streamrules.RankedStream
import com.nuvio.tv.core.streamrules.SourceType
import com.nuvio.tv.core.streamrules.StreamFlag
import com.nuvio.tv.core.streamrules.Trait
import com.nuvio.tv.core.streamrules.VideoCodec
import com.nuvio.tv.ui.components.ArcNotice
import com.nuvio.tv.ui.screens.settings.SettingsMultiChoiceDialog
import com.nuvio.tv.ui.screens.settings.SettingsPickerOption
import com.nuvio.tv.ui.screens.settings.SettingsSingleChoiceDialog

private enum class CardRule { PREFER_GROUP, NEVER_GROUP, MORE, LESS }

/**
 * Long press on a stream card: prefer or hide its release group, or pick what to see more or less of.
 * The stream screen shows this and re-ranks when the rules change.
 */
@Composable
fun StreamCardRulesMenu(
    ranked: RankedStream,
    onDismiss: () -> Unit,
    viewModel: StreamFormatsViewModel = hiltViewModel()
) {
    val context = LocalContext.current
    val saved = stringResource(R.string.card_rules_saved)
    var picking by remember { mutableStateOf<Boolean?>(null) }
    val group = ranked.traits.group?.takeIf { it.isNotBlank() }
    val done = {
        ArcNotice.makeText(context, saved, android.widget.Toast.LENGTH_SHORT).show()
        onDismiss()
    }

    val more = picking
    if (more != null) {
        val options = LikeThis.traitsOf(ranked.traits).map { trait ->
            SettingsPickerOption(value = trait, title = traitLabel(trait))
        }
        SettingsMultiChoiceDialog(
            title = stringResource(if (more) R.string.card_rules_pick_more else R.string.card_rules_pick_less),
            subtitle = stringResource(R.string.card_rules_pick_sub),
            options = options,
            selectedValues = emptyList(),
            onValuesSelected = { picked ->
                if (picked.isEmpty()) onDismiss()
                else {
                    viewModel.applyLikeThis(picked, more)
                    done()
                }
            },
            onDismiss = { picking = null }
        )
        return
    }

    val rules = buildList {
        if (group != null) {
            add(SettingsPickerOption(CardRule.PREFER_GROUP, stringResource(R.string.card_rules_prefer_group, group), stringResource(R.string.card_rules_prefer_group_sub)))
            add(SettingsPickerOption(CardRule.NEVER_GROUP, stringResource(R.string.card_rules_never_group, group), stringResource(R.string.card_rules_never_group_sub)))
        }
        add(SettingsPickerOption(CardRule.MORE, stringResource(R.string.card_rules_more), stringResource(R.string.card_rules_more_sub)))
        add(SettingsPickerOption(CardRule.LESS, stringResource(R.string.card_rules_less), stringResource(R.string.card_rules_less_sub)))
    }
    SettingsSingleChoiceDialog(
        title = stringResource(R.string.card_rules_title),
        subtitle = ranked.stream.name ?: ranked.stream.title,
        options = rules,
        selectedValue = rules.first().value,
        onOptionSelected = { rule ->
            when (rule) {
                CardRule.PREFER_GROUP -> { viewModel.addTrait(Trait.Group(group!!), Choice.PREFER); done() }
                CardRule.NEVER_GROUP -> { viewModel.addTrait(Trait.Group(group!!), Choice.NEVER); done() }
                CardRule.MORE -> picking = true
                CardRule.LESS -> picking = false
            }
        },
        onDismiss = onDismiss,
        width = 560.dp
    )
}

/** Format names are the same in every language, so they are not translated. Groups get a translated label. */
@Composable
internal fun traitLabel(trait: Trait): String = when (trait) {
    is Trait.Group -> stringResource(R.string.card_rules_group, trait.name)
    is Trait.Resolution -> if (trait.p >= 2160) "4K" else "${trait.p}p"
    is Trait.Source -> when (trait.type) {
        SourceType.REMUX -> "Remux"
        SourceType.BLURAY -> "Blu-ray"
        SourceType.WEB_DL -> "WEB-DL"
        SourceType.WEBRIP -> "WEBRip"
        SourceType.HDTV -> "HDTV"
        SourceType.DVD -> "DVD"
        SourceType.CAM -> "CAM"
        SourceType.TELESYNC -> "Telesync"
        SourceType.SCREENER -> "Screener"
        SourceType.UNKNOWN -> ""
    }
    is Trait.Hdr -> when (trait.format) {
        HdrFormat.DV_ONLY, HdrFormat.DV_HDR10 -> "Dolby Vision"
        HdrFormat.HDR10_PLUS -> "HDR10+"
        HdrFormat.HDR10 -> "HDR10"
        HdrFormat.HLG -> "HLG"
    }
    is Trait.Codec -> when (trait.codec) {
        VideoCodec.AV1 -> "AV1"
        VideoCodec.HEVC -> "HEVC"
        VideoCodec.AVC -> "H.264"
        VideoCodec.VC1 -> "VC-1"
        VideoCodec.VP9 -> "VP9"
        VideoCodec.MPEG2 -> "MPEG-2"
        VideoCodec.XVID_DIVX -> "XviD"
        VideoCodec.UNKNOWN -> ""
    }
    Trait.Hi10p -> "Hi10P"
    is Trait.Audio -> when (trait.format) {
        AudioFormat.TRUEHD -> "Dolby TrueHD"
        AudioFormat.ATMOS -> "Dolby Atmos"
        AudioFormat.DTS_X -> "DTS:X"
        AudioFormat.DTS_HD_MA -> "DTS-HD MA"
        AudioFormat.DTS -> "DTS"
        AudioFormat.DDP -> "Dolby Digital Plus"
        AudioFormat.DD -> "Dolby Digital"
        AudioFormat.AAC -> "AAC"
        AudioFormat.OPUS -> "Opus"
        AudioFormat.FLAC -> "FLAC"
        AudioFormat.PCM -> "PCM"
    }
    is Trait.Flag -> when (trait.flag) {
        StreamFlag.THREE_D -> stringResource(R.string.formats_line_3d)
        StreamFlag.AI_UPSCALE -> stringResource(R.string.formats_line_ai_upscale)
        StreamFlag.IMAX -> "IMAX"
        StreamFlag.OPEN_MATTE -> "Open Matte"
        StreamFlag.HARDCODED_SUBS -> stringResource(R.string.formats_line_hardsubs)
        StreamFlag.SAMPLE -> stringResource(R.string.formats_line_sample)
        StreamFlag.DISC_IMAGE -> stringResource(R.string.formats_line_disc)
        StreamFlag.EXTENDED -> stringResource(R.string.formats_line_extended)
        StreamFlag.REPACK -> "REPACK"
        StreamFlag.DUBBED -> "DUBBED"
        StreamFlag.MULTI -> "MULTi"
    }
    else -> ""
}
