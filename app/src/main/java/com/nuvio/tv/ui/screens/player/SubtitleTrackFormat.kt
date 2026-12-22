package com.nuvio.tv.ui.screens.player

import androidx.media3.common.Format
import java.util.Locale

internal fun closedCaptionName(mimeType: String?): String? = when (mimeType) {
    androidx.media3.common.MimeTypes.APPLICATION_CEA608, androidx.media3.common.MimeTypes.APPLICATION_MP4CEA608 -> "CEA-608"
    androidx.media3.common.MimeTypes.APPLICATION_CEA708 -> "CEA-708"
    else -> null
}

/** Extraction-time decoding moves the original subtitle MIME type into Format.codecs. */
internal fun subtitleCodecName(format: Format): String? =
    closedCaptionName(format.sampleMimeType)
        ?: CustomDefaultTrackNameProvider.formatNameFromMime(format.sampleMimeType)
        ?: format.codecs?.split(',')?.firstNotNullOfOrNull {
            CustomDefaultTrackNameProvider.formatNameFromMime(it.trim().lowercase(Locale.ROOT))
        }
