package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.Gs3101AppShell
import com.example.ui.RouterViewModel
import com.example.ui.theme.GS3101ManagerTheme
import com.example.update.UpdatePrompt

class MainActivity : ComponentActivity() {

    private val routerViewModel: RouterViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            GS3101ManagerTheme {
                val uiState by routerViewModel.uiState.collectAsStateWithLifecycle()
                Gs3101AppShell(
                    uiState = uiState,
                    viewModel = routerViewModel
                )
                UpdatePrompt()
            }
        }
    }

    override fun onDestroy() {
        if (isFinishing) {
            routerViewModel.logoutOnExitBestEffort()
        }
        super.onDestroy()
    }
}
