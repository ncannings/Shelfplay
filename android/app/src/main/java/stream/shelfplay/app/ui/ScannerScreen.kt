package stream.shelfplay.app.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.NoPhotography
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.activity.result.PickVisualMediaRequest
import stream.shelfplay.app.cover.FrameHint
import stream.shelfplay.app.AppViewModel
import stream.shelfplay.app.ScanMode
import stream.shelfplay.app.Screen
import stream.shelfplay.app.scan.BarcodeCamera

@Composable
fun ScannerScreen(vm: AppViewModel) {
    val context = LocalContext.current
    var hasCamera by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    var asked by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { hasCamera = it; asked = true }
    LaunchedEffect(Unit) { if (!hasCamera) permission.launch(Manifest.permission.CAMERA) }
    LaunchedEffect(vm.mode) {
        vm.status = if (vm.mode == ScanMode.Barcode) "Point at a barcode" else "Frame the cover"
    }

    Box(Modifier.fillMaxSize().background(Palette.background)) {
        if (hasCamera) {
            BarcodeCamera(
                active = vm.mode == ScanMode.Barcode && !vm.scannerPaused,
                onBarcode = vm::handleBarcode,
                shutter = vm.shutter,
                modifier = Modifier.fillMaxSize(),
            )
            Viewfinder(vm.mode) { vm.frameHint = it }
        } else if (asked) {
            NoCamera(onRetry = { permission.launch(Manifest.permission.CAMERA) })
        }

        Column(Modifier.fillMaxSize()) {
            TopBar(vm.status)
            Spacer(Modifier.weight(1f))
            BottomControls(vm)
        }

        vm.busyMessage?.let { BusyOverlay(it) }

        AnimatedVisibility(
            visible = vm.toast != null, enter = fadeIn(), exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 190.dp, start = 16.dp, end = 16.dp),
        ) {
            Surface(shape = CircleShape, color = Color.Black.copy(alpha = 0.75f), contentColor = Color.White) {
                Text(vm.toast ?: "", Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
            }
        }
    }
}

@Composable
private fun TopBar(status: String) {
    Row(
        Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Wordmark()
        Spacer(Modifier.weight(1f))
        Surface(shape = CircleShape, color = Color.Black.copy(alpha = 0.55f), contentColor = Color.White) {
            Text(status, Modifier.padding(horizontal = 10.dp, vertical = 6.dp).widthIn(max = 220.dp),
                style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun Viewfinder(mode: ScanMode, onFrame: (FrameHint) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val w = maxWidth - 64.dp
        val h = if (mode == ScanMode.Cover) w else w * 0.45f
        val centerY = maxHeight * 0.45f
        val fw = maxWidth; val fh = maxHeight
        SideEffect {
            onFrame(FrameHint(
                android.graphics.RectF(32.dp / fw, (centerY - h / 2) / fh, (32.dp + w) / fw, (centerY + h / 2) / fh),
                fw / fh,
            ))
        }
        Box(
            Modifier.align(Alignment.TopCenter).offset(y = centerY - h / 2).size(w, h)
                .border(BorderStroke(3.dp, Palette.amber.copy(alpha = 0.85f)), RoundedCornerShape(20.dp))
        )
        Surface(
            shape = CircleShape, color = Color.Black.copy(alpha = 0.55f), contentColor = Color.White,
            modifier = Modifier.align(Alignment.TopCenter).offset(y = centerY + h / 2 + 16.dp),
        ) {
            Text(
                if (mode == ScanMode.Barcode) "Point at the barcode" else "Fill the frame with the front cover",
                Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
}

@Composable
private fun BottomControls(vm: AppViewModel) {
    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> uri?.let(vm::identifyPhoto) }
    Column(
        Modifier.fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.8f))))
            .navigationBarsPadding()
            .padding(top = 16.dp, bottom = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        SingleChoiceSegmentedButtonRow(Modifier.width(240.dp)) {
            ScanMode.entries.forEachIndexed { i, m ->
                SegmentedButton(
                    selected = vm.mode == m, onClick = { vm.mode = m },
                    shape = SegmentedButtonDefaults.itemShape(i, ScanMode.entries.size),
                    colors = SegmentedButtonDefaults.colors(
                        activeContainerColor = Palette.amber, activeContentColor = Color.Black,
                        inactiveContainerColor = Color.Black.copy(alpha = 0.5f), inactiveContentColor = Color.White,
                    ),
                    icon = {},
                ) { Text(m.label, fontWeight = FontWeight.SemiBold) }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 32.dp), verticalAlignment = Alignment.CenterVertically) {
            RoundButton(Icons.Filled.LibraryMusic, "Shelf", 52) { vm.push(Screen.Library) }
            Spacer(Modifier.weight(1f))
            if (vm.mode == ScanMode.Cover) {
                RoundButton(Icons.Filled.PhotoLibrary, "Choose a photo", 52) {
                    pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }
                Spacer(Modifier.weight(1f))
                ShutterButton { vm.captureCover() }
                Spacer(Modifier.weight(1f))
                RoundButton(Icons.Filled.Search, "Search", 52) { vm.push(Screen.Search) }
            } else {
                RoundButton(Icons.Filled.Search, "Search", 64) { vm.push(Screen.Search) }
            }
            Spacer(Modifier.weight(1f))
            RoundButton(Icons.Filled.Settings, "Settings", 52) { vm.push(Screen.Settings) }
        }
    }
}

@Composable
private fun RoundButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, size: Int, onClick: () -> Unit) {
    FilledTonalIconButton(
        onClick = onClick, modifier = Modifier.size(size.dp),
        colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = Color.White.copy(alpha = 0.15f), contentColor = Color.White),
    ) { Icon(icon, contentDescription = label, modifier = Modifier.size((size * 0.42f).dp)) }
}

@Composable
private fun ShutterButton(onClick: () -> Unit) {
    FilledTonalIconButton(
        onClick = onClick,
        modifier = Modifier.size(72.dp).border(BorderStroke(4.dp, Color.White), CircleShape),
        colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = Palette.amber, contentColor = Color.Black),
    ) { Icon(Icons.Filled.PhotoCamera, contentDescription = "Take photo of cover", modifier = Modifier.size(30.dp)) }
}

@Composable
private fun NoCamera(onRetry: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Icon(Icons.Filled.NoPhotography, null, tint = Palette.textSecondary, modifier = Modifier.size(44.dp))
        Spacer(Modifier.height(12.dp))
        Text("Camera unavailable", style = MaterialTheme.typography.titleMedium)
        Text("Search by name or barcode number, or allow camera access to scan.",
            color = Palette.textSecondary, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(12.dp))
        OutlinedButton(onClick = onRetry) { Text("Allow camera") }
    }
}

@Composable
fun BusyOverlay(message: String) {
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)), contentAlignment = Alignment.Center) {
        Surface(shape = RoundedCornerShape(20.dp), color = Palette.surface) {
            Column(Modifier.padding(24.dp).widthIn(max = 280.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(color = Palette.amber)
                Spacer(Modifier.height(14.dp))
                Text(message, textAlign = TextAlign.Center, fontWeight = FontWeight.Medium)
            }
        }
    }
}
