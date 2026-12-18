package com.tml.pockethoster.ui.navigation

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Person
import androidx.compose.ui.graphics.vector.ImageVector
import com.tml.pockethoster.R

enum class MainTab(
    @StringRes val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
) {
    Home(R.string.nav_home, Icons.Filled.Home, Icons.Outlined.Home),
    Console(R.string.nav_console, Icons.Filled.Dns, Icons.Outlined.Dns),
    Files(R.string.nav_files, Icons.Filled.Folder, Icons.Outlined.Folder),
    Settings(R.string.nav_profile, Icons.Filled.Person, Icons.Outlined.Person),
}
