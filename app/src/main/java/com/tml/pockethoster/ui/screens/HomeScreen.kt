package com.tml.pockethoster.ui.screens

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Home
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.tml.pockethoster.R
import com.tml.pockethoster.ui.components.EmptyState

@Composable
fun HomeScreen(modifier: Modifier = Modifier) {
    EmptyState(
        icon = Icons.Outlined.Home,
        title = stringResource(R.string.app_name),
        description = stringResource(R.string.home_subtitle),
        modifier = modifier,
    )
}
