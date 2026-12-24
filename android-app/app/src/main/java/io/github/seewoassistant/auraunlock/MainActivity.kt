package io.github.seewoassistant.auraunlock

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.seewoassistant.auraunlock.ui.UnlockApp
import io.github.seewoassistant.auraunlock.ui.UnlockViewModel
import io.github.seewoassistant.auraunlock.ui.theme.AuraUnlockTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            AuraUnlockTheme {
                val viewModel: UnlockViewModel = viewModel()
                UnlockApp(viewModel)
            }
        }
    }
}
