package com.razor.drive.ui.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.razor.drive.AppViewModelProvider
import com.razor.drive.R
import com.razor.drive.model.AppSettings
import com.razor.drive.model.AlertDistance
import com.razor.drive.model.MapStyle
import com.razor.drive.model.RoadAlertCategory
import com.razor.drive.model.ThemeMode

/**
 * Settings screen with five Material You cards: Appearance, Map, Waze Alerts, Cameras & voice, and
 * Search & Privacy.
 *
 * Each card holds one settings group: the theme mode and dynamic color, the map style and 3D
 * buildings, the live alert master switch and category switches, the DeFlock camera switch with the
 * shared voice and chime alert switches, and the key-free search switches. The list scrolls inside
 * the top bar and the system bars, so the last card clears the navigation bar on every device.
 *
 * @param onNavigateUp Called when the user presses the back arrow.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onNavigateUp: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: SettingsViewModel = viewModel(factory = AppViewModelProvider.Factory),
) {
    val storedSettings by viewModel.settings.collectAsStateWithLifecycle()
    val settings = storedSettings ?: AppSettings()

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            TopAppBar(
                title = { Text(text = stringResource(R.string.settings_title)) },
                navigationIcon = {
                    IconButton(onClick = onNavigateUp) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.navigate_up),
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        val layoutDirection = LocalLayoutDirection.current
        // The list scrolls under the top bar and system bars, so the scroll content padding adds
        // the bar insets to the card margins and to the space under the last card.
        val contentPadding = PaddingValues(
            start = innerPadding.calculateLeftPadding(layoutDirection) + 16.dp,
            end = innerPadding.calculateRightPadding(layoutDirection) + 16.dp,
            top = innerPadding.calculateTopPadding() + 4.dp,
            bottom = innerPadding.calculateBottomPadding() + 24.dp,
        )
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .imePadding(),
            contentPadding = contentPadding,
        ) {
            item {
                SettingsSection(title = stringResource(R.string.section_appearance)) {
                    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                        Text(
                            text = stringResource(R.string.theme_mode),
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.padding(bottom = 10.dp),
                        )
                        ThemeModeSelector(
                            selected = settings.themeMode,
                            onSelect = viewModel::setThemeMode,
                        )
                    }
                    SettingsDivider()
                    SettingsSwitchRow(
                        title = stringResource(R.string.dynamic_color),
                        summary = stringResource(R.string.dynamic_color_summary),
                        checked = settings.dynamicColor,
                        onCheckedChange = viewModel::setDynamicColor,
                    )
                }
            }
            item {
                SettingsSection(title = stringResource(R.string.section_map)) {
                    Column(modifier = Modifier.padding(top = 8.dp)) {
                        Text(
                            text = stringResource(R.string.map_style),
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                        )
                        MapStyleSelector(
                            selected = settings.mapStyle,
                            onSelect = viewModel::setMapStyle,
                        )
                    }
                    SettingsDivider()
                    SettingsSwitchRow(
                        title = stringResource(R.string.buildings_3d),
                        summary = stringResource(R.string.buildings_3d_summary),
                        checked = settings.buildings3D,
                        onCheckedChange = viewModel::setBuildings3D,
                    )
                }
            }
            item {
                SettingsSection(title = stringResource(R.string.section_alerts)) {
                    val liveWaze = settings.liveWazeReportsActive
                    SettingsSwitchRow(
                        title = stringResource(R.string.alerts_enabled),
                        summary = stringResource(
                            if (settings.useWithoutGoogle) R.string.alerts_blocked_summary else R.string.alerts_enabled_summary,
                        ),
                        checked = liveWaze,
                        enabled = !settings.useWithoutGoogle,
                        onCheckedChange = viewModel::setAlertsEnabled,
                    )
                    SettingsDivider()
                    AlertCategorySwitch(
                        title = stringResource(R.string.alert_police),
                        summary = stringResource(R.string.alert_police_summary),
                        checked = settings.alertPolice,
                        enabled = liveWaze,
                        onCheckedChange = viewModel::setAlertPolice,
                    )
                    AlertCategorySwitch(
                        title = stringResource(R.string.alert_crashes),
                        summary = stringResource(R.string.alert_crashes_summary),
                        checked = settings.alertCrashes,
                        enabled = liveWaze,
                        onCheckedChange = viewModel::setAlertCrashes,
                    )
                    AlertCategorySwitch(
                        title = stringResource(R.string.alert_hazards),
                        summary = stringResource(R.string.alert_hazards_summary),
                        checked = settings.alertHazards,
                        enabled = liveWaze,
                        onCheckedChange = viewModel::setAlertHazards,
                    )
                    AlertCategorySwitch(
                        title = stringResource(R.string.alert_roadworks),
                        summary = stringResource(R.string.alert_roadworks_summary),
                        checked = settings.alertRoadworks,
                        enabled = liveWaze,
                        onCheckedChange = viewModel::setAlertRoadworks,
                    )
                    AlertCategorySwitch(
                        title = stringResource(R.string.alert_closures),
                        summary = stringResource(R.string.alert_closures_summary),
                        checked = settings.alertClosures,
                        enabled = liveWaze,
                        onCheckedChange = viewModel::setAlertClosures,
                    )
                    AlertCategorySwitch(
                        title = stringResource(R.string.alert_traffic_jams),
                        summary = stringResource(R.string.alert_traffic_jams_summary),
                        checked = settings.alertTrafficJams,
                        enabled = liveWaze,
                        onCheckedChange = viewModel::setAlertTrafficJams,
                    )
                }
            }
            item {
                SettingsSection(title = stringResource(R.string.section_cameras)) {
                    val camerasOn = settings.deFlockEnabled
                    val wazeAlertsOn = settings.visibleAlertCategories.any { it != RoadAlertCategory.TRAFFIC_JAM }
                    val proximityAlertsOn = camerasOn || wazeAlertsOn
                    SettingsSwitchRow(
                        title = stringResource(R.string.deflock_cameras),
                        summary = stringResource(R.string.deflock_cameras_summary),
                        checked = camerasOn,
                        onCheckedChange = viewModel::setDeFlockEnabled,
                    )
                    SettingsDivider()
                    SettingsSwitchRow(
                        title = stringResource(R.string.alert_voice_alerts),
                        summary = stringResource(R.string.alert_voice_alerts_summary),
                        checked = settings.alertVoiceEnabled,
                        onCheckedChange = viewModel::setAlertVoiceEnabled,
                    )
                    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                        Text(
                            text = stringResource(R.string.alert_distance),
                            style = MaterialTheme.typography.titleSmall,
                            color = if (proximityAlertsOn) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                            },
                            modifier = Modifier.padding(bottom = 10.dp),
                        )
                        AlertDistanceSelector(
                            selected = settings.alertDistance,
                            enabled = proximityAlertsOn,
                            onSelect = viewModel::setAlertDistance,
                        )
                    }
                }
            }
            item {
                SettingsSection(title = stringResource(R.string.section_search)) {
                    SettingsSwitchRow(
                        title = stringResource(R.string.use_without_google),
                        summary = stringResource(R.string.use_without_google_summary),
                        checked = settings.useWithoutGoogle,
                        onCheckedChange = viewModel::setUseWithoutGoogle,
                    )
                    SettingsDivider()
                    SettingsSwitchRow(
                        title = stringResource(R.string.search_fallback),
                        summary = stringResource(R.string.search_fallback_summary),
                        checked = settings.searchFallback,
                        onCheckedChange = viewModel::setSearchFallback,
                    )
                    Text(
                        text = stringResource(searchModeSummaryRes(settings)),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 14.dp),
                    )
                }
            }
        }
    }
}

/** One settings group: a category header above a rounded Material You card. */
@Composable
private fun SettingsSection(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        SectionHeader(title = title)
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ) {
            Column(content = content)
        }
    }
}

/**
 * Short description of the key-free search providers for the Search & Privacy card. Google runs
 * first unless "Use without Google" is on; "Search fallback" adds the Nominatim step.
 */
@StringRes
internal fun searchModeSummaryRes(settings: AppSettings): Int = when {
    settings.useWithoutGoogle && settings.searchFallback -> R.string.search_mode_photon_fallback
    settings.useWithoutGoogle -> R.string.search_mode_photon_only
    settings.searchFallback -> R.string.search_mode_google_fallback
    else -> R.string.search_mode_google_photon
}

/** One alert category switch. Disabled while the master alert switch is off. */
@Composable
private fun AlertCategorySwitch(
    title: String,
    summary: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    SettingsSwitchRow(
        title = title,
        summary = summary,
        checked = checked,
        onCheckedChange = onCheckedChange,
        enabled = enabled,
    )
}

@Composable
private fun SectionHeader(title: String, modifier: Modifier = Modifier) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier.padding(start = 8.dp, end = 8.dp, top = 20.dp, bottom = 8.dp),
    )
}

@Composable
private fun SettingsDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(horizontal = 16.dp),
        color = MaterialTheme.colorScheme.outlineVariant,
    )
}

@Composable
private fun ThemeModeSelector(
    selected: ThemeMode,
    onSelect: (ThemeMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    val options = ThemeMode.entries
    SingleChoiceSegmentedButtonRow(modifier = modifier.fillMaxWidth()) {
        options.forEachIndexed { index, mode ->
            SegmentedButton(
                selected = mode == selected,
                onClick = { onSelect(mode) },
                shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
                icon = {},
                label = {
                    Text(
                        text = stringResource(mode.labelRes),
                        maxLines = 1,
                        textAlign = TextAlign.Center,
                    )
                },
            )
        }
    }
}

@Composable
private fun AlertDistanceSelector(
    selected: AlertDistance,
    enabled: Boolean,
    onSelect: (AlertDistance) -> Unit,
    modifier: Modifier = Modifier,
) {
    val options = AlertDistance.entries
    SingleChoiceSegmentedButtonRow(modifier = modifier.fillMaxWidth()) {
        options.forEachIndexed { index, option ->
            SegmentedButton(
                selected = option == selected,
                onClick = { onSelect(option) },
                enabled = enabled,
                shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
                icon = {},
                label = {
                    Text(
                        text = stringResource(option.labelRes),
                        maxLines = 1,
                        textAlign = TextAlign.Center,
                    )
                },
            )
        }
    }
}

@Composable
private fun MapStyleSelector(
    selected: MapStyle,
    onSelect: (MapStyle) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.selectableGroup()) {
        MapStyle.entries.forEach { style ->
            ListItem(
                headlineContent = { Text(text = stringResource(style.labelRes)) },
                supportingContent = {
                    Text(
                        text = stringResource(style.descriptionRes),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
                leadingContent = {
                    RadioButton(selected = style == selected, onClick = null)
                },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                modifier = Modifier
                    .fillMaxWidth()
                    .selectable(
                        selected = style == selected,
                        onClick = { onSelect(style) },
                        role = Role.RadioButton,
                    ),
            )
        }
    }
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    summary: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    ListItem(
        headlineContent = { Text(text = title) },
        supportingContent = {
            Text(
                text = summary,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        trailingContent = {
            Switch(checked = checked, onCheckedChange = null, enabled = enabled)
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = modifier
            .fillMaxWidth()
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = onCheckedChange,
            ),
    )
}
