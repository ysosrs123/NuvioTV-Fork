package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.core.network.CertificateProblem
import com.nuvio.tv.core.network.ServerTrust
import com.nuvio.tv.core.network.StreamCertificateException
import com.nuvio.tv.core.network.StreamCertificateFacts
import com.nuvio.tv.core.network.StreamTrust
import com.nuvio.tv.core.network.findStreamCertificateFault
import com.nuvio.tv.domain.model.Stream
import java.io.IOException
import okhttp3.Call
import okhttp3.Request

/**
 * What the viewer is asked about a server whose certificate isn't right. [shownWith] is the error it stands in front of,
 * so a question never outlives its error. [beforePicture]: the title's loading picture stays behind it. As text it says nothing, because the player's state can end up in a log.
 */
data class CertificateQuestion(
    val problem: CertificateProblem,
    val facts: StreamCertificateFacts,
    val sourceName: String?,
    val beforePicture: Boolean = true,
    val shownWith: String = ""
) {
    override fun toString(): String = "CertificateQuestion(withheld)"
}

internal fun CertificateQuestion?.matching(error: String?): CertificateQuestion? = this?.takeIf { error != null && it.shownWith == error }

internal fun PlayerUiState.withCertificateQuestion(question: CertificateQuestion?): PlayerUiState =
    copy(certificateQuestion = question?.copy(shownWith = error.orEmpty()))

/** A source left because of its certificate. [title] is the title it was for, [stream] what brings it back. */
internal class CertificateRefusedSource(
    val question: CertificateQuestion,
    val title: String?,
    val url: String,
    val stream: Stream
)

internal enum class CertificateStep { TRY_AGAIN, WAIT, WRONG_CLOCK, NEXT_SOURCE, ASK, CARD }

internal object CertificateRule {
    /**
     * [allowedMeanwhile]: the list of allowed certificates was still being read when the connection was refused.
     * [clockWrong]: a source without a certificate still plays, so the clock is only named once Arc has none left to try.
     */
    fun step(
        canAsk: Boolean,
        clockWrong: Boolean,
        allowedMeanwhile: Boolean,
        inBackground: Boolean,
        chosenByArc: Boolean,
        pictureShown: Boolean,
        declined: Boolean
    ): CertificateStep = when {
        allowedMeanwhile -> CertificateStep.TRY_AGAIN
        inBackground -> CertificateStep.WAIT
        chosenByArc && !pictureShown -> CertificateStep.NEXT_SOURCE
        clockWrong -> CertificateStep.WRONG_CLOCK
        canAsk && !declined -> CertificateStep.ASK
        else -> CertificateStep.CARD
    }

    /** Nobody may be there when an episode started by itself, so a search it ends without a source asks nothing. */
    fun asksAtEnd(startedByViewer: Boolean, sameTitle: Boolean, declined: Boolean): Boolean =
        startedByViewer && sameTitle && !declined
}

internal sealed interface OwnCertificateAnswer {
    /** Arc's own check refuses the certificate as well. */
    class Refused(val fault: StreamCertificateException) : OwnCertificateAnswer

    /** Only the viewer's answer makes the server right, which Libmpv can't be told. */
    data object AllowedByViewer : OwnCertificateAnswer

    /** The certificate isn't the reason, or nothing can be said about it. */
    data object NotTheReason : OwnCertificateAnswer
}

/** Libmpv only says that a secure connection failed, so one small request through Arc's own client finds out why. */
internal object CertificateSecondLook {
    private val TLS_LINE = Regex("tls: |ssl: |mbedtls|handshake|certificate", RegexOption.IGNORE_CASE)

    fun isSecureConnectionFailure(mpvLog: String?): Boolean = mpvLog != null && TLS_LINE.containsMatchIn(mpvLog)

    fun ask(
        request: Request,
        calls: Call.Factory = PlayerPlaybackNetworking.oneAttemptClient(seconds = 8),
        isProven: (String) -> Boolean = StreamTrust::isProven,
        isServerHost: (String) -> Boolean = ServerTrust::isServerHost
    ): OwnCertificateAnswer = try {
        calls.newCall(request.newBuilder().header("Range", "bytes=0-0").build()).execute().use { response ->
            val hosts = generateSequence(response) { it.priorResponse }.map { it.request.url }.filter { it.isHttps }.map { it.host }
            if (hosts.all { isProven(it) || isServerHost(it) }) OwnCertificateAnswer.NotTheReason
            else OwnCertificateAnswer.AllowedByViewer
        }
    } catch (error: IOException) {
        findStreamCertificateFault(error)?.let(OwnCertificateAnswer::Refused) ?: OwnCertificateAnswer.NotTheReason
    }
}
