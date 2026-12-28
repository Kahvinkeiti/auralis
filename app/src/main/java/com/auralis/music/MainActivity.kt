package com.auralis.music

import android.content.*
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.webkit.WebView
import androidx.activity.*
import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.*
import androidx.media3.common.*
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import java.net.URL
import java.net.URLEncoder
import kotlin.concurrent.thread
import kotlinx.coroutines.delay
import org.json.JSONObject

private val Blue = lightColorScheme(
    primary = Color(0xFF168BCC), onPrimary = Color.White,
    background = Color(0xFFEAF6FF), surface = Color(0xFFEAF6FF),
    surfaceContainer = Color(0xFFD8EEFC), surfaceContainerHighest = Color(0xFFD8EEFC),
    secondaryContainer = Color(0xFFBFE2F8), onSecondaryContainer = Color(0xFF075985),
    onBackground = Color(0xFF102E46), onSurface = Color(0xFF102E46),
    onSurfaceVariant = Color(0xFF638198))

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { MaterialTheme(colorScheme = Blue) { App(this) } }
    }
}

@Composable
fun App(owner: LifecycleOwner) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("library", Context.MODE_PRIVATE) }
    var tab by remember { mutableIntStateOf(0) }
    var songs by remember { mutableStateOf(prefs.getStringSet("songs", emptySet())!!.toList()) }
    var links by remember { mutableStateOf(prefs.getStringSet("links", emptySet())!!.toList()) }
    var input by remember { mutableStateOf("") }
    var video by remember { mutableStateOf<Link.YouTube?>(null) }
    var message by remember { mutableStateOf("") }
    var player by remember { mutableStateOf<MediaController?>(null) }
    var title by remember { mutableStateOf("") }
    var playing by remember { mutableStateOf(false) }
    var position by remember { mutableFloatStateOf(0f) }

    DisposableEffect(Unit) {
        val token = SessionToken(context, ComponentName(context, PlayerService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        future.addListener({ if (!future.isCancelled) player = future.get() }, ContextCompat.getMainExecutor(context))
        onDispose { MediaController.releaseFuture(future) }
    }
    LaunchedEffect(player) {
        while (true) {
            player?.let {
                title = it.mediaMetadata.title?.toString() ?: ""
                playing = it.isPlaying
                position = if (it.duration > 0) it.currentPosition.toFloat() / it.duration else 0f
            }
            delay(500)
        }
    }

    fun nameOf(s: String) = runCatching {
        context.contentResolver.query(Uri.parse(s), arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull() ?: "Unavailable file"

    fun play(queue: List<String>, index: Int) {
        val p = player ?: return
        video = null
        p.setMediaItems(queue.map {
            MediaItem.Builder().setMediaId(it)
                .setRequestMetadata(MediaItem.RequestMetadata.Builder().setMediaUri(Uri.parse(it)).build())
                .setMediaMetadata(MediaMetadata.Builder().setTitle(nameOf(it)).build()).build()
        }, index, 0)
        p.prepare(); p.play()
    }

    fun open(text: String) {
        message = ""
        when (val link = parseLink(text)) {
            null -> message = "Paste a YouTube video, YouTube playlist or Spotify link."
            is Link.Spotify -> runCatching {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link.url)))
            }.onFailure { message = "No app can open this link." }
            is Link.YouTube -> { player?.pause(); video = link; tab = 0 }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        uris.forEach {
            runCatching { context.contentResolver.takePersistableUriPermission(it, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        }
        songs = (songs + uris.map { it.toString() }).distinct()
        prefs.edit().putStringSet("songs", songs.toSet()).apply()
    }

    Scaffold(bottomBar = {
        Column {
            val p = player
            if (p != null && title.isNotEmpty()) Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                Column(Modifier.padding(horizontal = 16.dp)) {
                    Text(title, maxLines = 1)
                    Slider(position, { if (p.duration > 0) p.seekTo((it * p.duration).toLong()) })
                    Text("${time(p.currentPosition)} / ${time(p.duration)}")
                    Row {
                        TextButton({ p.seekToPrevious() }) { Text("Previous") }
                        TextButton({ if (playing) p.pause() else { video = null; p.play() } }) {
                            Text(if (playing) "Pause" else "Play")
                        }
                        TextButton({ p.seekToNext() }) { Text("Next") }
                    }
                    Row {
                        var shuffle by remember { mutableStateOf(p.shuffleModeEnabled) }
                        var repeat by remember { mutableStateOf(p.repeatMode == Player.REPEAT_MODE_ALL) }
                        FilterChip(shuffle, { shuffle = !shuffle; p.shuffleModeEnabled = shuffle }, { Text("Shuffle") })
                        Spacer(Modifier.width(8.dp))
                        FilterChip(repeat, {
                            repeat = !repeat
                            p.repeatMode = if (repeat) Player.REPEAT_MODE_ALL else Player.REPEAT_MODE_OFF
                        }, { Text("Repeat") })
                    }
                }
            }
            NavigationBar {
                listOf("Home" to Icons.Filled.Home, "Library" to Icons.Filled.Favorite, "Playlists" to Icons.Filled.Menu, "About" to Icons.Filled.Info)
                    .forEachIndexed { i, (name, icon) ->
                        NavigationBarItem(tab == i, { tab = i; if (i != 0) video = null },
                            { Icon(icon, null) }, label = { Text(name) })
                    }
            }
        }
    }) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when (tab) {
                0 -> item {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
                        Text("Auralis", style = MaterialTheme.typography.displaySmall)
                        Text(when (hour) { in 5..11 -> "Good morning"; in 12..17 -> "Good afternoon"; else -> "Good evening" })
                        OutlinedTextField(input, { input = it }, Modifier.fillMaxWidth(),
                            label = { Text("YouTube or Spotify link") }, singleLine = true)
                        Button({ open(input) }) { Text("Open link") }
                        if (message.isNotEmpty()) Text(message)
                        video?.let { v ->
                            key(v.embed) { YouTubePlayer(v, owner) }
                            TextButton({
                                links = (links + v.url).distinct()
                                prefs.edit().putStringSet("links", links.toSet()).apply()
                            }) { Text(if (v.url in links) "Saved to library" else "Save to library") }
                        }
                    }
                }
                1 -> {
                    item { Button({ picker.launch(arrayOf("audio/*")) }) { Text("Import music") } }
                    if (songs.isEmpty()) item { Text("Import audio files from your phone to start listening.") }
                    itemsIndexed(songs) { i, s ->
                        Card(Modifier.fillMaxWidth().clickable { play(songs, i) }) { Text(nameOf(s), Modifier.padding(16.dp)) }
                    }
                    items(links) { url ->
                        Card(Modifier.fillMaxWidth().clickable { open(url) }) {
                            Row {
                                Text(url, Modifier.weight(1f).padding(16.dp))
                                TextButton({
                                    links = links - url
                                    prefs.edit().putStringSet("links", links.toSet()).apply()
                                }) { Text("Remove") }
                            }
                        }
                    }
                }
                2 -> item { PlaylistsScreen(songs, ::nameOf, ::play) }
                else -> item {
                    Text("Auralis 0.1.0\n\nNo ads or tracking SDKs of its own. Your library stays on this phone. " +
                        "YouTube plays in YouTube's embedded player, which may show ads and is covered by " +
                        "YouTube's Terms of Service and Google's Privacy Policy.")
                }
            }
        }
    }
}

private fun time(ms: Long) = (ms.coerceAtLeast(0) / 1000).let { "%d:%02d".format(it / 60, it % 60) }

@Composable
fun YouTubePlayer(video: Link.YouTube, owner: LifecycleOwner) {
    val context = LocalContext.current
    var info by remember { mutableStateOf("Loading details…") }
    val web = remember {
        WebView(context).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            // YouTube requires the app's identity as the referrer
            loadDataWithBaseURL("https://com.auralis.music",
                """<body style="margin:0"><iframe width="100%" height="100%" frameborder="0"
                referrerpolicy="strict-origin-when-cross-origin" allow="encrypted-media"
                src="${video.embed}"></iframe></body>""", "text/html", "utf-8", null)
        }
    }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_PAUSE) web.onPause()
            if (e == Lifecycle.Event.ON_RESUME) web.onResume()
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer); web.destroy() }
    }
    LaunchedEffect(Unit) {
        thread {
            info = runCatching {
                val json = JSONObject(URL("https://www.youtube.com/oembed?format=json&url=" +
                    URLEncoder.encode(video.url, "UTF-8")).readText())
                "${json.getString("title")}\n${json.getString("author_name")}"
            }.getOrDefault("Details unavailable. It may be private, deleted or restricted, or you may be offline.")
        }
    }
    AndroidView({ web }, Modifier.fillMaxWidth().height(230.dp))
    Text(info)
}
