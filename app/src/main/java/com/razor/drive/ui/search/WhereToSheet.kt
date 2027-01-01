package com.razor.drive.ui.search

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.razor.drive.R
import com.razor.drive.model.PlaceResult
import com.razor.drive.model.PlaceShortcut
import com.razor.drive.model.SavedPlaces

/** Dark container color of the "Where to?" bottom sheet in both the resting and expanded states. */
val SheetContainerColor = Color(0xFF17181C)

/** Light foreground color used on the dark bottom sheet. */
val SheetContentColor = Color(0xFFF3F4F6)

/**
 * Height of the compact collapsed sheet content above the navigation bar inset: the drag handle,
 * the "Where to?" search bar, and a small bottom margin. Floating map controls use this same
 * height so they sit cleanly above the collapsed sheet.
 */
val WHERE_TO_COLLAPSED_CONTENT_HEIGHT = 84.dp

/** Which parts of the "Where to?" sheet are visible at the current detent and search state. */
data class WhereToSheetContentState(
    val compact: Boolean,
    val showStatus: Boolean,
    val showShortcuts: Boolean,
    val showRecents: Boolean,
    val showResults: Boolean,
)

/**
 * The collapsed peek shows only the drag handle and search bar. Swiping the sheet up expands it
 * and reveals the status line, Home/Work shortcuts, and recent destinations. An active search
 * shows the status line and results list.
 */
fun whereToSheetContentState(isExpanded: Boolean, searchActive: Boolean): WhereToSheetContentState {
    val compact = !isExpanded && !searchActive
    return WhereToSheetContentState(
        compact = compact,
        showStatus = !compact,
        showShortcuts = !compact && !searchActive,
        showRecents = !compact && !searchActive,
        showResults = !compact && searchActive,
    )
}

/**
 * Dark Material color scheme used inside the bottom sheet, whatever the app theme is. It keeps the
 * sheet dark with readable light text and a soft blue accent for buttons, progress, and highlights.
 */
internal val SheetColorScheme = darkColorScheme(
    primary = Color(0xFF9FCAFF),
    onPrimary = Color(0xFF003258),
    primaryContainer = Color(0xFF1F4B73),
    onPrimaryContainer = Color(0xFFD3E4FF),
    secondary = Color(0xFFBFC7DC),
    onSecondary = Color(0xFF293041),
    secondaryContainer = Color(0xFF343C4C),
    onSecondaryContainer = Color(0xFFDCE3F5),
    tertiary = Color(0xFF9FCAFF),
    onTertiary = Color(0xFF003258),
    tertiaryContainer = Color(0xFF23364A),
    onTertiaryContainer = Color(0xFFD3E4FF),
    background = SheetContainerColor,
    onBackground = SheetContentColor,
    surface = SheetContainerColor,
    onSurface = SheetContentColor,
    surfaceVariant = Color(0xFF2A2D35),
    onSurfaceVariant = Color(0xFFB8BCC6),
    outline = Color(0xFF8E939E),
    outlineVariant = Color(0xFF3A3D45),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
)

/**
 * Content of the dark, Waze-style pull-up "Where to?" bottom sheet. There is no bottom navigation
 * bar inside it.
 *
 * Collapsed look (initial peek state): only the top drag handle and the "Where to?" search bar
 * with no microphone button are visible, with the navigation bar inset below the bar.
 *
 * Expanded look (after swiping up): a subtle progress/status indicator sits below the bar,
 * followed by Home and Work quick-action pills and the recent destinations list. When
 * [shortcutTarget] is set, a banner asks the user to choose a place for Home or Work, and the next
 * chosen place is saved as the draft in the Set Home / Set Work card. Long-pressing a set Home or
 * Work pill opens that card to change or remove the saved place.
 *
 * Active look (while the search field has focus and the keyboard is open): the bar shows a back
 * arrow on the left and a clear (X) button on the right, a loading status line sits below the bar,
 * and a scrollable results list fills the space above the keyboard. Every result row opens the
 * place details sheet when tapped. Swiping the sheet down returns to the collapsed look.
 *
 * @param searchState Search text, focus, loading, and results state.
 * @param savedPlaces Home and Work shortcuts plus recent destinations.
 * @param shortcutTarget Shortcut waiting for a place, or null during normal search.
 * @param isExpanded True while the sheet is settled in the expanded state.
 * @param focusSignal Increment to move focus into the search field and show the keyboard.
 * @param onQueryChange Called on every search text change.
 * @param onFocusChanged Called when the search field gains or loses focus.
 * @param onPlaceClick Called when a result row or recent destination is tapped for place details.
 * @param onBackClick Called when the back arrow or the clear (X) button resets the search.
 * @param onShortcutClick Called when Home or Work is tapped.
 * @param onShortcutLongClick Called when a Home or Work pill is long-pressed to edit it.
 * @param onCancelShortcut Called when the shortcut banner is cancelled.
 */
@Composable
fun WhereToSheet(
    searchState: SearchUiState,
    savedPlaces: SavedPlaces,
    shortcutTarget: PlaceShortcut?,
    isExpanded: Boolean,
    focusSignal: Int,
    onQueryChange: (String) -> Unit,
    onFocusChanged: (Boolean) -> Unit,
    onPlaceClick: (PlaceResult) -> Unit,
    onBackClick: () -> Unit,
    onShortcutClick: (PlaceShortcut) -> Unit,
    onCancelShortcut: () -> Unit,
    modifier: Modifier = Modifier,
    onShortcutLongClick: (PlaceShortcut) -> Unit = {},
) {
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    LaunchedEffect(focusSignal) {
        if (focusSignal > 0) {
            focusRequester.requestFocus()
            keyboardController?.show()
        }
    }
    val searchActive = searchState.isFieldFocused
    val content = whereToSheetContentState(isExpanded = isExpanded, searchActive = searchActive)
    // Give the active search more room above the keyboard; keep the resting sheet lower.
    val heightFraction = if (searchActive) 0.96f else 0.88f

    MaterialTheme(colorScheme = SheetColorScheme) {
        Column(
            modifier = modifier
                .fillMaxWidth()
                .fillMaxHeight(heightFraction)
                // While expanded, keep the content above the keyboard and the navigation bar.
                // While resting, the navigation bar inset sits below the quick-action pills instead.
                .then(
                    if (isExpanded) {
                        Modifier.windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars))
                    } else {
                        Modifier
                    },
                )
                .padding(horizontal = 16.dp),
        ) {
            SheetDragHandle()
            if (searchActive && shortcutTarget != null) {
                ShortcutBanner(
                    shortcut = shortcutTarget,
                    onCancel = onCancelShortcut,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp),
                )
            }
            SearchBarPill(
                query = searchState.query,
                active = searchActive,
                onQueryChange = onQueryChange,
                onBackClick = onBackClick,
                onFocusChanged = onFocusChanged,
                focusRequester = focusRequester,
                modifier = Modifier.fillMaxWidth(),
            )
            if (content.compact) {
                // Collapsed peek: handle and search bar only, above the navigation bar inset.
                Spacer(Modifier.height(8.dp))
                Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
            } else {
                Spacer(Modifier.height(6.dp))
                if (content.showStatus) {
                    SearchStatusIndicator(
                        state = searchState,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (content.showResults) {
                    Spacer(Modifier.height(8.dp))
                    SearchResultsList(
                        state = searchState,
                        onPlaceClick = onPlaceClick,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                    )
                } else {
                    Spacer(Modifier.height(10.dp))
                    if (content.showShortcuts) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ShortcutPill(
                                label = stringResource(PlaceShortcut.HOME.labelRes),
                                onClick = { onShortcutClick(PlaceShortcut.HOME) },
                                onLongClick = { onShortcutLongClick(PlaceShortcut.HOME) },
                            ) {
                                Icon(
                                    painter = painterResource(PlaceShortcut.HOME.iconRes),
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            ShortcutPill(
                                label = stringResource(PlaceShortcut.WORK.labelRes),
                                onClick = { onShortcutClick(PlaceShortcut.WORK) },
                                onLongClick = { onShortcutLongClick(PlaceShortcut.WORK) },
                            ) {
                                Icon(
                                    painter = painterResource(PlaceShortcut.WORK.iconRes),
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                    }
                    if (content.showRecents) {
                        RecentDestinations(
                            recents = savedPlaces.recents,
                            onPlaceClick = onPlaceClick,
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                        )
                    }
                }
            }
        }
    }
}

/** Small rounded handle at the top of the sheet. */
@Composable
private fun SheetDragHandle(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 10.dp, bottom = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(width = 38.dp, height = 4.dp)
                .background(
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                    shape = RoundedCornerShape(50),
                ),
        )
    }
}

/** Banner shown while the user picks a place for the Home or Work shortcut. */
@Composable
private fun ShortcutBanner(
    shortcut: PlaceShortcut,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
    ) {
        Row(
            modifier = Modifier.padding(start = 14.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(
                    R.string.where_to_choose_shortcut,
                    stringResource(shortcut.labelRes),
                ),
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onCancel) {
                Text(text = stringResource(R.string.where_to_cancel))
            }
        }
    }
}

/** Dark rounded quick-action pill for Home and Work. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ShortcutPill(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    icon: @Composable () -> Unit,
) {
    Surface(
        modifier = modifier
            .height(40.dp)
            .clip(CircleShape)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            icon()
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
        }
    }
}

/**
 * Subtle status line below the search bar.
 *
 * In the resting look it is a thin two-tone progress line. While the search field is active it
 * shows a small spinner and "Searching…" while a search runs and no results are on screen, the
 * number of places found when results are ready, or a short failure or empty message. While
 * results are already on screen, the place count stays visible and a small spinner takes the
 * place of its dot until the newer search settles. The line keeps a fixed height, so the sheet
 * never jumps when the status changes.
 */
@Composable
private fun SearchStatusIndicator(
    state: SearchUiState,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.height(22.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        when (searchStatusLine(state)) {
            SearchStatusLine.SEARCHING -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(12.dp),
                        strokeWidth = 1.5.dp,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.size(8.dp))
                    Text(
                        text = stringResource(R.string.search_searching),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            SearchStatusLine.RESULTS_COUNT -> {
                val count = (state.status as SearchStatus.Results).places.size
                Row(verticalAlignment = Alignment.CenterVertically) {
                    // A spinner takes the place of the dot while a newer search runs.
                    Box(
                        modifier = Modifier.size(12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (state.isSearching) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(12.dp),
                                strokeWidth = 1.5.dp,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .background(MaterialTheme.colorScheme.primary, CircleShape),
                            )
                        }
                    }
                    Spacer(Modifier.size(2.dp))
                    Text(
                        text = pluralStringResource(
                            R.plurals.search_results_count,
                            count,
                            count,
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            SearchStatusLine.NO_RESULTS -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .background(MaterialTheme.colorScheme.outline, CircleShape),
                    )
                    Spacer(Modifier.size(8.dp))
                    Text(
                        text = stringResource(R.string.search_status_no_results),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            SearchStatusLine.FAILED -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Filled.Warning,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(13.dp),
                    )
                    Spacer(Modifier.size(6.dp))
                    Text(
                        text = stringResource(R.string.search_status_failed),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            SearchStatusLine.RESTING -> {
                // Resting sheet: a subtle two-tone progress/status line below the search bar.
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp)
                        .background(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f),
                            shape = RoundedCornerShape(1.dp),
                        ),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.28f)
                            .fillMaxHeight()
                            .background(
                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
                                shape = RoundedCornerShape(1.dp),
                            ),
                    )
                }
            }
        }
    }
}

/** Recent destinations list with a heading and an empty hint. */
@Composable
private fun RecentDestinations(
    recents: List<PlaceResult>,
    onPlaceClick: (PlaceResult) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        Text(
            text = stringResource(R.string.where_to_recents),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 4.dp, bottom = 6.dp),
        )
        if (recents.isEmpty()) {
            Text(
                text = stringResource(R.string.where_to_no_recents),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
            )
        } else {
            LazyColumn(modifier = Modifier.fillMaxWidth()) {
                itemsIndexed(
                    items = recents,
                    key = { _, place -> place.id },
                ) { _, place ->
                    PlaceResultRow(place = place, onClick = { onPlaceClick(place) })
                }
            }
        }
    }
}
