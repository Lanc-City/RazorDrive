package com.razor.drive.ui.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.razor.drive.AppViewModelProvider
import com.razor.drive.R
import com.razor.drive.model.AppSettings
import com.razor.drive.model.RoadAlertCategory

/**
 * Main Settings screen: Material You category cards for Appearance, Map, Waze Alerts, DeFlock
 * Cameras, and Search & Privacy. Each card shows a live summary of the saved choices and opens a
 * dedicated sub-screen with the switches and selectors for that group.
 *
 * The list scrolls inside the top bar and system bar insets, so every card stays clear of the
 * status bar, display cutouts, and the navigation bar on every device.
 *
 * @param onNavigateUp Called when the user presses the back arrow.
 * @param onOpenCategory Called when a category card is tapped.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onNavigateUp: () -> Unit,
    onOpenCategory: (SettingsCategory) -> Unit,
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
        val contentPadding = PaddingValues(
            start = innerPadding.calculateLeftPadding(layoutDirection) + 16.dp,
            end = innerPadding.calculateRightPadding(layoutDirection) + 16.dp,
            top = innerPadding.calculateTopPadding() + 8.dp,
            bottom = innerPadding.calculateBottomPadding() + 24.dp,
        )
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .imePadding(),
            contentPadding = contentPadding,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(SettingsCategory.entries) { category ->
                SettingsCategoryCard(
                    category = category,
                    summary = categorySummary(category, settings),
                    onClick = { onOpenCategory(category) },
                )
            }
        }
    }
}

/** One Material You category card: icon badge, title, live summary, and a chevron. */
@Composable
private fun SettingsCategoryCard(
    category: SettingsCategory,
    summary: String,
    onClick: () -> Unit,
) {
    val title = stringResource(category.titleRes)
    val openDescription = stringResource(R.string.settings_open_category, title)
    Surface(
        onClick = onClick,
        shape = androidx.compose.foundation.shape.RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier
            .fillMaxWidth()
            .semantics { contentDescription = openDescription },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, top = 14.dp, end = 10.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.size(44.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        painter = painterResource(category.iconRes),
                        contentDescription = null,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = summary,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Live one-line summary of the saved choices for [category]. */
@Composable
private fun categorySummary(category: SettingsCategory, settings: AppSettings): String = when (category) {
    SettingsCategory.APPEARANCE -> stringResource(
        R.string.settings_summary_appearance,
        stringResource(settings.themeMode.labelRes),
        onOffText(settings.dynamicColor),
    )
    SettingsCategory.MAP -> stringResource(
        R.string.settings_summary_map,
        stringResource(settings.mapStyle.labelRes),
        stringResource(settings.mapViewMode.labelRes),
        onOffText(settings.autoZoom),
        onOffText(settings.buildings3D),
        onOffText(settings.speedLimitWarning),
    )
    SettingsCategory.WAZE_ALERTS -> when {
        settings.useWithoutGoogle -> stringResource(R.string.alerts_blocked_summary)
        !settings.alertsEnabled -> stringResource(R.string.settings_summary_alerts_off)
        else -> stringResource(
            R.string.settings_summary_alerts_on,
            settings.visibleAlertCategories.size,
            RoadAlertCategory.entries.size,
        )
    }
    SettingsCategory.DEFLOCK_CAMERAS -> stringResource(
        R.string.settings_summary_cameras,
        onOffText(settings.deFlockEnabled),
        onOffText(settings.alertVoiceEnabled),
        stringResource(settings.alertDistance.labelRes),
    )
    SettingsCategory.SEARCH_PRIVACY -> stringResource(searchModeSummaryRes(settings))
}

@Composable
private fun onOffText(value: Boolean): String =
    stringResource(if (value) R.string.state_on else R.string.state_off)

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
