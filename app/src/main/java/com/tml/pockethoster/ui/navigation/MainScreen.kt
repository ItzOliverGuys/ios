package com.tml.pockethoster.ui.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import com.tml.pockethoster.ui.screens.DownloadsScreen
import com.tml.pockethoster.ui.screens.FilesScreen
import com.tml.pockethoster.ui.screens.HomeScreen
import com.tml.pockethoster.ui.screens.ServersScreen
import com.tml.pockethoster.ui.screens.SettingsScreen

@Composable
fun MainScreen(modifier: Modifier = Modifier) {
    var selectedTab by rememberSaveable { mutableStateOf(MainTab.Home) }
    val stateHolder = rememberSaveableStateHolder()

    BackHandler(enabled = selectedTab != MainTab.Home) {
        selectedTab = MainTab.Home
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        bottomBar = {
            NavigationBar {
                MainTab.entries.forEach { tab ->
                    val selected = tab == selectedTab
                    NavigationBarItem(
                        selected = selected,
                        onClick = { selectedTab = tab },
                        icon = {
                            Icon(
                                imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                contentDescription = null,
                            )
                        },
                        label = {
                            Text(
                                text = stringResource(tab.labelRes),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        alwaysShowLabel = true,
                    )
                }
            }
        },
    ) { innerPadding ->
        stateHolder.SaveableStateProvider(selectedTab.name) {
            val screenModifier = Modifier.padding(innerPadding)
            when (selectedTab) {
                MainTab.Home -> HomeScreen(screenModifier)
                MainTab.Servers -> ServersScreen(screenModifier)
                MainTab.Downloads -> DownloadsScreen(screenModifier)
                MainTab.Files -> FilesScreen(screenModifier)
                MainTab.Settings -> SettingsScreen(screenModifier)
            }
        }
    }
}
