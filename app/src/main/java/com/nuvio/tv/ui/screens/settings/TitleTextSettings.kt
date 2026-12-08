package com.nuvio.tv.ui.screens.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.R
import com.nuvio.tv.data.local.LayoutPreferenceDataStore
import com.nuvio.tv.ui.components.LocalTitleText
import com.nuvio.tv.ui.components.TitleTextSize
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.launch

@HiltViewModel
class TitleTextSettingsViewModel @Inject constructor(
    private val layout: LayoutPreferenceDataStore
) : ViewModel() {
    fun setAsText(enabled: Boolean) = viewModelScope.launch { layout.setTitlesAsText(enabled) }
    fun setSize(size: TitleTextSize) = viewModelScope.launch { layout.setTitleTextSize(size) }
}

/** Lives in Layout > Home layout: titles as text instead of logo artwork, everywhere in Arc. */
@Composable
internal fun TitleTextSettingRows(viewModel: TitleTextSettingsViewModel = hiltViewModel()) {
    val prefs = LocalTitleText.current
    SettingsToggleRow(
        title = stringResource(R.string.layout_titles_as_text),
        subtitle = stringResource(R.string.layout_titles_as_text_sub),
        checked = prefs.asText,
        onToggle = { viewModel.setAsText(!prefs.asText) }
    )
    var dialogOpen by remember { mutableStateOf(false) }
    val options = TitleTextSize.entries.map { size ->
        SettingsPickerOption(
            size,
            stringResource(
                when (size) {
                    TitleTextSize.STANDARD -> R.string.layout_title_text_size_standard
                    TitleTextSize.LARGE -> R.string.layout_title_text_size_large
                    TitleTextSize.EXTRA_LARGE -> R.string.layout_title_text_size_extra_large
                }
            )
        )
    }
    SettingsActionRow(
        title = stringResource(R.string.layout_title_text_size),
        subtitle = stringResource(R.string.layout_title_text_size_sub),
        value = options.first { it.value == prefs.size }.title,
        enabled = prefs.asText,
        onClick = { dialogOpen = true }
    )
    if (dialogOpen) {
        SettingsSingleChoiceDialog(
            title = stringResource(R.string.layout_title_text_size),
            options = options,
            selectedValue = prefs.size,
            onOptionSelected = { size ->
                viewModel.setSize(size)
                dialogOpen = false
            },
            onDismiss = { dialogOpen = false },
            width = 460.dp,
            maxHeight = 400.dp
        )
    }
}
