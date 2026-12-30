package com.razor.drive.ui.search

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.razor.drive.R
import com.razor.drive.model.PlaceResult
import com.razor.drive.model.SearchFailure
import com.razor.drive.model.SearchProvider

/**
 * Scrollable list of live search results shown above the keyboard while the search field is active.
 *
 * Each result row shows the place name, full address, distance in miles, and category icon.
 * Tapping the row opens the place details sheet and centers the destination pin on the map.
 * While a newer search runs, the last finished results stay on screen; the status line above the
 * list shows a small spinner next to their count. "Searching…" takes the place of the list only
 * when no results are on screen yet.
 *
 * @param state Current search UI state.
 * @param onPlaceClick Called when the user taps a result row.
 */
@Composable
fun SearchResultsList(
    state: SearchUiState,
    onPlaceClick: (PlaceResult) -> Unit,
    modifier: Modifier = Modifier,
) {
    // With an empty or dismissed query there is nothing to list yet.
    if (!state.isPanelVisible) return
    when (val status = state.status) {
        SearchStatus.Idle -> SearchingRow(modifier)
        SearchStatus.NoResults -> if (state.isSearching) {
            // A newer search is on its way: no empty message for the query the user just changed.
            SearchingRow(modifier)
        } else {
            SearchMessageRow(modifier) {
                Text(
                    text = stringResource(R.string.search_no_results, state.query.trim()),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        is SearchStatus.Failed -> if (state.isSearching) {
            SearchingRow(modifier)
        } else {
            SearchMessageRow(modifier) {
                val message = when (status.failure) {
                    SearchFailure.NETWORK -> R.string.search_error_network
                    SearchFailure.FALLBACK_DISABLED -> R.string.search_error_fallback_disabled
                }
                Text(
                    text = stringResource(message),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        is SearchStatus.Results -> LazyColumn(modifier = modifier) {
            itemsIndexed(
                items = status.places,
                key = { index, place -> "${place.id}:$index" },
            ) { index, place ->
                SearchResultRow(
                    place = place,
                    onClick = { onPlaceClick(place) },
                )
                if (index < status.places.lastIndex) {
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 4.dp),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                    )
                }
            }
            if (status.usedFallback) {
                val note = when (status.provider) {
                    SearchProvider.PHOTON -> R.string.search_google_fallback_note
                    SearchProvider.GOOGLE, SearchProvider.NOMINATIM -> R.string.search_fallback_note
                }
                item {
                    Text(
                        text = stringResource(note),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 10.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun SearchMessageRow(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        content()
    }
}

/** Row with a spinner and "Searching…" shown while a search runs and no results are on screen. */
@Composable
private fun SearchingRow(modifier: Modifier = Modifier) {
    SearchMessageRow(modifier) {
        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
        Spacer(Modifier.width(12.dp))
        Text(
            text = stringResource(R.string.search_searching),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** One live search result: name, full address, distance in miles, and category icon. */
@Composable
private fun SearchResultRow(
    place: PlaceResult,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.size(40.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    painter = painterResource(place.type.iconRes),
                    contentDescription = stringResource(place.type.labelRes),
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = place.name,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (place.subtitle.isNotBlank()) {
                Text(
                    text = place.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            place.distanceMiles?.let { miles ->
                Spacer(Modifier.height(2.dp))
                Text(
                    text = formatMiles(miles),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                )
            }
        }
    }
}

/** One recent destination row: category icon, name, address, and distance when known. */
@Composable
internal fun PlaceResultRow(
    place: PlaceResult,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.size(40.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    painter = painterResource(place.type.iconRes),
                    contentDescription = stringResource(place.type.labelRes),
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = place.name,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (place.subtitle.isNotBlank()) {
                Text(
                    text = place.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        place.distanceMiles?.let { miles ->
            Spacer(Modifier.width(12.dp))
            Text(
                text = formatMiles(miles),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}
