package dev.vibribbonee.camdump

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.core.content.ContextCompat

class MainActivity : ComponentActivity() {
    private val vm: CamViewModel by viewModels()

    private val usbEvents = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = vm.refreshReader()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        ContextCompat.registerReceiver(
            this, usbEvents,
            IntentFilter().apply {
                addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
                addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
            },
            ContextCompat.RECEIVER_EXPORTED,
        )
        if (savedInstanceState == null && vm.introStyle != IntroStyle.OFF) vm.playIntro()
        setContent {
            val dark = isSystemInDarkTheme()
            val green = Color(0xFF306230)
            val gb = vm.gbTheme
            CompositionLocalProvider(LocalGbLook provides gb, LocalClick provides { vm.sfx(Sfx.CLICK) }) {
                MaterialTheme(
                    colorScheme = when {
                        gb -> gameBoyScheme(vm.palette)
                        dark -> darkColorScheme(primary = Color(0xFF9BBC0F), onPrimary = Color(0xFF0F380F))
                        else -> lightColorScheme(primary = green, secondary = Color(0xFF8BAC0F))
                    },
                    typography = if (gb) pixelTypography() else Typography(),
                    shapes = if (gb) SquareShapes else Shapes(),
                ) {
                    CamScreen(vm)
                    vm.introStartedAt?.let { IntroScreen(vm.introStyle, vm.introText, vm.introSub, it, sfx = { s -> vm.sfx(s) }) { vm.introStartedAt = null } }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        vm.refreshReader()
        Updater.get(this).opened()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        vm.refreshReader()
    }

    override fun onDestroy() {
        unregisterReceiver(usbEvents)
        super.onDestroy()
    }
}

/** The app in the four colors of a palette: lightest as background, darkest for text and buttons. */
private fun gameBoyScheme(p: Palette): androidx.compose.material3.ColorScheme {
    val c0 = Color(p.argb(0)); val c1 = Color(p.argb(1)); val c2 = Color(p.argb(2)); val c3 = Color(p.argb(3))
    return lightColorScheme(
        primary = c3, onPrimary = c0, primaryContainer = c1, onPrimaryContainer = c3,
        secondary = c2, onSecondary = c0, secondaryContainer = c1, onSecondaryContainer = c3,
        tertiary = c2, onTertiary = c0,
        background = c0, onBackground = c3, surface = c0, onSurface = c3,
        surfaceVariant = c1, onSurfaceVariant = c3, outline = c2, outlineVariant = c1,
        surfaceContainerLowest = c0, surfaceContainerLow = c0, surfaceContainer = c0,
        surfaceContainerHigh = c1, surfaceContainerHighest = c1,
        inverseSurface = c3, inverseOnSurface = c0, inversePrimary = c1,
        error = c3, onError = c0,
    )
}
