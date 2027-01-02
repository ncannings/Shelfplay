package stream.shelfplay.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import stream.shelfplay.app.AppViewModel
import stream.shelfplay.app.data.AlbumResult
import stream.shelfplay.app.data.Catalog
import stream.shelfplay.app.data.MusicService
import stream.shelfplay.app.data.Open
import stream.shelfplay.app.data.ScanSource
import stream.shelfplay.app.data.TrackRow
import stream.shelfplay.app.data.spotifyContentURL

/** Scan result and shelf detail page. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlbumScreen(
    vm: AppViewModel, initial: AlbumResult, fromShelf: Boolean, onBack: () -> Unit,
    alternatives: List<AlbumResult> = emptyList(), note: String? = null,
) {
    var album by remember(initial.libraryKey) { mutableStateOf(initial) }
    var tracks by remember(initial.libraryKey) { mutableStateOf<List<TrackRow>>(emptyList()) }
    var working by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(album.libraryKey) {
        if (album.matchedTracks == null) album.appleMusicID?.let { tracks = Catalog.appleMusicTracks(it) }
    }

    Scaffold(
        containerColor = Palette.background,
        topBar = {
            TopAppBar(
                title = {},
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = { if (!fromShelf) TextButton(onClick = onBack) { Text("Done") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Palette.background),
            )
        },
    ) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            CoverArt(album.displayArt(album.imageLarge ?: album.image), Modifier.widthIn(max = 320.dp).fillMaxWidth().align(Alignment.CenterHorizontally))
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(album.displayName, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Serif)
                Text(album.displayArtist, style = MaterialTheme.typography.titleMedium, color = Palette.amber)
                val source = when (album.source) { ScanSource.cover -> "Cover"; ScanSource.barcode -> "Barcode"; ScanSource.search -> "Search" }
                Text(listOf(album.displayYear, source).filter { it.isNotEmpty() }.joinToString(" · "), color = Palette.textSecondary)
                album.spotifyAttributionURL?.let { SpotifyAttribution(it) }
                note?.let { Text(it, color = Palette.textSecondary, style = MaterialTheme.typography.bodySmall) }
            }

            PlayControls(vm, album)

            if (alternatives.isNotEmpty()) Alternatives(alternatives) { vm.pickAlternative(album, it, alternatives) }

            if (album.mbid != null) {
                EditionCard(album, working) {
                    scope.launch {
                        working = "Fetching your disc’s tracklist…"
                        vm.loadDiscTracklist(album)?.let { album = it }
                        working = null
                    }
                }
            }

            TrackList(album, tracks)

            if (fromShelf) {
                OutlinedButton(onClick = { confirmDelete = true }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Filled.Delete, null); Spacer(Modifier.width(8.dp)); Text("Remove from shelf")
                }
            }
            Spacer(Modifier.size(24.dp))
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Remove this release from your shelf?") },
            confirmButton = { TextButton(onClick = { confirmDelete = false; vm.delete(album); onBack() }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun PlayControls(vm: AppViewModel, album: AlbumResult) {
    val preferred = vm.settings.preferredService
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Button(
            onClick = { vm.open(album, preferred) },
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Palette.amber, contentColor = androidx.compose.ui.graphics.Color.Black),
        ) {
            val exact = Open.isExact(album, preferred)
            Icon(if (exact) Icons.Filled.PlayArrow else Icons.Filled.Search, null); Spacer(Modifier.width(8.dp))
            Text("${if (exact) "Open" else "Find"} in ${preferred.displayName}", fontWeight = FontWeight.SemiBold)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MusicService.entries.filter { it != preferred }.forEach { service ->
                OutlinedButton(onClick = { vm.open(album, service) }, modifier = Modifier.weight(1f)) {
                    Icon(Icons.AutoMirrored.Filled.OpenInNew, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp))
                    Text(service.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun Alternatives(options: List<AlbumResult>, onPick: (AlbumResult) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Not this album?", style = MaterialTheme.typography.titleSmall)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(options, key = { it.libraryKey }) { a ->
                Column(Modifier.width(104.dp).clickable { onPick(a) }) {
                    CoverArt(a.displayArt(a.image), Modifier.size(104.dp))
                    Text(a.displayName, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                    Text(a.displayArtist, style = MaterialTheme.typography.bodySmall, color = Palette.textSecondary)
                    a.spotifyAttributionURL?.let { SpotifyAttribution(it) }
                }
            }
        }
    }
}

@Composable
private fun EditionCard(album: AlbumResult, working: String?, onLoad: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        album.mismatchDescription?.let {
            Row(verticalAlignment = Alignment.Top) {
                Icon(Icons.Filled.Warning, null, tint = Palette.amber, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(it, color = Palette.amber, style = MaterialTheme.typography.bodySmall)
            }
        }
        if (album.matchedTracks == null) {
            Row(
                Modifier.fillMaxWidth().background(Palette.surface, RoundedCornerShape(12.dp))
                    .clickable(enabled = working == null, onClick = onLoad).padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.AutoMirrored.Filled.FormatListBulleted, null)
                Spacer(Modifier.width(12.dp))
                Column {
                    Text("Show your disc’s exact tracklist", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                    Text(working ?: "From MusicBrainz — for compilations and regional editions",
                        color = Palette.textSecondary, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun TrackList(album: AlbumResult, tracks: List<TrackRow>) {
    val rows = album.matchedTracks?.mapIndexed { i, t -> TrackRow(t.position ?: (i + 1), t.title, null) } ?: tracks
    if (rows.isEmpty()) return
    Column {
        Text(if (album.matchedTracks != null) "Your disc" else "Tracks", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(bottom = 8.dp))
        rows.forEachIndexed { i, t ->
            Row(Modifier.fillMaxWidth().padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${t.number}", color = Palette.textSecondary, style = MaterialTheme.typography.bodySmall, modifier = Modifier.width(28.dp))
                Column(Modifier.weight(1f)) {
                    Text(t.title, style = MaterialTheme.typography.bodyMedium)
                    album.matchedTracks?.getOrNull(i)?.spotifyURI?.let(::spotifyContentURL)?.let {
                        Text("Spotify match", style = MaterialTheme.typography.bodySmall)
                        SpotifyAttribution(it)
                    }
                }
                Text(t.duration, color = Palette.textSecondary, style = MaterialTheme.typography.bodySmall)
            }
            HorizontalDivider(color = Palette.surfaceRaised)
        }
    }
}
