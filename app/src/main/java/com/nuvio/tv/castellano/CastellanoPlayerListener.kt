package com.nuvio.tv.castellano

import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi

/**
 * Capa 4: Listener externo de Media3 que fuerza la pista de audio en Castellano
 * mediante [TrackSelectionOverride] y gestiona los subtítulos forzados.
 */
@OptIn(UnstableApi::class)
class CastellanoPlayerListener(
    private val player: Player,
    private val modeProvider: () -> CastellanoMode
) : Player.Listener {

    private var appliedForCurrentTracks = false

    override fun onTracksChanged(tracks: Tracks) {
        val mode = modeProvider()
        if (mode == CastellanoMode.VOSE) return
        if (appliedForCurrentTracks) return

        // Priorizar pista con marca explícita de Castellano; si no, cualquier pista española no latina
        var candidatoGroup: Tracks.Group? = null
        var candidatoIndex = -1

        for (trackGroup in tracks.groups) {
            if (trackGroup.type != C.TRACK_TYPE_AUDIO) continue
            for (i in 0 until trackGroup.length) {
                val format = trackGroup.getTrackFormat(i)
                if (AudioCastellano.esPistaCastellanoConfirmada(format)) {
                    candidatoGroup = trackGroup
                    candidatoIndex = i
                    break
                }
                if (candidatoGroup == null && AudioCastellano.esPistaCastellanoValida(format)) {
                    candidatoGroup = trackGroup
                    candidatoIndex = i
                }
            }
            if (candidatoGroup != null &&
                AudioCastellano.esPistaCastellanoConfirmada(candidatoGroup.getTrackFormat(candidatoIndex))
            ) {
                break
            }
        }

        if (candidatoGroup != null && candidatoIndex >= 0) {
            val format = candidatoGroup.getTrackFormat(candidatoIndex)
            Log.d(TAG, "Forzando pista Castellano: ${EtiquetaPista.formatearEtiquetaAudio(format)}")
            val override = TrackSelectionOverride(candidatoGroup.mediaTrackGroup, candidatoIndex)
            player.trackSelectionParameters = player.trackSelectionParameters
                .buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
                .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
                .addOverride(override)
                .build()
            appliedForCurrentTracks = true
            SubtitulosCastellano.aplicarSubtitulosForzados(player, tracks)
        }
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
        if (playbackState == Player.STATE_IDLE || playbackState == Player.STATE_ENDED) {
            appliedForCurrentTracks = false
        }
    }

    companion object {
        private const val TAG = "CastellanoPlayer"
    }
}
