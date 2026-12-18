package com.tml.pockethoster.ui.model

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.VideogameAsset
import androidx.compose.ui.graphics.vector.ImageVector
import com.tml.pockethoster.R

enum class ServerType(
    @StringRes val nameRes: Int,
    @StringRes val descriptionRes: Int,
    val icon: ImageVector,
) {
    Terraria(
        nameRes = R.string.server_type_terraria,
        descriptionRes = R.string.server_type_terraria_description,
        icon = Icons.Outlined.VideogameAsset,
    ),
    TModLoader(
        nameRes = R.string.server_type_tmodloader,
        descriptionRes = R.string.server_type_tmodloader_description,
        icon = Icons.Outlined.Extension,
    ),
}
