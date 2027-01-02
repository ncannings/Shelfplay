package stream.shelfplay.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import stream.shelfplay.app.AppViewModel
import stream.shelfplay.app.data.MusicService

/** Shown once, before the scanner: ShelfPlay works with one music service per person. */
@Composable
fun ServicePicker(vm: AppViewModel) {
    Box(Modifier.fillMaxSize().background(Palette.background).safeDrawingPadding(), contentAlignment = Alignment.Center) {
        Column(
            Modifier.widthIn(max = 480.dp).verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("Where do you listen?", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Serif, color = MaterialTheme.colorScheme.onBackground)
            Text("ShelfPlay finds your records in one music service. You can change it later in Settings.", color = Palette.textSecondary)
            MusicService.entries.forEach { service ->
                OutlinedButton(onClick = { vm.chooseService(service) }, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                    Text(service.displayName, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}
