package com.razor.drive.ui.map

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.razor.drive.R

/** Round floating button used for the controls that sit on top of the map. */
@Composable
fun MapActionButton(
    onClick: () -> Unit,
    contentDescription: String,
    icon: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    FloatingActionButton(
        onClick = onClick,
        modifier = modifier
            .size(56.dp)
            .semantics { this.contentDescription = contentDescription },
        shape = CircleShape,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        elevation = FloatingActionButtonDefaults.elevation(defaultElevation = 4.dp, pressedElevation = 2.dp),
    ) {
        icon()
    }
}

/**
 * Floating button, shown while the camera is not following the puck, that smoothly returns the
 * camera to the current location and heading.
 */
@Composable
fun RecenterButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    MapActionButton(
        onClick = onClick,
        contentDescription = stringResource(R.string.recenter_map),
        modifier = modifier,
        icon = {
            Icon(
                painter = painterResource(R.drawable.ic_my_location),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
        },
    )
}
