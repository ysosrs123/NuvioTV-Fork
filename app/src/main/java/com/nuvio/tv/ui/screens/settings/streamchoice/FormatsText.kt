package com.nuvio.tv.ui.screens.settings.streamchoice

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.nuvio.tv.R
import com.nuvio.tv.core.streamrules.AggregatorMode
import com.nuvio.tv.core.streamrules.Choice
import com.nuvio.tv.core.streamrules.DeviceNote
import com.nuvio.tv.core.streamrules.FormatLine
import com.nuvio.tv.core.streamrules.FormatSection
import com.nuvio.tv.core.streamrules.FormatVerdict
import com.nuvio.tv.core.streamrules.SourceKind
import com.nuvio.tv.core.streamrules.SourceWait
import com.nuvio.tv.core.streamrules.StartSpeed
import com.nuvio.tv.core.streamrules.TvHandling

@StringRes
internal fun FormatSection.titleRes(): Int = when (this) {
    FormatSection.VIDEO -> R.string.formats_section_video
    FormatSection.SOUND -> R.string.formats_section_sound
    FormatSection.PICTURE -> R.string.formats_section_picture
    FormatSection.FILE -> R.string.formats_section_file
}

@StringRes
internal fun FormatLine.titleRes(): Int = when (this) {
    FormatLine.AV1 -> R.string.formats_line_av1
    FormatLine.HEVC -> R.string.formats_line_hevc
    FormatLine.AVC -> R.string.formats_line_avc
    FormatLine.VC1 -> R.string.formats_line_vc1
    FormatLine.VP9 -> R.string.formats_line_vp9
    FormatLine.MPEG2 -> R.string.formats_line_mpeg2
    FormatLine.XVID_DIVX -> R.string.formats_line_xvid
    FormatLine.TRUEHD_ATMOS -> R.string.formats_line_truehd
    FormatLine.DTS_HD_X -> R.string.formats_line_dtshd
    FormatLine.DTS -> R.string.formats_line_dts
    FormatLine.DDP -> R.string.formats_line_ddp
    FormatLine.DD -> R.string.formats_line_dd
    FormatLine.AAC_OPUS -> R.string.formats_line_aac
    FormatLine.STEREO -> R.string.formats_line_stereo
    FormatLine.HDR10_PLUS -> R.string.formats_line_hdr10plus
    FormatLine.HI10P -> R.string.formats_line_hi10p
    FormatLine.INTERLACED -> R.string.formats_line_interlaced
    FormatLine.THREE_D -> R.string.formats_line_3d
    FormatLine.HIGH_FRAME_RATE -> R.string.formats_line_hfr
    FormatLine.AI_UPSCALE -> R.string.formats_line_ai_upscale
    FormatLine.IMAX_OPEN_MATTE -> R.string.formats_line_imax
    FormatLine.CAM -> R.string.formats_line_cam
    FormatLine.DISC_IMAGE -> R.string.formats_line_disc
    FormatLine.HARDCODED_SUBS -> R.string.formats_line_hardsubs
    FormatLine.SAMPLE -> R.string.formats_line_sample
    FormatLine.ORIGINAL_LANGUAGE -> R.string.formats_line_original
    FormatLine.EXTENDED -> R.string.formats_line_extended
}

/** What the line is, shown before what this TV did with it. Sound lines say only the second. */
@StringRes
internal fun FormatLine.aboutRes(): Int? = when (this) {
    FormatLine.AV1 -> R.string.formats_line_av1_sub
    FormatLine.HEVC -> R.string.formats_line_hevc_sub
    FormatLine.AVC -> R.string.formats_line_avc_sub
    FormatLine.VC1 -> R.string.formats_line_vc1_sub
    FormatLine.VP9 -> R.string.formats_line_vp9_sub
    FormatLine.MPEG2 -> R.string.formats_line_mpeg2_sub
    FormatLine.XVID_DIVX -> R.string.formats_line_xvid_sub
    FormatLine.STEREO -> R.string.formats_line_stereo_sub
    FormatLine.HI10P -> R.string.formats_line_hi10p_sub
    FormatLine.INTERLACED -> R.string.formats_line_interlaced_sub
    FormatLine.THREE_D -> R.string.formats_line_3d_sub
    FormatLine.HIGH_FRAME_RATE -> R.string.formats_line_hfr_sub
    FormatLine.AI_UPSCALE -> R.string.formats_line_ai_upscale_sub
    FormatLine.IMAX_OPEN_MATTE -> R.string.formats_line_imax_sub
    FormatLine.CAM -> R.string.formats_line_cam_sub
    FormatLine.DISC_IMAGE -> R.string.formats_line_disc_sub
    FormatLine.HARDCODED_SUBS -> R.string.formats_line_hardsubs_sub
    FormatLine.SAMPLE -> R.string.formats_line_sample_sub
    FormatLine.ORIGINAL_LANGUAGE -> R.string.formats_line_original_sub
    FormatLine.EXTENDED -> R.string.formats_line_extended_sub
    else -> null
}

@StringRes
internal fun DeviceNote.textRes(): Int? = when (this) {
    DeviceNote.PLAYS -> R.string.formats_note_plays
    DeviceNote.PLAYS_SLOWLY -> R.string.formats_note_slow
    DeviceNote.FAILS -> R.string.formats_note_fails
    DeviceNote.NOT_CHECKED -> R.string.formats_note_not_checked
    DeviceNote.PASSES_THROUGH -> R.string.formats_note_passes
    DeviceNote.DECODED -> R.string.formats_note_decoded
    DeviceNote.PLAYS_AS_HDR10 -> R.string.formats_note_as_hdr10
    DeviceNote.NONE -> null
}

@Composable
internal fun formatLineSubtitle(line: FormatLine, verdict: FormatVerdict): String? {
    val about = line.aboutRes()?.let { stringResource(it) }
    val note = verdict.note.textRes()?.let { stringResource(it) }
    return when {
        about != null && note != null -> stringResource(R.string.formats_note_join, about, note)
        else -> about ?: note
    }
}

@StringRes
internal fun Choice.labelRes(): Int = when (this) {
    Choice.DONT_MIND -> R.string.formats_choice_dont_mind
    Choice.PREFER -> R.string.formats_choice_prefer
    Choice.MUST -> R.string.formats_choice_must
    Choice.NEVER -> R.string.formats_choice_never
}

/** The value a line shows: the choice, or how Arc already treats the format on this TV. */
@StringRes
internal fun lineValueRes(choice: Choice, verdict: FormatVerdict): Int = when {
    verdict.handling == TvHandling.HIDDEN_FOR_TV -> R.string.formats_hidden_for_tv
    verdict.handling == TvHandling.LOWER_FOR_TV && choice == Choice.DONT_MIND -> R.string.formats_lower_for_tv
    else -> choice.labelRes()
}

@StringRes
internal fun StartSpeed?.titleRes(): Int = when (this) {
    StartSpeed.FAST -> R.string.start_fast
    StartSpeed.BALANCED -> R.string.start_balanced
    StartSpeed.WAIT_FOR_BEST -> R.string.start_wait
    null -> R.string.start_custom
}

@StringRes
internal fun StartSpeed?.descriptionRes(): Int = when (this) {
    StartSpeed.FAST -> R.string.start_fast_sub
    StartSpeed.BALANCED -> R.string.start_balanced_sub
    StartSpeed.WAIT_FOR_BEST -> R.string.start_wait_sub
    null -> R.string.start_custom_sub
}

@StringRes
internal fun AggregatorMode.titleRes(): Int = when (this) {
    AggregatorMode.ADDON_DECIDES -> R.string.addon_mode_addon
    AggregatorMode.BLEND -> R.string.addon_mode_blend
    AggregatorMode.ARC_DECIDES -> R.string.addon_mode_arc
}

@StringRes
internal fun AggregatorMode.descriptionRes(): Int = when (this) {
    AggregatorMode.ADDON_DECIDES -> R.string.addon_mode_addon_sub
    AggregatorMode.BLEND -> R.string.addon_mode_blend_sub
    AggregatorMode.ARC_DECIDES -> R.string.addon_mode_arc_sub
}

@StringRes
internal fun SourceWait.labelRes(): Int = when (this) {
    SourceWait.NEVER -> R.string.source_priority_wait_never
    SourceWait.TWO_SECONDS -> R.string.source_priority_wait_2
    SourceWait.FIVE_SECONDS -> R.string.source_priority_wait_5
}

@StringRes
internal fun SourceKind.lineSubRes(): Int = when (this) {
    SourceKind.MEDIA_SERVER -> R.string.source_priority_kind_server
    SourceKind.ADDON -> R.string.source_priority_kind_addon
    SourceKind.DEBRID -> R.string.source_priority_kind_debrid
    SourceKind.USENET -> R.string.source_priority_kind_usenet
    SourceKind.PLUGIN -> R.string.source_priority_kind_plugin
}

@StringRes
internal fun SourceKind.groupRes(): Int = when (this) {
    SourceKind.MEDIA_SERVER -> R.string.source_priority_group_servers
    SourceKind.ADDON -> R.string.source_priority_group_addons
    SourceKind.DEBRID -> R.string.source_priority_group_debrid
    SourceKind.USENET -> R.string.source_priority_group_usenet
    SourceKind.PLUGIN -> R.string.source_priority_group_plugins
}
