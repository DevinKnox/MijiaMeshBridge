package dev.devinknox.mijiameshbridge

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModelProvider
import dev.devinknox.mijiameshbridge.ui.BridgeRoute
import dev.devinknox.mijiameshbridge.ui.BridgeViewModel
import dev.devinknox.mijiameshbridge.ui.theme.MijiaMeshBridgeTheme
import dev.devinknox.mijiameshbridge.voice.ui.VoiceRoute
import dev.devinknox.mijiameshbridge.voice.ui.VoiceViewModel

private enum class AppDestination {
    Bridge,
    Voice
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )

        val bridgeViewModel = ViewModelProvider(
            this,
            BridgeViewModel.factory(applicationContext)
        )[BridgeViewModel::class.java]

        val voiceViewModel = ViewModelProvider(
            this,
            VoiceViewModel.factory(applicationContext)
        )[VoiceViewModel::class.java]

        setContent {
            MijiaMeshBridgeTheme {
                var destination by rememberSaveable { mutableStateOf(AppDestination.Bridge) }

                BackHandler(enabled = destination == AppDestination.Voice) {
                    destination = AppDestination.Bridge
                }

                when (destination) {
                    AppDestination.Bridge -> {
                        BridgeRoute(
                            viewModel = bridgeViewModel,
                            onOpenVoiceCenter = { destination = AppDestination.Voice }
                        )
                    }

                    AppDestination.Voice -> {
                        VoiceRoute(
                            viewModel = voiceViewModel,
                            onNavigateBack = { destination = AppDestination.Bridge }
                        )
                    }
                }
            }
        }
    }
}
