package com.tml.pockethoster.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.tml.pockethoster.R
import com.tml.pockethoster.ui.components.EmptyState
import com.tml.pockethoster.ui.components.GridBackground
import com.tml.pockethoster.ui.components.ScreenHeader

@Composable
fun FilesScreen(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        GridBackground(modifier = Modifier.matchParentSize())
        Column(
            modifier = Modifier
                .widthIn(max = 680.dp)
                .fillMaxSize()
                .padding(horizontal = 20.dp, vertical = 12.dp),
        ) {
            ScreenHeader(
                title = stringResource(R.string.files_title),
                subtitle = stringResource(R.string.files_subtitle),
            )
            Spacer(modifier = Modifier.height(8.dp))
            EmptyState(
                icon = Icons.Outlined.Folder,
                title = stringResource(R.string.files_empty_title),
                description = stringResource(R.string.files_empty_description),
                modifier = Modifier.weight(1f),
            )
        }
    }
}
