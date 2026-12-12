package com.nuvio.tv.castellano

import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi

/**
 * Orquestador externo desacoplado ([Player.Listener]) para Media3 / ExoPlayer.
 * Respeta el motor Auto-Surround / Passthrough propio del fork aplicando únicamente
 * [TrackSelectionOverride] sobre el grupo/índice de pista seleccionado.
 */
@OptIn(UnstableApi::class)
class CastellanoTrackOrchestrator(
    private val player: Player,
    private val modeProvider: () -> CastellanoMode
) : Player.Listener {

    private var appliedForCurrentTracks = false

    override fun onTracksChanged(tracks: Tracks) {
        val mode = modeProvider()
        if (mode == CastellanoMode.VOSE || appliedForCurrentTracks) return

        val spanishTracks = mutableListOf<Triple<Tracks.Group, Int, androidx.media3.common.Format>>()
        for (trackGroup in tracks.groups) {
            if (trackGroup.type != C.TRACK_TYPE_AUDIO) continue
            for (i in 0 until trackGroup.length) {
                val format = trackGroup.getTrackFormat(i)
                if (AudioCastellano.esCodigoEspanol(format.language)) {
                    spanishTracks.add(Triple(trackGroup, i, format))
                }
            }
        }

        if (spanishTracks.isEmpty()) return

        // 1. Pista con marcador explícito de Castellano
        var selected = spanishTracks.firstOrNull { (_, _, fmt) ->
            AudioCastellano.esPistaCastellanoConfirmada(fmt)
        }

        // 2. Deducción Multi-Spanish: si hay >= 2 pistas spa/es y alguna es explícitamente latina,
        // la(s) no latina(s) se deducen como Castellano.
        if (selected == null && spanishTracks.size >= 2) {
            val hasExplicitLatino = spanishTracks.any { (_, _, fmt) -> AudioCastellano.esPistaLatina(fmt) }
            if (hasExplicitLatino) {
                selected = spanishTracks.firstOrNull { (_, _, fmt) -> !AudioCastellano.esPistaLatina(fmt) }
            }
        }

        // 3. Fallback: primera pista spa/es que no sea latina
        if (selected == null) {
            selected = spanishTracks.firstOrNull { (_, _, fmt) -> AudioCastellano.esPistaCastellanoValida(fmt) }
        }

        if (selected != null) {
            val (group, index, format) = selected
            val label = EtiquetaPista.formatearEtiquetaAudio(format)
            Log.d(TAG, "TrackSelectionOverride -> $label")
            val override = TrackSelectionOverride(group.mediaTrackGroup, index)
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
        private const val TAG = "CastellanoOrchestrator"
    }
}
