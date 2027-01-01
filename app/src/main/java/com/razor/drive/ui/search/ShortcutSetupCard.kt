package com.razor.drive.ui.search

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.razor.drive.R
import com.razor.drive.model.UserLocation
import kotlin.math.roundToInt

/**
 * Modal card shown when the user sets Home or Work.
 *
 * It never opens the keyboard by itself: the user picks "Use where I am now" or taps the
 * "Search for the address or ZIP code" row to open the address search sheet. The chosen place is
 * held as a draft until Save persists it; Cancel closes the card without changing saved shortcuts.
 * Editing an existing shortcut also offers Remove to clear it.
 *
 * @param state Current setup card state from [ShortcutSetupState].
 * @param userLocation Latest device fix for the "Use where I am now" option, or null when unknown.
 * @param onUseCurrentLocation Called when the user selects the current-location option.
 * @param onSearchClick Called when the user taps the address/ZIP search row.
 * @param onSaveClick Called when the user taps Save.
 * @param onCancelClick Called when the user taps Cancel or dismisses the dialog.
 * @param onRemoveClick Called when the user taps Remove on an already saved shortcut.
 */
@Composable
fun ShortcutSetupCard(
    state: ShortcutSetupState,
    userLocation: UserLocation?,
    onUseCurrentLocation: () -> Unit,
    onSearchClick: () -> Unit,
    onSaveClick: () -> Unit,
    onCancelClick: () -> Unit,
    onRemoveClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val hasCurrentLocation = userLocation != null
    val useCurrentSelected = state.selection == ShortcutSetupSelection.CURRENT_LOCATION && hasCurrentLocation
    val canSave = state.canSave(hasCurrentLocation)
    val selectedSearchPlace = state.draft?.takeIf { state.selection == ShortcutSetupSelection.SEARCH }
    val existingSelection = state.draft?.takeIf { state.selection == null }

    Dialog(
        onDismissRequest = onCancelClick,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        MaterialTheme(colorScheme = SheetColorScheme) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    modifier = modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(28.dp),
                    color = SheetContainerColor,
                    contentColor = SheetContentColor,
                    shadowElevation = 16.dp,
                ) {
                    Column(
                        modifier = Modifier
                            .verticalScroll(rememberScrollState())
                            .padding(20.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Surface(
                                modifier = Modifier.size(44.dp),
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        painter = painterResource(state.shortcut.iconRes),
                                        contentDescription = null,
                                        modifier = Modifier.size(24.dp),
                                    )
                                }
                            }
                            Spacer(Modifier.width(12.dp))
                            Text(
                                text = stringResource(
                                    R.string.shortcut_set_title,
                                    stringResource(state.shortcut.labelRes),
                                ),
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }

                        Spacer(Modifier.height(16.dp))

                        val currentContainer = if (useCurrentSelected) {
                            MaterialTheme.colorScheme.tertiaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        }
                        val currentContent = if (useCurrentSelected) {
                            MaterialTheme.colorScheme.onTertiaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        }
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .selectable(
                                    selected = useCurrentSelected,
                                    enabled = hasCurrentLocation,
                                    role = Role.RadioButton,
                                    onClick = onUseCurrentLocation,
                                ),
                            shape = RoundedCornerShape(16.dp),
                            color = currentContainer,
                            contentColor = currentContent,
                            border = if (useCurrentSelected) {
                                BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
                            } else {
                                null
                            },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(
                                    selected = useCurrentSelected,
                                    onClick = null,
                                    enabled = hasCurrentLocation,
                                )
                                Spacer(Modifier.width(8.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = stringResource(R.string.shortcut_use_current_location),
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = FontWeight.Medium,
                                    )
                                    if (userLocation != null) {
                                        Text(
                                            text = formatCoordinates(userLocation.coordinate),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = currentContent.copy(alpha = 0.8f),
                                        )
                                        val accuracy = userLocation.accuracyMeters
                                            .takeIf { it.isFinite() && it > 0f }
                                        if (accuracy != null) {
                                            Text(
                                                text = stringResource(
                                                    R.string.shortcut_accuracy,
                                                    accuracy.roundToInt(),
                                                ),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = currentContent.copy(alpha = 0.8f),
                                            )
                                        }
                                    } else {
                                        Text(
                                            text = stringResource(R.string.shortcut_current_location_unavailable),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }

                        Spacer(Modifier.height(10.dp))

                        val searchSelected = selectedSearchPlace != null
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .clickable(onClick = onSearchClick),
                            shape = RoundedCornerShape(16.dp),
                            color = if (searchSelected) {
                                MaterialTheme.colorScheme.tertiaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHigh
                            },
                            contentColor = if (searchSelected) {
                                MaterialTheme.colorScheme.onTertiaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                            border = if (searchSelected) {
                                BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
                            } else {
                                BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                            },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Search,
                                    contentDescription = null,
                                    modifier = Modifier.size(20.dp),
                                    tint = if (searchSelected) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    if (selectedSearchPlace != null) {
                                        Text(
                                            text = selectedSearchPlace.name,
                                            style = MaterialTheme.typography.bodyLarge,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        if (selectedSearchPlace.subtitle.isNotBlank()) {
                                            Text(
                                                text = selectedSearchPlace.subtitle,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    } else {
                                        Text(
                                            text = stringResource(R.string.shortcut_search_address),
                                            style = MaterialTheme.typography.bodyLarge,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }

                        if (existingSelection != null) {
                            Spacer(Modifier.height(10.dp))
                            Text(
                                text = stringResource(R.string.shortcut_selected_location),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Spacer(Modifier.height(4.dp))
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                contentColor = MaterialTheme.colorScheme.onSurface,
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(
                                        painter = painterResource(state.shortcut.iconRes),
                                        contentDescription = null,
                                        modifier = Modifier.size(20.dp),
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            text = existingSelection.name,
                                            style = MaterialTheme.typography.bodyLarge,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        if (existingSelection.subtitle.isNotBlank()) {
                                            Text(
                                                text = existingSelection.subtitle,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        Spacer(Modifier.height(18.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (state.canRemove) {
                                TextButton(onClick = onRemoveClick) {
                                    Text(
                                        text = stringResource(R.string.shortcut_remove),
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                }
                            }
                            Spacer(Modifier.weight(1f))
                            TextButton(onClick = onCancelClick) {
                                Text(text = stringResource(R.string.where_to_cancel))
                            }
                            Spacer(Modifier.width(8.dp))
                            Button(onClick = onSaveClick, enabled = canSave) {
                                Text(text = stringResource(R.string.shortcut_save))
                            }
                        }
                    }
                }
            }
        }
    }
}
