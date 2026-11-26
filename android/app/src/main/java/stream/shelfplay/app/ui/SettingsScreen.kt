package stream.shelfplay.app.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import stream.shelfplay.app.AppViewModel
import stream.shelfplay.app.BuildConfig
import stream.shelfplay.app.data.FamilySync
import stream.shelfplay.app.data.MusicService

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(vm: AppViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var joinCode by remember { mutableStateOf("") }
    var familyMessage by remember { mutableStateOf<String?>(null) }
    var versionTaps by remember { mutableIntStateOf(0) }
    val s = vm.settings

    Scaffold(
        containerColor = Palette.background,
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Palette.background),
            )
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Section("Play with")
            MusicService.entries.forEach { service ->
                Row(
                    Modifier.fillMaxWidth().selectable(s.preferredService == service, onClick = { s.preferredService = service }).padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = s.preferredService == service, onClick = { s.preferredService = service })
                    Text(service.displayName)
                }
            }
            Footer("Albums open in the app you choose. Apple Music and Spotify open the exact album; YouTube Music opens a search.")

            Divider()
            Section("Family shelf")
            if (!FamilySync.isAvailable) {
                Footer("Family sharing isn’t set up in this build.")
            } else if (s.familyCode.isEmpty()) {
                OutlinedButton(onClick = {
                    s.familyCode = FamilySync.generateCode()
                    scope.launch { familyMessage = vm.syncNow() }
                }) { Text("Create a family shelf") }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = joinCode, onValueChange = { joinCode = it.uppercase() }, singleLine = true,
                        label = { Text("Family code") },
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    TextButton(enabled = joinCode.trim().length >= 3, onClick = {
                        s.familyCode = joinCode.trim().uppercase()
                        scope.launch { familyMessage = vm.syncNow() }
                    }) { Text("Join") }
                }
            } else {
                Text("Family code", color = Palette.textSecondary, style = MaterialTheme.typography.bodySmall)
                Text(s.familyCode, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.titleLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                            .putExtra(Intent.EXTRA_TEXT, "Join my ShelfPlay family shelf with code ${s.familyCode}")
                        context.startActivity(Intent.createChooser(send, "Share code"))
                    }) { Text("Share code") }
                    OutlinedButton(onClick = { scope.launch { familyMessage = vm.syncNow() } }) { Text("Sync now") }
                }
                TextButton(onClick = { s.familyCode = "" }) { Text("Leave family", color = MaterialTheme.colorScheme.error) }
            }
            familyMessage?.let { Footer(it) }

            Divider()
            Section("About")
            Row(Modifier.fillMaxWidth().clickable {
                versionTaps++
                if (versionTaps >= 5) { versionTaps = 0; vm.show("Spotify connection is coming in a later build") }
            }.padding(vertical = 8.dp)) {
                Text("Version", Modifier.weight(1f))
                Text("${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", color = Palette.textSecondary)
            }
            TextButton(onClick = {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/ncannings/Shelfplay")))
            }) { Text("Source on GitHub") }
        }
    }
}

@Composable private fun Section(title: String) =
    Text(title, style = MaterialTheme.typography.titleSmall, color = Palette.amber, modifier = Modifier.padding(top = 8.dp))

@Composable private fun Footer(text: String) =
    Text(text, color = Palette.textSecondary, style = MaterialTheme.typography.bodySmall)

@Composable private fun Divider() = HorizontalDivider(Modifier.padding(vertical = 8.dp), color = Palette.surfaceRaised)
