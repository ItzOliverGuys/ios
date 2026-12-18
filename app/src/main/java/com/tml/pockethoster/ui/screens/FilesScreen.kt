package com.tml.pockethoster.ui.screens

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.tml.pockethoster.R
import com.tml.pockethoster.ui.components.EmptyState

@Composable
fun FilesScreen(modifier: Modifier = Modifier) {
    EmptyState(
        icon = Icons.Outlined.Folder,
        title = stringResource(R.string.files_title),
        description = stringResource(R.string.files_empty),
        modifier = modifier,
    )
}
