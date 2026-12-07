package com.airfield.player

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Divider
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import coil.compose.AsyncImage
import com.airfield.player.audio.AirfieldControl
import com.airfield.player.playback.PlaybackService
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

private val Ink = Color(0xFF090F1C)
private val Panel = Color(0xFF141F32)
private val PanelRaised = Color(0xFF1B2A43)
private val Blue = Color(0xFF86B4FF)
private val SoftText = Color(0xFF9EACC2)
private val White = Color(0xFFF3F6FC)

class MainActivity : ComponentActivity() {
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private val controllerState = mutableStateOf<MediaController?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AirfieldControl.spacePercent = getSharedPreferences("airfield", MODE_PRIVATE)
            .getFloat("space", 0f)

        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        val future = MediaController.Builder(this, token).buildAsync()
        controllerFuture = future
        future.addListener(
            {
                runCatching { future.get() }
                    .onSuccess { controllerState.value = it }
            },
            ContextCompat.getMainExecutor(this)
        )

        setContent {
            MaterialTheme(colorScheme = darkColorScheme(
                primary = Blue,
                secondary = Color(0xFF9CC6FF),
                background = Ink,
                surface = Panel,
                onPrimary = Ink,
                onBackground = White,
                onSurface = White
            )) {
                AirfieldHome(controller = controllerState.value)
            }
        }
    }

    override fun onDestroy() {
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        super.onDestroy()
    }
}

private data class Track(
    val id: Long,
    val title: String,
    val artist: String,
    val album: String,
    val duration: Long,
    val uri: Uri,
    val artworkUri: Uri?
)

private fun requiredAudioPermission(): String =
    if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO
    else Manifest.permission.READ_EXTERNAL_STORAGE

private fun hasAudioPermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, requiredAudioPermission()) ==
        PackageManager.PERMISSION_GRANTED

private fun readTracks(context: Context): List<Track> {
    val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
    val projection = arrayOf(
        MediaStore.Audio.Media._ID,
        MediaStore.Audio.Media.TITLE,
        MediaStore.Audio.Media.ARTIST,
        MediaStore.Audio.Media.ALBUM,
        MediaStore.Audio.Media.DURATION,
        MediaStore.Audio.Media.ALBUM_ID
    )
    val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0 AND ${MediaStore.Audio.Media.DURATION} > 0"
    val result = mutableListOf<Track>()

    context.contentResolver.query(
        collection,
        projection,
        selection,
        null,
        "${MediaStore.Audio.Media.TITLE} COLLATE NOCASE ASC"
    )?.use { cursor ->
        val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
        val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
        val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
        val albumCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
        val durationCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
        val albumIdCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)

        while (cursor.moveToNext()) {
            val id = cursor.getLong(idCol)
            val albumId = cursor.getLong(albumIdCol)
            val title = cursor.getString(titleCol)?.takeIf { it.isNotBlank() } ?: "Unknown track"
            val artist = cursor.getString(artistCol)?.takeIf { it.isNotBlank() && it != "<unknown>" }
                ?: "Unknown artist"
            val album = cursor.getString(albumCol)?.takeIf { it.isNotBlank() } ?: "Unknown album"
            val duration = cursor.getLong(durationCol)
            val uri = Uri.withAppendedPath(collection, id.toString())
            val art = if (albumId > 0) {
                Uri.parse("content://media/external/audio/albumart/$albumId")
            } else null
            result += Track(id, title, artist, album, duration, uri, art)
        }
    }
    return result
}

private fun readLikes(context: Context): Set<Long> {
    val values = context.getSharedPreferences("airfield", Context.MODE_PRIVATE)
        .getStringSet("liked", emptySet()) ?: emptySet()
    return values.mapNotNull { it.toLongOrNull() }.toSet()
}

private fun saveLikes(context: Context, values: Set<Long>) {
    context.getSharedPreferences("airfield", Context.MODE_PRIVATE)
        .edit().putStringSet("liked", values.map { it.toString() }.toSet()).apply()
}

private fun readPlaylists(context: Context): Map<String, List<Long>> {
    return runCatching {
        val raw = context.getSharedPreferences("airfield", Context.MODE_PRIVATE)
            .getString("playlists", "{}") ?: "{}"
        val obj = JSONObject(raw)
        buildMap {
            val keys = obj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val array = obj.optJSONArray(key) ?: JSONArray()
                put(key, (0 until array.length()).map { array.optLong(it) })
            }
        }
    }.getOrDefault(emptyMap())
}

private fun savePlaylists(context: Context, playlists: Map<String, List<Long>>) {
    val obj = JSONObject()
    playlists.forEach { (name, ids) ->
        val array = JSONArray()
        ids.forEach { array.put(it) }
        obj.put(name, array)
    }
    context.getSharedPreferences("airfield", Context.MODE_PRIVATE)
        .edit().putString("playlists", obj.toString()).apply()
}

private fun mediaItem(track: Track): MediaItem = MediaItem.Builder()
    .setMediaId(track.id.toString())
    .setUri(track.uri)
    .setMediaMetadata(
        MediaMetadata.Builder()
            .setTitle(track.title)
            .setArtist(track.artist)
            .setAlbumTitle(track.album)
            .build()
    )
    .build()

private fun startQueue(player: MediaController?, queue: List<Track>, selected: Track) {
    if (player == null || queue.isEmpty()) return
    val startIndex = queue.indexOfFirst { it.id == selected.id }.coerceAtLeast(0)
    player.setMediaItems(queue.map(::mediaItem), startIndex, 0L)
    player.prepare()
    player.play()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AirfieldHome(controller: MediaController?) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var permission by remember { mutableStateOf(hasAudioPermission(context)) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { permission = it }

    var tracks by remember { mutableStateOf(emptyList<Track>()) }
    var liked by remember { mutableStateOf(readLikes(context)) }
    var playlists by remember { mutableStateOf(readPlaylists(context)) }
    var tab by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    var selectedPlaylist by remember { mutableStateOf<String?>(null) }
    var createPlaylist by remember { mutableStateOf(false) }
    var playlistName by remember { mutableStateOf("") }
    var addTrack by remember { mutableStateOf<Track?>(null) }
    var showPlayer by remember { mutableStateOf(false) }
    var space by remember { mutableFloatStateOf(AirfieldControl.spacePercent) }
    var isPlaying by remember { mutableStateOf(false) }
    var currentPosition by remember { mutableLongStateOf(0L) }
    var currentDuration by remember { mutableLongStateOf(0L) }
    var refresh by remember { mutableIntStateOf(0) }

    LaunchedEffect(permission) {
        if (permission) {
            tracks = withContext(Dispatchers.IO) { readTracks(context) }
        }
    }

    LaunchedEffect(controller) {
        while (true) {
            if (controller != null) {
                isPlaying = controller.isPlaying
                currentPosition = controller.currentPosition.coerceAtLeast(0L)
                val d = controller.duration
                currentDuration = if (d == C.TIME_UNSET || d < 0L) 0L else d
                refresh++
            }
            delay(350)
        }
    }

    val currentId = controller?.currentMediaItem?.mediaId?.toLongOrNull()
    val currentTrack = tracks.firstOrNull { it.id == currentId }
    val baseTracks = when {
        tab == 1 -> tracks.filter { liked.contains(it.id) }
        tab == 2 && selectedPlaylist != null ->
            tracks.filter { playlists[selectedPlaylist].orEmpty().contains(it.id) }
        else -> tracks
    }
    val visibleTracks = baseTracks.filter {
        query.isBlank() || it.title.contains(query, true) ||
            it.artist.contains(query, true) || it.album.contains(query, true)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Ink)
            .windowInsetsPadding(WindowInsets.statusBars)
            .padding(horizontal = 18.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 17.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("AIRFIELD", color = White, fontSize = 27.sp, fontWeight = FontWeight.Black, letterSpacing = 3.sp)
                Text("LOCAL MUSIC PLAYER", color = SoftText, fontSize = 10.sp, letterSpacing = 2.sp)
            }
            Surface(shape = CircleShape, color = PanelRaised, modifier = Modifier.size(44.dp)) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.LibraryMusic, contentDescription = "Airfield", tint = Blue)
                }
            }
        }

        SpacePanel(
            value = space,
            onValueChange = {
                space = it
                AirfieldControl.spacePercent = it
            },
            onValueChangeFinished = {
                context.getSharedPreferences("airfield", Context.MODE_PRIVATE)
                    .edit().putFloat("space", space).apply()
            }
        )

        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 12.dp),
            singleLine = true,
            placeholder = { Text("Search songs, artists, albums", color = SoftText) },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null, tint = SoftText) },
            shape = RoundedCornerShape(17.dp),
            colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                focusedTextColor = White,
                unfocusedTextColor = White,
                focusedBorderColor = Blue,
                unfocusedBorderColor = PanelRaised,
                cursorColor = Blue,
                focusedContainerColor = Panel,
                unfocusedContainerColor = Panel
            )
        )

        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf("SONGS", "LIKED", "PLAYLISTS").forEachIndexed { index, label ->
                val active = tab == index
                Surface(
                    color = if (active) Blue.copy(alpha = 0.16f) else Color.Transparent,
                    shape = RoundedCornerShape(30.dp),
                    modifier = Modifier.clickable {
                        tab = index
                        selectedPlaylist = null
                        query = ""
                    }
                ) {
                    Text(
                        label,
                        modifier = Modifier.padding(horizontal = 15.dp, vertical = 9.dp),
                        color = if (active) Blue else SoftText,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            Text(
                when (tab) {
                    1 -> liked.size.toString()
                    2 -> playlists.size.toString()
                    else -> tracks.size.toString()
                },
                color = SoftText,
                fontSize = 12.sp,
                modifier = Modifier.align(Alignment.CenterVertically)
            )
        }

        if (!permission) {
            Column(
                modifier = Modifier.fillMaxWidth().weight(1f),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Icon(Icons.Filled.LibraryMusic, contentDescription = null, tint = Blue, modifier = Modifier.size(54.dp))
                Text("Your music library", color = White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Text(
                    "Allow audio access so Airfield can find music stored on this device.",
                    color = SoftText,
                    fontSize = 13.sp
                )
                Button(
                    onClick = { permissionLauncher.launch(requiredAudioPermission()) },
                    colors = ButtonDefaults.buttonColors(containerColor = Blue, contentColor = Ink),
                    modifier = Modifier.padding(top = 16.dp)
                ) { Text("ALLOW MUSIC ACCESS") }
            }
        } else if (tab == 2 && selectedPlaylist == null) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Your playlists", color = White, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextButton(onClick = { playlistName = ""; createPlaylist = true }) {
                    Icon(Icons.Filled.Add, contentDescription = null, tint = Blue)
                    Text("NEW", color = Blue, fontWeight = FontWeight.Bold)
                }
            }
            if (playlists.isEmpty()) {
                EmptyState("No playlists yet", "Create a playlist, then add tracks with the + button.")
            } else {
                LazyColumn(modifier = Modifier.weight(1f), contentPadding = PaddingValues(bottom = 12.dp)) {
                    items(playlists.keys.sorted(), key = { it }) { name ->
                        Row(
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(15.dp))
                                .background(Panel).clickable { selectedPlaylist = name }
                                .padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Filled.LibraryMusic, contentDescription = null, tint = Blue)
                            Column(modifier = Modifier.weight(1f).padding(start = 13.dp)) {
                                Text(name, color = White, fontWeight = FontWeight.SemiBold)
                                Text("${playlists[name].orEmpty().size} tracks", color = SoftText, fontSize = 12.sp)
                            }
                            Icon(Icons.Filled.ArrowBack, contentDescription = "Open playlist", tint = SoftText)
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                }
            }
        } else {
            if (tab == 2 && selectedPlaylist != null) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { selectedPlaylist = null }) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "Back", tint = Blue)
                    }
                    Text(selectedPlaylist ?: "", color = White, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    TextButton(onClick = {
                        val first = visibleTracks.firstOrNull()
                        if (first != null) {
                            startQueue(controller, visibleTracks, first)
                            showPlayer = true
                        }
                    }, enabled = visibleTracks.isNotEmpty()) { Text("PLAY ALL", color = Blue) }
                }
            } else {
                Text(
                    when (tab) {
                        1 -> "Your liked tracks"
                        else -> "All music"
                    },
                    color = White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp,
                    modifier = Modifier.padding(vertical = 7.dp)
                )
            }

            if (visibleTracks.isEmpty()) {
                EmptyState(
                    when {
                        tracks.isEmpty() -> "No music found"
                        tab == 1 -> "Nothing liked yet"
                        else -> "No matches"
                    },
                    when {
                        tracks.isEmpty() -> "Audio files on this device will appear here."
                        tab == 1 -> "Tap the heart beside a song to save it here."
                        else -> "Try a different title, artist or album."
                    }
                )
            } else {
                LazyColumn(modifier = Modifier.weight(1f), contentPadding = PaddingValues(bottom = 10.dp)) {
                    items(visibleTracks, key = { it.id }) { track ->
                        TrackRow(
                            track = track,
                            liked = liked.contains(track.id),
                            onClick = {
                                startQueue(controller, visibleTracks, track)
                                showPlayer = true
                            },
                            onLike = {
                                val updated = liked.toMutableSet()
                                if (!updated.add(track.id)) updated.remove(track.id)
                                liked = updated
                                saveLikes(context, updated)
                            },
                            onAdd = { addTrack = track }
                        )
                    }
                }
            }
        }

        if (controller?.currentMediaItem != null) {
            MiniPlayer(
                title = currentTrack?.title ?: controller.mediaMetadata.title?.toString().orEmpty(),
                artist = currentTrack?.artist ?: controller.mediaMetadata.artist?.toString().orEmpty(),
                artwork = currentTrack?.artworkUri,
                isPlaying = isPlaying,
                progress = if (currentDuration > 0) (currentPosition.toFloat() / currentDuration).coerceIn(0f, 1f) else 0f,
                onOpen = { showPlayer = true },
                onPlayPause = { if (isPlaying) controller.pause() else controller.play() },
                onNext = { controller.seekToNextMediaItem() }
            )
        } else {
            Spacer(Modifier.height(12.dp))
        }
    }

    if (showPlayer && controller?.currentMediaItem != null) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showPlayer = false },
            sheetState = sheetState,
            containerColor = Panel,
            contentColor = White
        ) {
            NowPlayingSheet(
                title = currentTrack?.title ?: controller.mediaMetadata.title?.toString().orEmpty(),
                artist = currentTrack?.artist ?: controller.mediaMetadata.artist?.toString().orEmpty(),
                artwork = currentTrack?.artworkUri,
                controller = controller,
                isPlaying = isPlaying,
                position = currentPosition,
                duration = currentDuration
            )
        }
    }

    if (createPlaylist) {
        AlertDialog(
            onDismissRequest = { createPlaylist = false },
            containerColor = Panel,
            title = { Text("Create playlist", color = White) },
            text = {
                OutlinedTextField(
                    value = playlistName,
                    onValueChange = { playlistName = it },
                    singleLine = true,
                    placeholder = { Text("Playlist name") }
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val name = playlistName.trim()
                    if (name.isNotEmpty() && !playlists.containsKey(name)) {
                        playlists = playlists + (name to emptyList())
                        savePlaylists(context, playlists)
                        selectedPlaylist = name
                    }
                    createPlaylist = false
                }) { Text("CREATE", color = Blue) }
            },
            dismissButton = {
                TextButton(onClick = { createPlaylist = false }) { Text("CANCEL", color = SoftText) }
            }
        )
    }

    if (addTrack != null) {
        AlertDialog(
            onDismissRequest = { addTrack = null },
            containerColor = Panel,
            title = { Text("Add to playlist", color = White) },
            text = {
                Column {
                    if (playlists.isEmpty()) {
                        Text("Create a playlist first from the PLAYLISTS tab.", color = SoftText)
                    } else {
                        playlists.keys.sorted().forEach { name ->
                            TextButton(
                                onClick = {
                                    val track = addTrack
                                    if (track != null) {
                                        val existing = playlists[name].orEmpty()
                                        if (!existing.contains(track.id)) {
                                            playlists = playlists + (name to (existing + track.id))
                                            savePlaylists(context, playlists)
                                        }
                                    }
                                    addTrack = null
                                }
                            ) { Text(name, color = Blue) }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { addTrack = null }) { Text("CLOSE", color = SoftText) }
            }
        )
    }
    refresh.hashCode()
}

@Composable
private fun SpacePanel(
    value: Float,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp))
            .background(Brush.linearGradient(listOf(Color(0xFF1C3455), Panel)))
            .padding(horizontal = 18.dp, vertical = 15.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text("AIRFIELD 2", color = Blue, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                Text("Adaptive spatial field", color = White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text("SPACE", color = SoftText, fontSize = 9.sp, letterSpacing = 2.sp)
                Text("${value.toInt()}%", color = Blue, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            }
        }
        Slider(
            value = value.coerceIn(0f, 100f),
            onValueChange = onValueChange,
            onValueChangeFinished = onValueChangeFinished,
            valueRange = 0f..100f,
            colors = SliderDefaults.colors(
                thumbColor = Blue,
                activeTrackColor = Blue,
                inactiveTrackColor = Color(0xFF3A4D68)
            )
        )
        Text("Stereo PCM processing • one control • mono-safe sum", color = SoftText, fontSize = 10.sp)
    }
}

@Composable
private fun TrackRow(
    track: Track,
    liked: Boolean,
    onClick: () -> Unit,
    onLike: () -> Unit,
    onAdd: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(15.dp))
            .clickable(onClick = onClick).padding(vertical = 8.dp, horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Artwork(track.artworkUri, Modifier.size(50.dp))
        Column(modifier = Modifier.weight(1f).padding(start = 12.dp, end = 5.dp)) {
            Text(track.title, color = White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${track.artist}  •  ${track.album}", color = SoftText, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconButton(onClick = onAdd, modifier = Modifier.size(36.dp)) {
            Icon(Icons.Filled.Add, contentDescription = "Add to playlist", tint = SoftText)
        }
        IconButton(onClick = onLike, modifier = Modifier.size(36.dp)) {
            Icon(
                if (liked) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                contentDescription = if (liked) "Unlike" else "Like",
                tint = if (liked) Color(0xFFFF8EA3) else SoftText
            )
        }
    }
    Divider(color = Color(0xFF202D42), thickness = 0.7.dp)
}

@Composable
private fun Artwork(uri: Uri?, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.clip(RoundedCornerShape(13.dp))
            .background(Brush.linearGradient(listOf(Color(0xFF274C79), Color(0xFF15233A)))),
        contentAlignment = Alignment.Center
    ) {
        if (uri != null) {
            AsyncImage(model = uri, contentDescription = "Album artwork", modifier = Modifier.fillMaxSize())
        } else {
            Icon(Icons.Filled.MusicNote, contentDescription = null, tint = Blue, modifier = Modifier.size(25.dp))
        }
    }
}

@Composable
private fun MiniPlayer(
    title: String,
    artist: String,
    artwork: Uri?,
    isPlaying: Boolean,
    progress: Float,
    onOpen: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 7.dp)
            .clip(RoundedCornerShape(18.dp)).background(PanelRaised)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Artwork(artwork, Modifier.size(43.dp))
            Column(modifier = Modifier.weight(1f).padding(horizontal = 10.dp)) {
                Text(title.ifBlank { "Now playing" }, color = White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(artist, color = SoftText, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton(onClick = onPlayPause) {
                Icon(if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, contentDescription = "Play or pause", tint = Blue)
            }
            IconButton(onClick = onNext) {
                Icon(Icons.Filled.SkipNext, contentDescription = "Next track", tint = White)
            }
        }
        Box(Modifier.fillMaxWidth().height(2.dp).background(Color(0xFF2B3B55))) {
            Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).height(2.dp).background(Blue))
        }
    }
}

@Composable
private fun NowPlayingSheet(
    title: String,
    artist: String,
    artwork: Uri?,
    controller: MediaController,
    isPlaying: Boolean,
    position: Long,
    duration: Long
) {
    var seekFraction by remember { mutableFloatStateOf(0f) }
    var seeking by remember { mutableStateOf(false) }
    LaunchedEffect(position, duration) {
        if (!seeking) {
            seekFraction = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 25.dp).padding(bottom = 34.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("NOW PLAYING", color = Blue, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
        Spacer(Modifier.height(22.dp))
        Artwork(artwork, Modifier.fillMaxWidth().height(270.dp))
        Spacer(Modifier.height(22.dp))
        Text(title.ifBlank { "Unknown track" }, color = White, fontSize = 21.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(artist.ifBlank { "Unknown artist" }, color = SoftText, fontSize = 14.sp)
        Spacer(Modifier.height(15.dp))
        Slider(
            value = seekFraction,
            onValueChange = { seeking = true; seekFraction = it },
            onValueChangeFinished = {
                if (duration > 0) controller.seekTo((seekFraction * duration).toLong())
                seeking = false
            },
            colors = SliderDefaults.colors(thumbColor = Blue, activeTrackColor = Blue, inactiveTrackColor = Color(0xFF3A4D68))
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(formatTime(position), color = SoftText, fontSize = 11.sp)
            Text(formatTime(duration), color = SoftText, fontSize = 11.sp)
        }
        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = { controller.shuffleModeEnabled = !controller.shuffleModeEnabled }) {
                Icon(Icons.Filled.Shuffle, contentDescription = "Shuffle", tint = if (controller.shuffleModeEnabled) Blue else SoftText)
            }
            IconButton(onClick = { controller.seekToPreviousMediaItem() }, modifier = Modifier.size(54.dp)) {
                Icon(Icons.Filled.SkipPrevious, contentDescription = "Previous", tint = White, modifier = Modifier.size(34.dp))
            }
            Surface(
                shape = CircleShape,
                color = Blue,
                modifier = Modifier.size(68.dp).clickable {
                    if (isPlaying) controller.pause() else controller.play()
                }
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = "Play or pause",
                        tint = Ink,
                        modifier = Modifier.size(38.dp)
                    )
                }
            }
            IconButton(onClick = { controller.seekToNextMediaItem() }, modifier = Modifier.size(54.dp)) {
                Icon(Icons.Filled.SkipNext, contentDescription = "Next", tint = White, modifier = Modifier.size(34.dp))
            }
            IconButton(onClick = {
                controller.repeatMode = when (controller.repeatMode) {
                    Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                    Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                    else -> Player.REPEAT_MODE_OFF
                }
            }) {
                Icon(
                    Icons.Filled.Repeat,
                    contentDescription = "Repeat mode",
                    tint = if (controller.repeatMode == Player.REPEAT_MODE_OFF) SoftText else Blue
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        Text("AIRFIELD 2 • SPACE ${AirfieldControl.spacePercent.toInt()}%", color = SoftText, fontSize = 10.sp, letterSpacing = 1.sp)
    }
}

@Composable
private fun EmptyState(title: String, subtitle: String) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 50.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(Icons.Filled.MusicNote, contentDescription = null, tint = Blue, modifier = Modifier.size(38.dp))
        Text(title, color = White, fontWeight = FontWeight.Bold, fontSize = 17.sp, modifier = Modifier.padding(top = 10.dp))
        Text(subtitle, color = SoftText, fontSize = 12.sp)
    }
}

private fun formatTime(milliseconds: Long): String {
    val seconds = (milliseconds.coerceAtLeast(0L) / 1000L)
    return "%d:%02d".format(seconds / 60L, seconds % 60L)
}
