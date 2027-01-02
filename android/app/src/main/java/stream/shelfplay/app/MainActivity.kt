package stream.shelfplay.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import stream.shelfplay.app.ui.AlbumScreen
import stream.shelfplay.app.ui.EditionsScreen
import stream.shelfplay.app.ui.LibraryScreen
import stream.shelfplay.app.ui.ScannerScreen
import stream.shelfplay.app.ui.SearchScreen
import stream.shelfplay.app.ui.ServicePicker
import stream.shelfplay.app.ui.SettingsScreen
import stream.shelfplay.app.ui.ShelfPlayTheme

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The app is always dark, so the system icons are always light, whatever the phone's theme.
        val bars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
        setContent { ShelfPlayTheme { App(vm) } }
    }
}

@Composable
private fun App(vm: AppViewModel) {
    val haptics = LocalHapticFeedback.current
    DisposableEffect(Unit) {
        vm.onSuccess = { haptics.performHapticFeedback(HapticFeedbackType.LongPress) }
        onDispose { vm.onSuccess = null }
    }
    if (!vm.settings.serviceChosen) { ServicePicker(vm); return }
    val albums by vm.shelf.albums.collectAsState()

    Box(Modifier.fillMaxSize()) {
        // The scanner stays composed underneath so the camera keeps its session; it pauses while covered.
        ScannerScreen(vm)
        BackHandler(enabled = vm.stack.isNotEmpty()) { vm.pop() }
        when (val top = vm.stack.lastOrNull()) {
            null -> {}
            is Screen.Result -> AlbumScreen(vm, top.presentation.album, fromShelf = false, onBack = vm::pop,
                alternatives = top.presentation.alternatives, note = top.presentation.note)
            is Screen.Editions -> EditionsScreen(vm, top.barcode, top.releases, onBack = vm::pop)
            Screen.Search -> SearchScreen(vm, onBack = vm::pop)
            Screen.Library -> LibraryScreen(vm, onBack = vm::pop)
            is Screen.LibraryAlbum -> albums.firstOrNull { it.libraryKey == top.key }
                ?.let { AlbumScreen(vm, it, fromShelf = true, onBack = vm::pop) }
                ?: LaunchedEffect(top) { vm.pop() }
            Screen.Settings -> SettingsScreen(vm, onBack = vm::pop)
        }
    }
}
