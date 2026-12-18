package com.tml.pockethoster.ui.screens

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.tml.pockethoster.R
import com.tml.pockethoster.ui.components.EmptyState

@Composable
fun ServersScreen(modifier: Modifier = Modifier) {
    EmptyState(
        icon = Icons.Outlined.Dns,
        title = stringResource(R.string.servers_title),
        description = stringResource(R.string.servers_empty),
        modifier = modifier,
    )
}
