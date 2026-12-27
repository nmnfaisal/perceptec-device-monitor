package com.noman.device_monitor

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.noman.device_monitor.ui.AppAction
import com.noman.device_monitor.ui.AppUiState
import com.noman.device_monitor.ui.DetailScreen
import com.noman.device_monitor.ui.OverviewScreen

@Composable
fun App(
    uiState: AppUiState,
    onAction: (AppAction) -> Unit,
) {
    MaterialTheme {
        Surface(modifier = Modifier.fillMaxSize()) {
            when (uiState) {
                is AppUiState.Recording -> {
                    val sel = uiState.selectedDetail
                    if (sel != null) {
                        DetailScreen(sel, onAction)
                    } else {
                        OverviewScreen(uiState, onAction)
                    }
                }
                is AppUiState.Discovering -> OverviewScreen(uiState, onAction)
                is AppUiState.SessionComplete -> OverviewScreen(uiState, onAction)
            }
        }
    }
}
