package org.example.project.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import org.example.project.scheduler.domain.AudioDomain
import org.example.project.scheduler.domain.AudioElement
import org.example.project.scheduler.domain.BedtimeDevices
import org.example.project.scheduler.domain.PlaylistElement
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.platform.AudioPlayer
import org.example.project.scheduler.platform.AudioRemedy
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerState

private typealias Run = (SearchDomain.AddedCommand) -> Unit

private fun idsOf(added: List<SearchDomain.Result>, kind: SearchDomain.Kind): Set<String> =
    added.filter { it.kind == kind }.mapNotNullTo(HashSet()) { (it as? SearchDomain.ItemResult)?.id }

private fun audiosOf(state: SchedulerState, added: List<SearchDomain.Result>): List<AudioElement> =
    idsOf(added, SearchDomain.Kind.Audio).let { ids -> state.audios.filter { it.id in ids } }

private fun playlistsOf(state: SchedulerState, added: List<SearchDomain.Result>): List<PlaylistElement> =
    idsOf(added, SearchDomain.Kind.Playlist).let { ids -> state.playlists.filter { it.id in ids } }

private fun titleOf(audio: AudioElement): String = audio.title.ifBlank { "Audio" }

/** Written on the state the write reaches ([SearchDomain.AddedCommand.OnState]), not on the one drawn. */
private fun Run.audio(id: String, editKey: String? = null, change: (AudioElement) -> AudioElement) =
    this(SearchDomain.AddedCommand.OnState { st ->
        listOf(SchedulerIntent.SetAudios(st.audios.map { if (it.id == id) change(it) else it }, editKey))
    })

private fun Run.playlist(id: String, change: (PlaylistElement) -> PlaylistElement) =
    this(SearchDomain.AddedCommand.OnState { st ->
        listOf(SchedulerIntent.SetPlaylists(st.playlists.map { if (it.id == id) change(it) else it }))
    })

private fun Run.named(videoId: String, title: String) = this(SearchDomain.AddedCommand.Raw(SchedulerIntent.NameSavedAudio(videoId, title)))

@Composable
private fun AudioHeading(title: String, several: Boolean) {
    if (several) Text(title, style = MaterialTheme.typography.labelMedium)
}

/** What this device lacks to save and play, and the button that gets it. */
@Composable
private fun MissingHere() {
    val remedy by AudioPlayer.current.remedy.collectAsState()
    remedy?.let { RemedyButton(it) }
}

@Composable
private fun RemedyButton(remedy: AudioRemedy) {
    val player = AudioPlayer.current
    val fix by player.fix.collectAsState()
    val mine = fix?.takeIf { it.label == remedy.label }
    NoteText(remedy.note)
    FrameButton(remedy.label + if (mine?.running == true) "…" else "", enabled = fix?.running != true) { player.fix(remedy) }
    mine?.said?.let { NoteText(it, color = MaterialTheme.colorScheme.onSurface) }
}

/** An audio's link, and the button that saves its sound on this device. */
@Composable
internal fun AudioSourceEditor(state: SchedulerState, added: List<SearchDomain.Result>, run: Run) {
    val player = AudioPlayer.current
    val saving by player.saving.collectAsState()
    val errors by player.errors.collectAsState()
    val savedNow by player.saved.collectAsState()
    val audios = audiosOf(state, added)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (audio in audios) key(audio.id) {
            val videoId = AudioDomain.videoIdOf(audio.url)
            val saved = videoId in savedNow
            AudioHeading(titleOf(audio), audios.size > 1)
            OutlinedTextField(
                value = audio.url,
                onValueChange = { text -> run.audio(audio.id, "audio/${audio.id}/url") { it.copy(url = text.trim()) } },
                singleLine = true,
                label = { Text("YouTube link") },
                isError = audio.url.isNotBlank() && videoId == null,
                modifier = Modifier.fillMaxWidth().leaveFocusOnOutsidePress(),
            )
            val busy = videoId != null && videoId in saving
            FrameButton(
                if (busy) "Saving…" else if (saved) "Save again" else "Save on this device",
                enabled = videoId != null && !busy && player.unavailable == null,
            ) { player.save(listOf(videoId!!), run::named) }
            when {
                player.unavailable != null -> NoteText(player.unavailable!!)
                audio.url.isNotBlank() && videoId == null -> NoteText("Not the link of a YouTube video.", color = MaterialTheme.colorScheme.error)
                videoId != null && errors[videoId] != null -> NoteText(errors.getValue(videoId), color = MaterialTheme.colorScheme.error)
                saved -> NoteText("Saved on this device.")
                videoId != null && !busy -> NoteText("Not on this device yet: playing it saves it first.")
            }
        }
        MissingHere()
    }
}

/** Where an audio starts and ends: what is before and after is not played. The file is left whole. */
@Composable
internal fun AudioCutEditor(state: SchedulerState, added: List<SearchDomain.Result>, run: Run) {
    val audios = audiosOf(state, added)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (audio in audios) key(audio.id) {
            AudioHeading(titleOf(audio), audios.size > 1)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                PositionField("Starts at", AudioDomain.formatPosition(audio.startMillis), Modifier.weight(1f)) { text ->
                    val at = if (text.isBlank()) 0L else AudioDomain.parsePosition(text)
                    val valid = at != null && (audio.endMillis == null || at < audio.endMillis)
                    if (valid) run.audio(audio.id, "audio/${audio.id}/start") { it.copy(startMillis = at!!) }
                    valid
                }
                PositionField("Ends at", audio.endMillis?.let(AudioDomain::formatPosition).orEmpty(), Modifier.weight(1f)) { text ->
                    val at = if (text.isBlank()) null else AudioDomain.parsePosition(text)
                    val valid = text.isBlank() || at != null && at > audio.startMillis
                    if (valid) run.audio(audio.id, "audio/${audio.id}/end") { it.copy(endMillis = at) }
                    valid
                }
            }
            NoteText("Minutes and seconds, as 1:23. Empty: from its start, to its end.")
        }
    }
}

/** A position typed: written when [write] takes it, red while it does not. */
@Composable
private fun PositionField(label: String, value: String, modifier: Modifier, write: (String) -> Boolean) {
    var draft by remember { mutableStateOf<String?>(null) }
    var refused by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = draft ?: value,
        onValueChange = { text ->
            draft = text
            refused = !write(text)
        },
        singleLine = true,
        label = { Text(label) },
        isError = refused,
        modifier = modifier.leaveFocusOnOutsidePress().onFocusChanged {
            if (!it.isFocused) {
                draft = null
                refused = false
            }
        },
    )
}

/** Hears one audio, cut as it is, on whatever this device plays on: a playlist is what waits for the earbuds. */
@Composable
internal fun AudioListenButtons(state: SchedulerState, added: List<SearchDomain.Result>, run: Run) {
    val audios = audiosOf(state, added)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (audio in audios) key(audio.id) {
            AudioHeading(titleOf(audio), audios.size > 1)
            PlayerButtons(audio.id, state, several = false) { AudioPlayer.current.listen(audio, run::named) }
            val videoId = AudioDomain.videoIdOf(audio.url)
            // A browser, an iPhone: it is heard where YouTube plays it.
            if (AudioPlayer.current.unavailable != null && videoId != null) {
                val links = LocalUriHandler.current
                FrameButton("Open on YouTube") { runCatching { links.openUri(AudioDomain.watchUrl(videoId, audio.startMillis)) } }
            }
        }
    }
}

/** The playlists the added audios are in, each a switch over them all. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AudioPlaylistsEditor(state: SchedulerState, added: List<SearchDomain.Result>, run: Run) {
    val ids = audiosOf(state, added).map { it.id }
    if (state.playlists.isEmpty()) NoteText("No playlist yet.")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (playlist in state.playlists) {
            ToggleChip(playlist.title.ifBlank { "Playlist" }, ids.isNotEmpty() && playlist.audioIds.containsAll(ids)) { on ->
                run.playlist(playlist.id) { p -> p.copy(audioIds = if (on) (p.audioIds + ids).distinct() else p.audioIds - ids.toSet()) }
            }
        }
        FrameButton("+ New playlist", enabled = ids.isNotEmpty()) {
            run(SearchDomain.AddedCommand.OnState { st ->
                listOf(SchedulerIntent.SetPlaylists(st.playlists + PlaylistElement(AudioDomain.mintPlaylistId(st.playlists.map { it.id }), audioIds = ids)))
            })
        }
    }
}

/** A playlist's Play: the only thing that starts it. Under it, what of it this device has. */
@Composable
internal fun PlaylistPlayer(state: SchedulerState, added: List<SearchDomain.Result>, run: Run) {
    val player = AudioPlayer.current
    val saved by player.saved.collectAsState()
    val saving by player.saving.collectAsState()
    val errors by player.errors.collectAsState()
    val playlists = playlistsOf(state, added)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (playlist in playlists) key(playlist.id) {
            AudioHeading(playlist.title.ifBlank { "Playlist" }, playlists.size > 1)
            PlayerButtons(playlist.id, state, several = true) { player.play(playlist, state.audios, run::named) }
            val videos = playlist.audioIds.mapNotNull { id -> state.audios.firstOrNull { it.id == id }?.let { AudioDomain.videoIdOf(it.url) } }.distinct()
            val missing = videos.filter { it !in saved }
            if (missing.isNotEmpty() && player.unavailable == null) {
                NoteText("On this device: ${videos.size - missing.size} of ${videos.size}. The others are saved as they are played.")
                val waiting = missing.count { it in saving }
                FrameButton(if (waiting > 0) "Saving $waiting…" else "Save all on this device", enabled = waiting < missing.size) {
                    player.save(missing, run::named)
                }
                missing.firstNotNullOfOrNull(errors::get)?.let { NoteText(it, color = MaterialTheme.colorScheme.error) }
            }
        }
        MissingHere()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlayerButtons(owner: String, state: SchedulerState, several: Boolean, onPlay: () -> Unit) {
    val player = AudioPlayer.current
    val now by player.now.collectAsState()
    val status = if (now.owner == owner) now.status else AudioPlayer.Status.Stopped
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        when (status) {
            AudioPlayer.Status.Stopped -> FrameButton("▶ Play", enabled = player.unavailable == null, onClick = onPlay)
            AudioPlayer.Status.Saving -> FrameButton("Saving…", enabled = false) {}
            AudioPlayer.Status.Playing -> FrameButton("Pause") { player.pause() }
            AudioPlayer.Status.Paused -> FrameButton("▶ Resume") { player.resume() }
        }
        if (status != AudioPlayer.Status.Stopped) {
            if (several) FrameButton("Next") { player.skip() }
            FrameButton("Stop") { player.stop() }
        }
    }
    val playing = now.audioId?.takeIf { now.owner == owner && several }?.let { id -> state.audios.firstOrNull { it.id == id } }
    if (playing != null) NoteText(titleOf(playing), color = MaterialTheme.colorScheme.onSurface)
    (player.unavailable ?: now.message.takeIf { now.owner == owner })?.let { NoteText(it) }
}

/** A playlist's audios, in their order, each with what moves it up and takes it out; and the audios it can be given. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PlaylistAudiosEditor(state: SchedulerState, added: List<SearchDomain.Result>, run: Run) {
    val playlists = playlistsOf(state, added)
    val byId = remember(state.audios) { state.audios.associateBy { it.id } }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (playlist in playlists) key(playlist.id) {
            AudioHeading(playlist.title.ifBlank { "Playlist" }, playlists.size > 1)
            val held = playlist.audioIds.mapNotNull(byId::get)
            if (held.isEmpty()) NoteText("No audio in it.")
            held.forEachIndexed { at, audio ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(titleOf(audio), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    FrameButton("↑", enabled = at > 0) {
                        run.playlist(playlist.id) { p ->
                            val from = p.audioIds.indexOf(audio.id)
                            val to = p.audioIds.indexOf(held[at - 1].id)
                            if (from < 0 || to < 0) p
                            else p.copy(audioIds = p.audioIds.toMutableList().apply { removeAt(from); add(to, audio.id) })
                        }
                    }
                    CrossButton { run.playlist(playlist.id) { p -> p.copy(audioIds = p.audioIds - audio.id) } }
                }
            }
            val others = state.audios.filter { it.id !in playlist.audioIds }
            if (others.isNotEmpty()) {
                NoteText("Add:")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (audio in others) FrameButton("+ " + titleOf(audio)) {
                        run.playlist(playlist.id) { p -> p.copy(audioIds = (p.audioIds + audio.id).distinct()) }
                    }
                }
            } else if (state.audios.isEmpty()) {
                NoteText("Make an audio first: \"New audio\".")
            }
        }
    }
}

/** One switch over every added playlist: on where all of them have it on. */
@Composable
internal fun PlaylistSwitch(
    state: SchedulerState,
    added: List<SearchDomain.Result>,
    run: Run,
    read: (PlaylistElement) -> Boolean,
    write: (PlaylistElement, Boolean) -> PlaylistElement,
) {
    val ids = playlistsOf(state, added)
    CompactSwitch(checked = ids.isNotEmpty() && ids.all(read)) { on ->
        val targets = ids.mapTo(HashSet()) { it.id }
        run(SearchDomain.AddedCommand.OnState { st ->
            listOf(SchedulerIntent.SetPlaylists(st.playlists.map { if (it.id in targets) write(it, on) else it }))
        })
    }
}

/** Which devices say it is sleep time and close the app, two minutes before a "sleep" block of the calendar. */
@Composable
internal fun BedtimeEditor(state: SchedulerState, run: Run) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Choices(BedtimeDevices.entries, state.bedtimeDevices, { it.label }) {
            run(SearchDomain.AddedCommand.Raw(SchedulerIntent.SetBedtimeDevices(it)))
        }
        NoteText("Two minutes before a \"sleep\" block of the calendar, the app says it is sleep time, then closes.")
        NoteText(AudioPlayer.current.bedtimeNote)
        AudioPlayer.current.bedtimeTry?.let { RemedyButton(it) }
    }
}
