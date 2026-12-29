package com.razor.drive.ui.search

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.filled.Home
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
 * Resting look (peek state): a top drag handle, the "Where to?" search bar with no microphone
 * button, a subtle progress/status indicator below the bar, and Home and Work quick-action pills.
 * Bottom navigation bar insets sit below the pills, so the resting content is never clipped.
 *
 * Active look (while the search field has focus and the keyboard is open): a top preview card for
 * the best match appears above the search bar, the bar shows a back arrow on the left and a clear
 * (X) button on the right, a loading status line sits below the bar, and a scrollable results list
 * fills the space above the keyboard. Every result row and the top match card have a "Go" button
 * that starts navigation immediately.
 *
 * Pulling the sheet up while resting shows the recent destinations list. When [shortcutTarget] is
 * set, a banner asks the user to choose a place for Home or Work, and the next chosen place is saved.
 *
 * @param searchState Search text, focus, loading, and results state.
 * @param savedPlaces Home and Work shortcuts plus recent destinations.
 * @param shortcutTarget Shortcut waiting for a place, or null during normal search.
 * @param isExpanded True while the sheet is settled in the expanded state.
 * @param focusSignal Increment to move focus into the search field and show the keyboard.
 * @param onQueryChange Called on every search text change.
 * @param onFocusChanged Called when the search field gains or loses focus.
 * @param onPlaceClick Called when a result row or recent destination is tapped for a route preview.
 * @param onGoClick Called when a "Go" button is tapped to start navigation immediately.
 * @param onBackClick Called when the back arrow or the clear (X) button resets the search.
 * @param onShortcutClick Called when Home or Work is tapped.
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
    onGoClick: (PlaceResult) -> Unit,
    onBackClick: () -> Unit,
    onShortcutClick: (PlaceShortcut) -> Unit,
    onCancelShortcut: () -> Unit,
    modifier: Modifier = Modifier,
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
    val places = (searchState.status as? SearchStatus.Results)
        ?.places
        ?.takeIf { searchState.isPanelVisible }
        .orEmpty()
    val topMatch = if (searchActive) places.firstOrNull() else null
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
            val visibleTopMatch = topMatch
            AnimatedVisibility(
                visible = searchActive && visibleTopMatch != null,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically(),
            ) {
                if (visibleTopMatch != null) {
                    TopMatchCard(
                        place = visibleTopMatch,
                        onGoClick = { onGoClick(visibleTopMatch) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 10.dp),
                    )
                }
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
            Spacer(Modifier.height(6.dp))
            SearchStatusIndicator(
                state = searchState,
                modifier = Modifier.fillMaxWidth(),
            )
            if (searchActive) {
                Spacer(Modifier.height(8.dp))
                SearchResultsList(
                    state = searchState,
                    onPlaceClick = onPlaceClick,
                    onGoClick = onGoClick,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                )
            } else {
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ShortcutPill(
                        label = stringResource(R.string.shortcut_home),
                        onClick = { onShortcutClick(PlaceShortcut.HOME) },
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Home,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    ShortcutPill(
                        label = stringResource(R.string.shortcut_work),
                        onClick = { onShortcutClick(PlaceShortcut.WORK) },
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_shortcut_work),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
                if (isExpanded) {
                    Spacer(Modifier.height(12.dp))
                } else {
                    // Resting sheet: the navigation bar inset fills the space below the pills, so
                    // the recent destinations list starts below the visible peek area.
                    Spacer(Modifier.height(8.dp))
                    Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
                }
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
@Composable
private fun ShortcutPill(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: @Composable () -> Unit,
) {
    Surface(
        modifier = modifier
            .height(40.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick),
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
