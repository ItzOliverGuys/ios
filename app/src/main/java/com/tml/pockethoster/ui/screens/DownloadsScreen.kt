package com.tml.pockethoster.ui.screens

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.tml.pockethoster.R
import com.tml.pockethoster.ui.components.EmptyState

@Composable
fun DownloadsScreen(modifier: Modifier = Modifier) {
    EmptyState(
        icon = Icons.Outlined.Download,
        title = stringResource(R.string.downloads_title),
        description = stringResource(R.string.downloads_empty),
        modifier = modifier,
    )
}
