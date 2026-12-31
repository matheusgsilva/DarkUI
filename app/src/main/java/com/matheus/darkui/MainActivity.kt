package com.matheus.darkui

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.matheus.darkui.pack.NewApps
import com.matheus.darkui.ui.DarkUiScreen
import com.matheus.darkui.ui.DarkUiViewModel
import com.matheus.darkui.ui.theme.DarkUITheme

class MainActivity : ComponentActivity() {
    private val vm: DarkUiViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            DarkUITheme {
                DarkUiScreen(vm)
            }
        }
        // Not again when Android only recreates the screen.
        if (savedInstanceState == null) handle(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent) {
        if (intent.action == NewApps.ACTION_UPDATE) vm.updatePack()
    }
}
