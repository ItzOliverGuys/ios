package com.tml.pockethoster.ui.navigation

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.ui.graphics.vector.ImageVector
import com.tml.pockethoster.R

enum class MainTab(
    @StringRes val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
) {
    Home(R.string.nav_servers, Icons.Filled.Dns, Icons.Outlined.Dns),
    Mods(R.string.nav_mods, Icons.Filled.Extension, Icons.Outlined.Extension),
    Files(R.string.nav_files, Icons.Filled.Folder, Icons.Outlined.Folder),
    Settings(R.string.nav_settings, Icons.Filled.Settings, Icons.Outlined.Settings),
}
