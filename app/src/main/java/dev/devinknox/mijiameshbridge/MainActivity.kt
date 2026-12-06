package dev.devinknox.mijiameshbridge

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.ViewModelProvider
import dev.devinknox.mijiameshbridge.ui.BridgeRoute
import dev.devinknox.mijiameshbridge.ui.BridgeViewModel
import dev.devinknox.mijiameshbridge.ui.theme.MijiaMeshBridgeTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )

        val viewModel = ViewModelProvider(
            this,
            BridgeViewModel.factory(applicationContext)
        )[BridgeViewModel::class.java]

        setContent {
            MijiaMeshBridgeTheme {
                BridgeRoute(viewModel = viewModel)
            }
        }
    }
}
