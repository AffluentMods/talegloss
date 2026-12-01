package com.talegloss.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import com.talegloss.app.ui.TaleGlossRoot
import com.talegloss.app.ui.theme.TaleGlossTheme
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            TaleGlossTheme {
                // Surface supplies the theme's background and content colour to every screen.
                Surface(color = MaterialTheme.colorScheme.background) {
                    TaleGlossRoot()
                }
            }
        }
    }
}
