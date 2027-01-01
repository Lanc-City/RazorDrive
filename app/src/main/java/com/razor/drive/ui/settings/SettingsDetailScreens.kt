package com.razor.drive.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.razor.drive.AppViewModelProvider
import com.razor.drive.R
import com.razor.drive.model.AlertDistance
import com.razor.drive.model.AppSettings
import com.razor.drive.model.RoadAlertCategory

/** Appearance sub-screen: theme mode and dynamic color. */
@Composable
fun AppearanceSettingsScreen(
    onNavigateUp: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: SettingsViewModel = viewModel(factory = AppViewModelProvider.Factory),
) {
    val storedSettings by viewModel.settings.collectAsStateWithLifecycle()
    val settings = storedSettings ?: AppSettings()
    SettingsDetailScaffold(
        titleRes = R.string.section_appearance,
        onNavigateUp = onNavigateUp,
        modifier = modifier,
    ) {
        item {
            SettingsCard {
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
    }
}

/** Map sub-screen: map style, map view mode, Auto zoom, 3D buildings, and the speed limit warning switch. */
@Composable
fun MapSettingsScreen(
    onNavigateUp: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: SettingsViewModel = viewModel(factory = AppViewModelProvider.Factory),
) {
    val storedSettings by viewModel.settings.collectAsStateWithLifecycle()
    val settings = storedSettings ?: AppSettings()
    SettingsDetailScaffold(
        titleRes = R.string.section_map,
        onNavigateUp = onNavigateUp,
        modifier = modifier,
    ) {
        item {
            SettingsCard {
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
                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Text(
                        text = stringResource(R.string.map_view),
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(bottom = 10.dp),
                    )
                    MapViewModeSelector(
                        selected = settings.mapViewMode,
                        onSelect = viewModel::setMapViewMode,
                    )
                }
                SettingsDivider()
                SettingsSwitchRow(
                    title = stringResource(R.string.auto_zoom),
                    summary = stringResource(R.string.auto_zoom_summary),
                    checked = settings.autoZoom,
                    onCheckedChange = viewModel::setAutoZoom,
                )
                SettingsDivider()
                SettingsSwitchRow(
                    title = stringResource(R.string.buildings_3d),
                    summary = stringResource(R.string.buildings_3d_summary),
                    checked = settings.buildings3D,
                    onCheckedChange = viewModel::setBuildings3D,
                )
                SettingsDivider()
                SettingsSwitchRow(
                    title = stringResource(R.string.speed_limit_warning),
                    summary = stringResource(R.string.speed_limit_warning_summary),
                    checked = settings.speedLimitWarning,
                    onCheckedChange = viewModel::setSpeedLimitWarning,
                )
            }
        }
    }
}

/** Waze Alerts sub-screen: the live reports master switch and every category switch. */
@Composable
fun WazeAlertsSettingsScreen(
    onNavigateUp: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: SettingsViewModel = viewModel(factory = AppViewModelProvider.Factory),
) {
    val storedSettings by viewModel.settings.collectAsStateWithLifecycle()
    val settings = storedSettings ?: AppSettings()
    SettingsDetailScaffold(
        titleRes = R.string.section_alerts,
        onNavigateUp = onNavigateUp,
        modifier = modifier,
    ) {
        item {
            SettingsCard {
                val liveWaze = settings.liveWazeReportsActive
                SettingsSwitchRow(
                    title = stringResource(R.string.alerts_enabled),
                    summary = stringResource(
                        if (settings.useWithoutGoogle) {
                            R.string.alerts_blocked_summary
                        } else {
                            R.string.alerts_enabled_summary
                        },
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
                    title = stringResource(R.string.alert_stopped_cars),
                    summary = stringResource(R.string.alert_stopped_cars_summary),
                    checked = settings.alertStoppedCars,
                    enabled = liveWaze,
                    onCheckedChange = viewModel::setAlertStoppedCars,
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
    }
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

/** DeFlock Cameras sub-screen: camera switch, shared voice/chime alerts, and alert distance. */
@Composable
fun DeFlockCamerasSettingsScreen(
    onNavigateUp: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: SettingsViewModel = viewModel(factory = AppViewModelProvider.Factory),
) {
    val storedSettings by viewModel.settings.collectAsStateWithLifecycle()
    val settings = storedSettings ?: AppSettings()
    SettingsDetailScaffold(
        titleRes = R.string.section_cameras,
        onNavigateUp = onNavigateUp,
        modifier = modifier,
    ) {
        item {
            SettingsCard {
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
                        onSelect = { distance: AlertDistance -> viewModel.setAlertDistance(distance) },
                    )
                }
            }
        }
    }
}

/** Search & Privacy sub-screen: key-free Google-first search switches and the live mode summary. */
@Composable
fun SearchPrivacySettingsScreen(
    onNavigateUp: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: SettingsViewModel = viewModel(factory = AppViewModelProvider.Factory),
) {
    val storedSettings by viewModel.settings.collectAsStateWithLifecycle()
    val settings = storedSettings ?: AppSettings()
    SettingsDetailScaffold(
        titleRes = R.string.section_search,
        onNavigateUp = onNavigateUp,
        modifier = modifier,
    ) {
        item {
            SettingsCard {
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
