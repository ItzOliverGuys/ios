package com.tml.pockethoster.ui.navigation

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
import com.tml.pockethoster.ui.res.*
import org.jetbrains.compose.resources.StringResource

enum class MainTab(
    val label: StringResource,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
) {
    Home(Res.string.nav_servers, Icons.Filled.Dns, Icons.Outlined.Dns),
    Mods(Res.string.nav_mods, Icons.Filled.Extension, Icons.Outlined.Extension),
    Files(Res.string.nav_files, Icons.Filled.Folder, Icons.Outlined.Folder),
    Settings(Res.string.nav_settings, Icons.Filled.Settings, Icons.Outlined.Settings),
}
