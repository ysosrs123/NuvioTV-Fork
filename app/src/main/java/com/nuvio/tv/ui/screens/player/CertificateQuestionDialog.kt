@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.nuvio.tv.ui.screens.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.core.network.CertificateProblem
import com.nuvio.tv.core.ratinglimit.SourcePin
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.components.OwnerPinDialog
import com.nuvio.tv.ui.components.SourcePinViewModel
import com.nuvio.tv.ui.screens.settings.SettingsDialogActionButton
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.util.contentTextDirection
import com.nuvio.tv.ui.util.keepLtr
import java.text.DateFormat
import java.util.Date

/** Back and the first focus mean "Don't play". In a profile with a rating limit "Play anyway" needs the main profile's PIN. */
@Composable
internal fun CertificateQuestionDialog(
    question: CertificateQuestion,
    onAnswer: (playAnyway: Boolean) -> Unit,
    pins: SourcePinViewModel = hiltViewModel()
) {
    val pinAnswer by pins.state.collectAsStateWithLifecycle()
    val pin = pins.current(pinAnswer)
    var showDetails by remember(question) { mutableStateOf(false) }
    var playPressed by remember(question) { mutableStateOf(false) }
    val askForPin = (pin as? SourcePin.Ask)?.takeIf { playPressed }

    // The answer whether a PIN is needed may still be on its way when the button is pressed.
    LaunchedEffect(playPressed, pin) {
        if (playPressed && pin == SourcePin.Open) onAnswer(true)
    }
    NuvioDialog(
        onDismiss = { if (showDetails) showDetails = false else onAnswer(false) },
        title = "",
        width = 540.dp,
        covered = askForPin != null
    ) {
        if (showDetails) CertificateDetails(question) { showDetails = false }
        else CertificateQuestionBody(
            question = question,
            onDetails = { showDetails = true },
            onPlay = { playPressed = true },
            onDecline = { onAnswer(false) }
        )
    }
    if (askForPin != null) {
        LaunchedEffect(Unit) { pins.clearError() }
        val working by pins.working.collectAsStateWithLifecycle()
        val error by pins.error.collectAsStateWithLifecycle()
        OwnerPinDialog(
            owner = askForPin.owner,
            heading = stringResource(R.string.certificate_pin_heading, askForPin.owner.name),
            support = stringResource(R.string.source_pin_why, askForPin.profileName),
            isWorking = working,
            errorMessage = error,
            onClearError = pins::clearError,
            onDismiss = { playPressed = false },
            onSubmit = { entered -> pins.submit(askForPin, entered, remember = false) { if (playPressed) onAnswer(true) } }
        )
    }
}

@Composable
private fun ColumnScope.CertificateQuestionBody(
    question: CertificateQuestion,
    onDetails: () -> Unit,
    onPlay: () -> Unit,
    onDecline: () -> Unit
) {
    DialogText {
        Line(stringResource(R.string.certificate_card_title), MaterialTheme.typography.titleLarge)
        Fact(stringResource(R.string.certificate_question_source), certificateSourceLine(question.sourceName, question.facts.site))
        Line(
            stringResource(
                when (question.problem) {
                    CertificateProblem.EXPIRED -> R.string.certificate_question_expired
                    CertificateProblem.NAME_MISMATCH -> R.string.certificate_question_other_name
                    CertificateProblem.UNTRUSTED -> R.string.certificate_question_unknown_issuer
                }
            ),
            MaterialTheme.typography.bodyMedium
        )
        Line(stringResource(R.string.certificate_question_risk), MaterialTheme.typography.bodyMedium)
        Line(
            stringResource(R.string.certificate_question_remembers, question.facts.site.keepLtr()),
            MaterialTheme.typography.bodySmall,
            NuvioTheme.extendedColors.textSecondary
        )
    }
    Buttons {
        SettingsDialogActionButton(text = stringResource(R.string.certificate_question_details), onClick = onDetails)
        SettingsDialogActionButton(text = stringResource(R.string.certificate_question_play), onClick = onPlay)
        SettingsDialogActionButton(
            text = stringResource(R.string.certificate_question_decline),
            onClick = onDecline,
            primary = true,
            modifier = Modifier.focusRequester(rememberFirstFocus())
        )
    }
}

@Composable
private fun ColumnScope.CertificateDetails(question: CertificateQuestion, onBack: () -> Unit) {
    val dates = remember { DateFormat.getDateInstance(DateFormat.MEDIUM) }
    val facts = question.facts
    DialogText {
        Line(stringResource(R.string.certificate_question_details), MaterialTheme.typography.titleLarge)
        Line(
            stringResource(R.string.certificate_details_hint),
            MaterialTheme.typography.bodySmall,
            NuvioTheme.extendedColors.textSecondary
        )
        Fact(stringResource(R.string.certificate_details_server), facts.site.keepLtr())
        Fact(stringResource(R.string.certificate_details_issued_to), certificateHolder(facts.subject).keepLtr())
        Fact(stringResource(R.string.certificate_details_issued_by), certificateHolder(facts.issuer).keepLtr())
        Fact(
            stringResource(R.string.certificate_details_valid),
            stringResource(
                R.string.certificate_details_from_to, dates.format(Date(facts.validFromMs)), dates.format(Date(facts.validUntilMs))
            )
        )
        Fact(stringResource(R.string.certificate_details_fingerprint), fingerprintGroups(facts.fingerprint).keepLtr())
    }
    Buttons {
        SettingsDialogActionButton(
            text = stringResource(R.string.certificate_details_back),
            onClick = onBack,
            primary = true,
            modifier = Modifier.focusRequester(rememberFirstFocus())
        )
    }
}

@Composable
private fun rememberFirstFocus(): FocusRequester {
    val first = remember { FocusRequester() }
    LaunchedEffect(first) {
        withFrameNanos { }
        runCatching { first.requestFocus() }
    }
    return first
}

@Composable
private fun ColumnScope.DialogText(content: @Composable ColumnScope.() -> Unit) = Column(
    modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
    verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm),
    content = content
)

/** Long words in some languages need a second line, which the usual row of buttons doesn't have. */
@Composable
private fun Buttons(content: @Composable () -> Unit) = FlowRow(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm, Alignment.End),
    verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)
) { content() }

@Composable
private fun Line(text: String, style: TextStyle, color: Color = NuvioTheme.colors.TextPrimary) = Text(
    text = text,
    style = style.copy(textDirection = text.contentTextDirection()),
    color = color,
    modifier = Modifier.fillMaxWidth()
)

@Composable
private fun Fact(label: String, value: String) = Row(horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)) {
    val style = MaterialTheme.typography.bodySmall
    Text(
        text = label,
        style = style.copy(textDirection = label.contentTextDirection()),
        color = NuvioTheme.extendedColors.textSecondary,
        modifier = Modifier.width(128.dp)
    )
    Text(
        text = value,
        // Beside its label also where a name in Latin letters stands in a page read from the right.
        style = style.copy(
            textDirection = value.contentTextDirection(),
            textAlign = if (LocalLayoutDirection.current == LayoutDirection.Rtl) TextAlign.Right else TextAlign.Left
        ),
        color = NuvioTheme.colors.TextPrimary,
        modifier = Modifier.weight(1f)
    )
}

/** The add-on's name and, behind it, the server that really failed. */
internal fun certificateSourceLine(sourceName: String?, site: String): String =
    listOfNotNull(sourceName?.trim()?.takeIf { it.isNotEmpty() && !it.equals(site, ignoreCase = true) }, site.keepLtr())
        .joinToString(", ")

private val NAME_PART = Regex("""(?:^|,)\s*(CN|O)=((?:\\.|[^,\\])+)""")

/** The name a person would know from a certificate's "CN=films.example,O=Films", or the whole text when it has none. */
internal fun certificateHolder(distinguishedName: String): String {
    val parts = NAME_PART.findAll(distinguishedName).associate { it.groupValues[1] to it.groupValues[2] }
    val name = parts["CN"] ?: parts["O"] ?: return distinguishedName
    return name.replace(Regex("""\\(.)"""), "$1").trim()
}

/** "4F 1C 92": the way other programs show a fingerprint, so the two can be compared. */
internal fun fingerprintGroups(fingerprint: String): String = fingerprint.uppercase(java.util.Locale.ROOT).chunked(2).joinToString(" ")
