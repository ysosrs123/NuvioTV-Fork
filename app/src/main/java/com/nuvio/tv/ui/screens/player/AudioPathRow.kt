package com.nuvio.tv.ui.screens.player

/** A PCM track that opens while Arc's IEC output is about to take over does not write the row. */
internal fun holdPcmAudioPath(pcm: Boolean, iecOpenPending: Boolean): Boolean = pcm && iecOpenPending

/** Whether the Audio Path row is written (again) when playback starts. */
internal fun audioPathRowDue(rowWritten: Boolean, rowFromIec: Boolean, iecActive: Boolean): Boolean =
    !rowWritten || (iecActive && !rowFromIec)

/**
 * The audio path the saved last-playback card keeps at close: the card's own when it has one, unless the row was
 * written again for Arc's IEC output after the card was saved at the first frame.
 */
internal fun audioPathForCardAtClose(saved: String?, atClose: String?, rowFromIec: Boolean): String? = when {
    atClose == null -> saved
    saved == null -> atClose
    rowFromIec && saved != atClose -> atClose
    else -> saved
}
