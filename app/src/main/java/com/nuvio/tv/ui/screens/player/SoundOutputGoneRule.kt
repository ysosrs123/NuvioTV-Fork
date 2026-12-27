package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.core.player.AfrSettle
import com.nuvio.tv.ui.screens.player.iec.IecOutputRoutePolicy

/**
 * What follows the pause Android asks for when the sound output goes away. A TV or receiver drops HDMI for a moment
 * while it changes picture mode, and the film goes on once HDMI is back. A TV that was turned off stays away, and
 * headphones are taken off on purpose: there the film waits for the viewer. With Arc on the TV itself the picture stays
 * on when a soundbar goes, and the film goes on over the TV's speakers.
 */
internal object SoundOutputGoneRule {

    /** Android lists a lost output for about a second more, so an earlier reading would find it still there. */
    const val FIRST_CHECK_MS = 2_000L

    /** HDMI back within this time was a short interruption. */
    const val RETURN_WINDOW_MS = 15_000L

    /** A rebuild already under way when HDMI came back may take this much longer. */
    const val REBUILD_EXTRA_MS = 30_000L

    /** The formats of a returned output are read again before the film goes on, up to this long after the loss. */
    const val FORMATS_WAIT_MS = 8_000L

    /** A picture mode Arc asked for this shortly before the output went is taken as the cause. */
    const val OWN_SWITCH_BEFORE_MS = 10_000L

    const val POLL_MS = 250L

    private val HEADPHONE_TYPES = setOf(
        "bluetooth_a2dp", "bluetooth_sco", "ble_headset", "ble_speaker", "ble_broadcast",
        "usb_headset", "usb_device", "usb_accessory", "wired_headset", "wired_headphones"
    )

    /**
     * Whether the loss stops a film that was playing. Android also reports one while the viewer's own pause is on, such
     * as when a box changes picture mode for its screensaver; that pause stays as it is. [heldByArc]: Arc paused the
     * film itself for a moment and would play on.
     */
    fun interrupts(wasPlaying: Boolean, heldByArc: Boolean): Boolean = wasPlaying || heldByArc

    /** The thumbnails screen starts the film itself when it is done, so a short HDMI drop leaves its hold alone. */
    fun leavesThumbnailsHold(loss: Loss, heldForThumbnails: Boolean): Boolean = heldForThumbnails && loss == Loss.HDMI

    enum class Step { WAIT, PLAY, STAY_PAUSED }

    enum class Loss {
        /** The viewer's own headphones: paused until the viewer plays. */
        HEADPHONES,

        /** The box's HDMI, picture and all: paused, and [step] decides. */
        HDMI,

        /** A soundbar on a TV Arc itself runs on: nothing is held. */
        SOUND_OF_TV
    }

    /** Some boxes name their HDMI output a speaker, so on a box everything but known headphones counts as HDMI. */
    fun lossOf(routeKey: String?, onTvSet: Boolean): Loss = when {
        IecOutputRoutePolicy.routeType(routeKey) in HEADPHONE_TYPES -> Loss.HEADPHONES
        onTvSet -> Loss.SOUND_OF_TV
        else -> Loss.HDMI
    }

    /**
     * Whether a watch party takes the member as away while [loss] is still undecided. A guest steps out alone and
     * lines up again; a host would hand the room over, so there the room pauses and goes on with it.
     */
    fun awayAtOnce(loss: Loss, hostsParty: Boolean): Boolean = loss == Loss.HEADPHONES || !hostsParty

    /** [switchRequestedAtMs] is 0 when Arc asked for no picture mode; a request made after the loss counts too. */
    fun causedByOwnSwitch(goneAtMs: Long, switchRequestedAtMs: Long): Boolean =
        switchRequestedAtMs > 0L && switchRequestedAtMs >= goneAtMs - OWN_SWITCH_BEFORE_MS

    /**
     * Arc's own switch has had the time [AfrSettle] gives it. Counted from the request, so a start that already waited
     * for the TV to settle is not held for the same time again.
     */
    fun ownSwitchOver(nowMs: Long, goneAtMs: Long, switchRequestedAtMs: Long): Boolean =
        causedByOwnSwitch(goneAtMs, switchRequestedAtMs) && nowMs - switchRequestedAtMs >= AfrSettle.capMs(0L)

    /**
     * [rebuilding]: no player is ready to be started. [routeSettling]: the formats of the output are being read again.
     * A box that never reports HDMI back after Arc's own mode switch still goes on; see [ownSwitchOver].
     */
    fun step(
        sinceGoneMs: Long,
        hdmiBack: Boolean,
        ownSwitchOver: Boolean,
        rebuilding: Boolean,
        routeSettling: Boolean
    ): Step {
        if (sinceGoneMs < FIRST_CHECK_MS) return Step.WAIT
        if (hdmiBack || ownSwitchOver) {
            return when {
                rebuilding -> if (sinceGoneMs >= RETURN_WINDOW_MS + REBUILD_EXTRA_MS) Step.STAY_PAUSED else Step.WAIT
                routeSettling && !ownSwitchOver && sinceGoneMs < FORMATS_WAIT_MS -> Step.WAIT
                else -> Step.PLAY
            }
        }
        return if (sinceGoneMs >= RETURN_WINDOW_MS) Step.STAY_PAUSED else Step.WAIT
    }
}
