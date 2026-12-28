@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.account

import com.nuvio.tv.ui.screens.settings.isV2Settings
import com.nuvio.tv.ui.screens.settings.settingsItemColor
import com.nuvio.tv.ui.screens.settings.settingsItemFocus
import com.nuvio.tv.ui.screens.settings.settingsItemShape
import com.nuvio.tv.ui.theme.NuvioTheme

import android.view.InputDevice
import android.view.KeyEvent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.TextStyle
import androidx.tv.material3.Border
import com.nuvio.tv.ui.light.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import com.nuvio.tv.ui.light.Surface
import androidx.tv.material3.Text

/**
 * Where an arrow key goes from a field being typed in. While the keyboard is open it takes the arrows itself, so one
 * that arrives here means it was closed. While the cursor can still move that way ([cursorMoves]), Left and Right are its own.
 */
internal fun inputFieldLeaves(keyCode: Int, action: Int, cursorMoves: Boolean): FocusDirection? = when {
    action != KeyEvent.ACTION_DOWN -> null
    keyCode == KeyEvent.KEYCODE_DPAD_UP -> FocusDirection.Up
    keyCode == KeyEvent.KEYCODE_DPAD_DOWN -> FocusDirection.Down
    cursorMoves -> null
    keyCode == KeyEvent.KEYCODE_DPAD_LEFT -> FocusDirection.Left
    keyCode == KeyEvent.KEYCODE_DPAD_RIGHT -> FocusDirection.Right
    else -> null
}

/**
 * Whether Left or Right belongs to the cursor: only on a device that calls itself a keyboard, which many remotes do
 * too, and only until the cursor stands at that end of the text.
 */
internal fun cursorMoves(key: KeyEvent, field: TextFieldValue): Boolean =
    key.device?.keyboardType == InputDevice.KEYBOARD_TYPE_ALPHABETIC && !cursorAtEnd(key.keyCode, field)

internal fun cursorAtEnd(keyCode: Int, field: TextFieldValue): Boolean = field.selection.collapsed && when (keyCode) {
    KeyEvent.KEYCODE_DPAD_LEFT -> field.selection.start == 0
    KeyEvent.KEYCODE_DPAD_RIGHT -> field.selection.end == field.text.length
    else -> false
}

@Composable
internal fun InputField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    keyboardType: KeyboardType = KeyboardType.Text,
    isPassword: Boolean = false,
    imeAction: ImeAction = ImeAction.Done,
    /** Without one, Next moves on to the next field. */
    onImeAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val textFieldFocusRequester = remember { FocusRequester() }
    val surfaceFocusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    var isEditing by remember { mutableStateOf(false) }
    var typed by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    val field = typed.copy(text = value)
    var isFocused by remember { mutableStateOf(false) }
    val v2 = isV2Settings()
    val shape = if (v2) settingsItemShape() else RoundedCornerShape(NuvioTheme.radii.md)
    val container = if (v2) settingsItemColor(NuvioTheme.colors.BackgroundCard) else NuvioTheme.colors.BackgroundCard

    LaunchedEffect(isEditing) {
        if (isEditing) {
            textFieldFocusRequester.requestFocus()
            keyboardController?.show()
        }
    }

    Surface(
        onClick = { isEditing = true },
        modifier = modifier
            .focusRequester(surfaceFocusRequester)
            .onFocusChanged { isFocused = it.isFocused || it.hasFocus }
            .settingsItemFocus(isFocused || isEditing),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = container,
            focusedContainerColor = container
        ),
        border = if (v2) {
            ClickableSurfaceDefaults.border(border = Border.None, focusedBorder = Border.None)
        } else {
            ClickableSurfaceDefaults.border(
                border = Border(
                    border = BorderStroke(NuvioTheme.spacing.hairline, NuvioTheme.colors.Border),
                    shape = shape
                ),
                focusedBorder = Border(
                    border = NuvioTheme.focusRing.border(NuvioTheme.spacing.xxs),
                    shape = shape
                )
            )
        },
        shape = ClickableSurfaceDefaults.shape(shape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f)
    ) {
        BasicTextField(
            value = field,
            onValueChange = { next ->
                typed = next
                if (next.text != value) onValueChange(next.text)
            },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = NuvioTheme.spacing.lg, vertical = 14.dp)
                .focusRequester(textFieldFocusRequester)
                .onFocusChanged {
                    if (!it.isFocused && isEditing) {
                        isEditing = false
                        keyboardController?.hide()
                    }
                }
                .onPreviewKeyEvent { event ->
                    val key = event.nativeKeyEvent
                    val way = inputFieldLeaves(key.keyCode, key.action, cursorMoves(key, field))
                    if (way != null && !focusManager.moveFocus(way)) surfaceFocusRequester.requestFocus()
                    way != null
                },
            singleLine = true,
            keyboardOptions = KeyboardOptions(
                keyboardType = keyboardType,
                imeAction = imeAction
            ),
            keyboardActions = KeyboardActions(
                onDone = {
                    onImeAction?.invoke()
                    isEditing = false
                    keyboardController?.hide()
                },
                onNext = {
                    if (onImeAction != null) onImeAction() else focusManager.moveFocus(FocusDirection.Next)
                    isEditing = false
                    keyboardController?.hide()
                }
            ),
            textStyle = MaterialTheme.typography.bodyMedium.copy(
                color = NuvioTheme.colors.TextPrimary,
                textDirection = TextDirection.Content
            ),
            cursorBrush = SolidColor(if (isEditing) NuvioTheme.colors.Secondary else Color.Transparent),
            visualTransformation = if (isPassword) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
            decorationBox = { innerTextField ->
                if (value.isEmpty()) {
                    Text(
                        text = placeholder,
                        style = MaterialTheme.typography.bodyMedium,
                        color = NuvioTheme.colors.TextTertiary
                    )
                }
                innerTextField()
            }
        )
    }
}
