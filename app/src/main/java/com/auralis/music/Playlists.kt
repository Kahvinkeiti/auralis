package com.auralis.music

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.room.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

@Entity data class Playlist(@PrimaryKey(autoGenerate = true) val id: Long = 0, val name: String)
@Entity(primaryKeys = ["playlistId", "uri"]) data class Track(val playlistId: Long, val uri: String, val position: Int)

@Dao interface PlaylistDao {
    @Query("SELECT * FROM Playlist ORDER BY name") fun playlists(): Flow<List<Playlist>>
    @Query("SELECT * FROM Track WHERE playlistId = :id ORDER BY position") fun tracks(id: Long): Flow<List<Track>>
    @Upsert suspend fun save(playlist: Playlist)
    @Upsert suspend fun save(tracks: List<Track>)
    @Delete suspend fun remove(track: Track)
    @Delete suspend fun delete(playlist: Playlist)
    @Query("DELETE FROM Track WHERE playlistId = :id") suspend fun clear(id: Long)
}

@Database(entities = [Playlist::class, Track::class], version = 1, exportSchema = false)
abstract class Db : RoomDatabase() {
    abstract fun dao(): PlaylistDao
    companion object {
        @Volatile private var instance: Db? = null
        fun get(c: Context) = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(c.applicationContext, Db::class.java, "auralis.db").build()
                .also { instance = it }
        }
    }
}

@Composable
fun PlaylistsScreen(songs: List<String>, nameOf: (String) -> String, play: (List<String>, Int) -> Unit) {
    val context = LocalContext.current
    val dao = remember { Db.get(context).dao() }
    val scope = rememberCoroutineScope()
    val lists by remember { dao.playlists() }.collectAsState(emptyList())
    var openId by remember { mutableStateOf<Long?>(null) }
    var name by remember { mutableStateOf("") }
    val open = lists.find { it.id == openId }
    val tracks by remember(openId) { openId?.let { dao.tracks(it) } ?: flowOf(emptyList()) }
        .collectAsState(emptyList())

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Playlist name") }, singleLine = true)
        if (open == null) {
            Button({
                val n = name.trim()
                scope.launch { dao.save(Playlist(name = n)) }
                name = ""
            }, enabled = name.isNotBlank()) { Text("Create playlist") }
            if (lists.isEmpty()) Text("Name your first playlist and create it.")
            lists.forEach { list ->
                OutlinedButton({ openId = list.id }, Modifier.fillMaxWidth()) { Text(list.name) }
            }
        } else {
            Text(open.name, style = MaterialTheme.typography.headlineSmall)
            Row {
                TextButton({ openId = null }) { Text("Back") }
                TextButton({
                    val renamed = open.copy(name = name.trim())
                    scope.launch { dao.save(renamed) }
                    name = ""
                }, enabled = name.isNotBlank()) { Text("Rename") }
                TextButton({
                    openId = null
                    scope.launch { dao.clear(open.id); dao.delete(open) }
                }) { Text("Delete playlist") }
            }
            tracks.forEachIndexed { i, track ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(horizontal = 12.dp)) {
                        TextButton({ play(tracks.map { it.uri }, i) }) { Text(nameOf(track.uri)) }
                        Row {
                            TextButton({
                                val order = tracks.toMutableList()
                                order.add(i - 1, order.removeAt(i))
                                scope.launch { dao.save(order.mapIndexed { p, t -> t.copy(position = p) }) }
                            }, enabled = i > 0) { Text("Move up") }
                            TextButton({ scope.launch { dao.remove(track) } }) { Text("Remove") }
                        }
                    }
                }
            }
            val rest = songs.filter { s -> tracks.none { it.uri == s } }
            if (songs.isEmpty()) Text("Import music in Library first.")
            else if (rest.isNotEmpty()) Text("Add songs")
            rest.forEach { uri ->
                OutlinedButton({
                    val next = (tracks.maxOfOrNull { it.position } ?: -1) + 1
                    scope.launch { dao.save(listOf(Track(open.id, uri, next))) }
                }, Modifier.fillMaxWidth()) { Text(nameOf(uri)) }
            }
        }
    }
}
