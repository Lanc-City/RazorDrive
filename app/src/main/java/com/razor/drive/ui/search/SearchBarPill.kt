package com.razor.drive.ui.search

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.razor.drive.R

/**
 * Rounded dark "Where to?" search bar inside the bottom sheet.
 *
 * In the resting look the bar shows a search icon and the "Where to?" hint. Tapping it focuses the
 * text field and opens the keyboard. While the field has focus ([active]), the leading icon becomes
 * a back arrow that resets the search, and a clear (X) button sits on the right; both call
 * [onBackClick], which returns the sheet to its resting look. There is no microphone button.
 *
 * @param query Current search text.
 * @param active True while the search input has focus.
 * @param onQueryChange Called on every text change.
 * @param onBackClick Called when the back arrow or the clear button is pressed.
 * @param onFocusChanged Called when the text field gains or loses focus.
 * @param focusRequester Requester that moves focus into the text field.
 * @param modifier Modifier applied to the pill surface.
 */
@Composable
fun SearchBarPill(
    query: String,
    active: Boolean,
    onQueryChange: (String) -> Unit,
    onBackClick: () -> Unit,
    onFocusChanged: (Boolean) -> Unit,
    focusRequester: FocusRequester,
    modifier: Modifier = Modifier,
) {
    val keyboardController = LocalSoftwareKeyboardController.current
    val hint = stringResource(R.string.search_hint)
    val interactionSource = remember { MutableInteractionSource() }

    // Bring the keyboard up as soon as the field becomes active.
    LaunchedEffect(active) {
        if (active) keyboardController?.show()
    }

    Surface(
        modifier = modifier.height(54.dp),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                ) {
                    focusRequester.requestFocus()
                    keyboardController?.show()
                }
                .padding(start = if (active) 0.dp else 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (active) {
                IconButton(
                    onClick = onBackClick,
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.search_back),
                        tint = MaterialTheme.colorScheme.onSurface,
                    )
                }
            } else {
                Icon(
                    imageVector = Icons.Filled.Search,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.width(12.dp))
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = if (active) 4.dp else 12.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (query.isEmpty()) {
                    Text(
                        text = hint,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester)
                        .onFocusChanged { state -> onFocusChanged(state.isFocused) }
                        .semantics { contentDescription = hint },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(
                        color = MaterialTheme.colorScheme.onSurface,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    // Hide the keyboard but keep focus, so the results list stays open.
                    keyboardActions = KeyboardActions(onSearch = { keyboardController?.hide() }),
                )
            }
            if (active) {
                IconButton(
                    onClick = onBackClick,
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = stringResource(R.string.search_clear),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                Spacer(Modifier.width(16.dp))
            }
        }
    }
}
