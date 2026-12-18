package com.tml.pockethoster

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.tml.pockethoster.ui.screens.HomeScreen
import com.tml.pockethoster.ui.theme.TMLPocketHosterTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            TMLPocketHosterTheme {
                HomeScreen()
            }
        }
    }
}
