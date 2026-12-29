package com.razor.drive.ui.onboarding

import android.Manifest
import android.content.Context
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.razor.drive.AppViewModelProvider
import com.razor.drive.R
import com.razor.drive.data.location.hasLocationPermission
import com.razor.drive.model.AppSettings

/**
 * First-launch Welcome screen.
 *
 * Introduces RazorDrive, shows the privacy choices ("Use without Google" and "Live Waze reports"),
 * asks for location and notification permissions with separate buttons, and lets the user continue
 * with or without them. The switches save to DataStore
 * at once, so they stay in sync with Settings. "Get started" stores the onboarding flag and opens
 * the map.
 *
 * The whole screen is one scrollable column. The "Get started" button and the note under it follow
 * the permission cards in that column, so the Location card is never covered by the button. Bottom
 * padding gives the last item room above the navigation bar when the user scrolls to the end.
 *
 * @param onFinished Called after the onboarding flag is saved. Navigates to the map.
 */
@Composable
fun WelcomeScreen(
    onFinished: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: WelcomeViewModel = viewModel(factory = AppViewModelProvider.Factory),
) {
    val context = LocalContext.current
    val storedSettings by viewModel.settings.collectAsStateWithLifecycle()
    val settings = storedSettings ?: AppSettings()

    var locationGranted by remember { mutableStateOf(context.hasLocationPermission()) }
    var locationDenied by rememberSaveable { mutableStateOf(false) }
    var notificationsGranted by remember { mutableStateOf(context.hasNotificationPermission()) }
    var notificationsDenied by rememberSaveable { mutableStateOf(false) }
    var finishing by rememberSaveable { mutableStateOf(false) }

    val locationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { results ->
        val granted = results[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            results[Manifest.permission.ACCESS_COARSE_LOCATION] == true ||
            context.hasLocationPermission()
        locationGranted = granted
        locationDenied = !granted
    }
    val notificationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val allowed = granted || context.hasNotificationPermission()
        notificationsGranted = allowed
        notificationsDenied = !allowed
    }

    // Refresh the status when the user comes back from Android Settings.
    LifecycleResumeEffect(Unit) {
        locationGranted = context.hasLocationPermission()
        notificationsGranted = context.hasNotificationPermission()
        if (locationGranted) locationDenied = false
        if (notificationsGranted) notificationsDenied = false
        onPauseOrDispose { }
    }

    Surface(modifier = modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .verticalScroll(rememberScrollState())
                .padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            BrandHeader()
            Spacer(Modifier.height(24.dp))
            FeatureCard()
            Spacer(Modifier.height(24.dp))
            PrivacySection(
                settings = settings,
                onUseWithoutGoogleChange = viewModel::setUseWithoutGoogle,
                onLiveWazeChange = viewModel::setAlertsEnabled,
            )
            Spacer(Modifier.height(24.dp))
            PermissionsSection(
                locationGranted = locationGranted,
                locationDenied = locationDenied,
                onRequestLocation = {
                    locationLauncher.launch(
                        arrayOf(
                            Manifest.permission.ACCESS_FINE_LOCATION,
                            Manifest.permission.ACCESS_COARSE_LOCATION,
                        ),
                    )
                },
                notificationsGranted = notificationsGranted,
                notificationsDenied = notificationsDenied,
                onRequestNotifications = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                },
            )
            Spacer(Modifier.height(28.dp))
            Button(
                onClick = {
                    if (!finishing) {
                        finishing = true
                        viewModel.completeOnboarding(onFinished)
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
            ) {
                Text(
                    text = stringResource(R.string.welcome_get_started),
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            Text(
                text = stringResource(R.string.welcome_permissions_optional),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp),
            )
        }
    }
}

@Composable
private fun BrandHeader() {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary,
        modifier = Modifier.size(72.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                painter = painterResource(R.drawable.ic_navigation),
                contentDescription = null,
                modifier = Modifier.size(36.dp),
            )
        }
    }
    Spacer(Modifier.height(16.dp))
    Text(
        text = stringResource(R.string.app_name),
        style = MaterialTheme.typography.headlineLarge,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onBackground,
    )
    Spacer(Modifier.height(6.dp))
    Text(
        text = stringResource(R.string.welcome_tagline),
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
    )
}

@Composable
private fun FeatureCard() {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            FeatureRow(
                icon = { Icon(imageVector = Icons.Filled.Search, contentDescription = null) },
                title = stringResource(R.string.welcome_feature_search_title),
                description = stringResource(R.string.welcome_feature_search_body),
            )
            FeatureRow(
                icon = {
                    Icon(painter = painterResource(R.drawable.ic_navigation), contentDescription = null)
                },
                title = stringResource(R.string.welcome_feature_routes_title),
                description = stringResource(R.string.welcome_feature_routes_body),
            )
            FeatureRow(
                icon = { Icon(imageVector = Icons.Filled.Notifications, contentDescription = null) },
                title = stringResource(R.string.welcome_feature_alerts_title),
                description = stringResource(R.string.welcome_feature_alerts_body),
            )
        }
    }
}

@Composable
private fun FeatureRow(
    icon: @Composable () -> Unit,
    title: String,
    description: String,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.size(44.dp),
        ) {
            Box(contentAlignment = Alignment.Center) { icon() }
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * Privacy choices shown before the permissions. Live Waze reports show as off and disabled while
 * Use without Google is on.
 */
@Composable
private fun PrivacySection(
    settings: AppSettings,
    onUseWithoutGoogleChange: (Boolean) -> Unit,
    onLiveWazeChange: (Boolean) -> Unit,
) {
    val wazeAllowed = !settings.useWithoutGoogle
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = stringResource(R.string.welcome_privacy_title),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 4.dp, bottom = 8.dp),
        )
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column {
                WelcomeSwitchRow(
                    title = stringResource(R.string.use_without_google),
                    summary = stringResource(R.string.use_without_google_summary),
                    checked = settings.useWithoutGoogle,
                    onCheckedChange = onUseWithoutGoogleChange,
                )
                WelcomeDivider()
                WelcomeSwitchRow(
                    title = stringResource(R.string.alerts_enabled),
                    summary = stringResource(
                        if (settings.useWithoutGoogle) R.string.alerts_blocked_summary else R.string.alerts_enabled_summary,
                    ),
                    checked = settings.liveWazeReportsActive,
                    enabled = wazeAllowed,
                    onCheckedChange = onLiveWazeChange,
                )
            }
        }
    }
}

@Composable
private fun WelcomeDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(horizontal = 16.dp),
        color = MaterialTheme.colorScheme.outlineVariant,
    )
}

@Composable
private fun WelcomeSwitchRow(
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

@Composable
private fun PermissionsSection(
    locationGranted: Boolean,
    locationDenied: Boolean,
    onRequestLocation: () -> Unit,
    notificationsGranted: Boolean,
    notificationsDenied: Boolean,
    onRequestNotifications: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = stringResource(R.string.welcome_permissions_title),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 4.dp, bottom = 8.dp),
        )
        PermissionCard(
            icon = {
                Icon(painter = painterResource(R.drawable.ic_my_location), contentDescription = null)
            },
            title = stringResource(R.string.welcome_location_title),
            description = stringResource(R.string.welcome_location_body),
            granted = locationGranted,
            denied = locationDenied,
            deniedText = stringResource(R.string.welcome_location_denied),
            buttonText = stringResource(R.string.welcome_allow_location),
            onRequest = onRequestLocation,
        )
        Spacer(Modifier.height(12.dp))
        PermissionCard(
            icon = { Icon(imageVector = Icons.Filled.Notifications, contentDescription = null) },
            title = stringResource(R.string.welcome_notifications_title),
            description = stringResource(R.string.welcome_notifications_body),
            granted = notificationsGranted,
            denied = notificationsDenied,
            deniedText = stringResource(R.string.welcome_notifications_denied),
            buttonText = stringResource(R.string.welcome_allow_notifications),
            onRequest = onRequestNotifications,
        )
    }
}

@Composable
private fun PermissionCard(
    icon: @Composable () -> Unit,
    title: String,
    description: String,
    granted: Boolean,
    denied: Boolean,
    deniedText: String,
    buttonText: String,
    onRequest: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(40.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) { icon() }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(text = title, style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = description,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (granted) {
                Row(
                    modifier = Modifier.padding(top = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Filled.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.welcome_permission_allowed),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            } else {
                if (denied) {
                    Text(
                        text = deniedText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 10.dp),
                    )
                }
                FilledTonalButton(
                    onClick = onRequest,
                    modifier = Modifier.padding(top = 10.dp),
                ) {
                    Text(text = buttonText)
                }
            }
        }
    }
}

private fun Context.hasNotificationPermission(): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED
