package stream.shelfplay.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import stream.shelfplay.app.AppViewModel
import stream.shelfplay.app.Screen
import stream.shelfplay.app.data.AlbumResult
import stream.shelfplay.app.data.MBRelease

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlainScaffold(title: String, onBack: () -> Unit, actions: @Composable () -> Unit = {}, content: @Composable (PaddingValues) -> Unit) {
    Scaffold(
        containerColor = Palette.background,
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = { actions() },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Palette.background),
            )
        },
        content = content,
    )
}

@Composable
private fun EmptyState(title: String, body: String) {
    Column(Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(Icons.Filled.Album, null, tint = Palette.textSecondary, modifier = Modifier.size(44.dp))
        Spacer(Modifier.size(12.dp))
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(body, color = Palette.textSecondary, textAlign = TextAlign.Center)
    }
}

@Composable
private fun AlbumRow(album: AlbumResult, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        CoverArt(album.displayArt(album.image), Modifier.size(52.dp), 4.dp)
        Spacer(Modifier.width(12.dp))
        Column {
            Text(album.displayName, fontWeight = FontWeight.SemiBold)
            Text(listOf(album.displayArtist, album.displayYear).filter { it.isNotEmpty() }.joinToString(" · "),
                color = Palette.textSecondary, style = MaterialTheme.typography.bodySmall)
            album.spotifyAttributionURL?.let { SpotifyAttribution(it) }
        }
    }
}

@Composable
fun SearchScreen(vm: AppViewModel, onBack: () -> Unit) {
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<AlbumResult>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var searched by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }

    fun run() {
        if (query.isBlank()) return
        scope.launch {
            searching = true
            results = vm.searchCandidates(query)
            searching = false; searched = true
        }
    }

    PlainScaffold("Search", onBack) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            OutlinedTextField(
                value = query, onValueChange = { query = it },
                placeholder = { Text("Artist, album or barcode") },
                leadingIcon = { Icon(Icons.Filled.Search, null) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { run() }),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).focusRequester(focus),
            )
            Box(Modifier.fillMaxSize()) {
                when {
                    searching -> CircularProgressIndicator(Modifier.align(Alignment.TopCenter).padding(24.dp), color = Palette.amber)
                    results.isEmpty() -> EmptyState(
                        if (searched) "Nothing found" else "Find a record",
                        "Search by artist and album, or type the barcode number.",
                    )
                    else -> LazyColumn(contentPadding = PaddingValues(vertical = 8.dp)) {
                        items(results, key = { it.libraryKey }) { AlbumRow(it) { vm.choose(it) } }
                    }
                }
            }
        }
    }
}

@Composable
fun EditionsScreen(vm: AppViewModel, barcode: String, releases: List<MBRelease>, onBack: () -> Unit) {
    PlainScaffold("Which edition?", onBack) { pad ->
        LazyColumn(Modifier.padding(pad)) {
            items(releases, key = { it.mbid }) { rel ->
                Column(Modifier.fillMaxWidth().clickable { vm.pickRelease(rel, barcode) }.padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Text(rel.title, style = MaterialTheme.typography.titleMedium)
                    Text(rel.artist, color = Palette.amber)
                    Text(
                        listOf(rel.year, rel.format, if (rel.trackCount > 0) "${rel.trackCount} tracks" else "", rel.country, rel.label)
                            .filter { it.isNotEmpty() }.joinToString(" · "),
                        color = Palette.textSecondary, style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
    }
}

private enum class ShelfSort(val label: String) { Recent("Recent"), Artist("Artist"), Title("Title") }

@Composable
fun LibraryScreen(vm: AppViewModel, onBack: () -> Unit) {
    val albums by vm.shelf.albums.collectAsState()
    var search by remember { mutableStateOf("") }
    var sort by remember { mutableStateOf(ShelfSort.Recent) }
    var sortMenu by remember { mutableStateOf(false) }
    var syncing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    val q = search.lowercase()
    val filtered = albums.filter { q.isEmpty() || it.name.lowercase().contains(q) || it.artist.lowercase().contains(q) }.let { list ->
        when (sort) {
            ShelfSort.Recent -> list
            ShelfSort.Artist -> list.sortedWith(compareBy({ it.artist.lowercase() }, { it.year }))
            ShelfSort.Title -> list.sortedBy { it.name.lowercase() }
        }
    }

    PlainScaffold("Shelf · ${albums.size}", onBack, actions = {
        if (vm.settings.familyCode.isNotEmpty()) {
            IconButton(enabled = !syncing, onClick = {
                scope.launch { syncing = true; vm.show(vm.syncNow()); syncing = false }
            }) {
                if (syncing) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) else Icon(Icons.Filled.Sync, "Sync family shelf")
            }
        }
        Box {
            IconButton(onClick = { sortMenu = true }) { Icon(Icons.AutoMirrored.Filled.Sort, "Sort") }
            DropdownMenu(sortMenu, onDismissRequest = { sortMenu = false }) {
                ShelfSort.entries.forEach { s -> DropdownMenuItem(text = { Text(s.label) }, onClick = { sort = s; sortMenu = false }) }
            }
        }
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            if (albums.isEmpty()) {
                EmptyState("Your shelf is empty", "Scan a barcode or search to add records.")
                return@Column
            }
            OutlinedTextField(
                value = search, onValueChange = { search = it }, singleLine = true,
                placeholder = { Text("Search your shelf") }, leadingIcon = { Icon(Icons.Filled.Search, null) },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            )
            LazyVerticalGrid(
                columns = GridCells.Adaptive(150.dp),
                contentPadding = PaddingValues(16.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                items(filtered, key = { it.libraryKey }) { a ->
                    Column(Modifier.clickable { vm.push(Screen.LibraryAlbum(a.libraryKey)) }, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        CoverArt(a.displayArt(a.image), cornerRadius = 4.dp)
                        Text(a.displayName, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                        Text(a.displayArtist, color = Palette.textSecondary, style = MaterialTheme.typography.bodySmall)
                         a.spotifyAttributionURL?.let { SpotifyAttribution(it) }
                    }
                }
            }
        }
    }
}
