package org.example.project

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.example.project.scheduler.domain.AudioDomain
import org.example.project.scheduler.domain.AudioElement
import org.example.project.scheduler.domain.PlaylistElement
import org.example.project.scheduler.domain.SearchDomain
import org.example.project.scheduler.domain.SearchDomain.AddedAction
import org.example.project.scheduler.domain.SearchDomain.AddedCommand
import org.example.project.scheduler.domain.SearchDomain.Kind
import org.example.project.scheduler.domain.YtDlp
import org.example.project.scheduler.persistence.SchedulerStateCodec
import org.example.project.scheduler.platform.AudioPlatform
import org.example.project.scheduler.platform.AudioPlayer
import org.example.project.scheduler.platform.AudioPlayer.Status
import org.example.project.scheduler.platform.AudioRemedy
import org.example.project.scheduler.platform.PlaybackEvents
import org.example.project.scheduler.platform.Track
import org.example.project.scheduler.platform.TrackEnd
import org.example.project.scheduler.state.SchedulerIntent
import org.example.project.scheduler.state.SchedulerReducer
import org.example.project.scheduler.state.SchedulerState
import org.example.project.scheduler.sync.SnapshotMerge

/**
 * User 2027-01-01: *"save audios from Youtube, remove the start and ending, and add to a playlist that plays only if the
 * earbuds are on my ears and I hit the play button in the action section of an element. The playlist is random by default."*
 */
class AudioPlaylistTest {
    private fun r(s: SchedulerState, i: SchedulerIntent) = SchedulerReducer.reduce(s, i)

    private fun link(n: Int) = "https://youtu.be/video00000$n"

    private val audios = (1..4).map { AudioElement("audio-$it", "Song $it", link(it), startMillis = it * 1_000L, endMillis = it * 1_000L + 60_000L) }
    private val playlist = PlaylistElement("playlist-1", "Night", audios.map { it.id })

    /** A device whose tracks end when the test says so, and whose saves do too where it is [slow]. */
    private class Device(
        var connected: Boolean = true,
        val files: MutableSet<String> = HashSet(),
        var refuses: Set<String> = emptySet(),
        val slow: Boolean = false,
    ) : AudioPlatform {
        val played = ArrayList<String>()
        val parts = ArrayList<Pair<Long, Long?>>()
        val saves = ArrayList<String>()
        var sounding = false
        var onEarbuds = false
        var end: (TrackEnd) -> Unit = {}
        var answer: () -> Unit = {}
        lateinit var earbuds: PlaybackEvents
        override val unavailable: String? = null
        override val bedtimeNote = ""
        override fun saved() = files.toSet()
        override fun save(videoId: String, onDone: (title: String?, error: String?) -> Unit) {
            saves += videoId
            answer = {
                if (videoId in refuses) onDone(null, "video unavailable")
                else {
                    files += videoId
                    onDone("From YouTube", null)
                }
            }
            if (!slow) answer()
        }
        override fun remedy(failed: Boolean) = if (failed) AudioRemedy("Update", "") { it(null) } else null
        override fun earbudsConnected() = connected
        override fun play(track: Track, onEnd: (TrackEnd) -> Unit) {
            played += track.videoId
            parts += track.startMillis to track.endMillis
            onEarbuds = track.onEarbuds
            sounding = true
            end = onEnd
        }
        override fun pause() { sounding = false }
        override fun resume() { sounding = true }
        override fun stop() { sounding = false }
        override fun listen(events: PlaybackEvents) { earbuds = events }
    }

    private fun player(device: Device) = AudioPlayer(device, CoroutineScope(Dispatchers.Unconfined), Random(1))

    private fun AudioPlayer.play(playlist: PlaylistElement) = play(playlist, audios) { _, _ -> }

    @Test
    fun only_play_starts_it_on_the_earbuds_cut_and_it_goes_round() {
        val device = Device()
        val player = player(device)
        // The earbuds put in the ears start nothing by themselves.
        device.earbuds.onPutBack()
        assertEquals(emptyList(), device.played)
        player.play(playlist.copy(random = false))
        assertTrue(device.onEarbuds && device.sounding)
        assertEquals(1_000L to 61_000L, device.parts.single(), "its start and its end are cut")
        repeat(4) { device.end(TrackEnd.Finished) }
        assertEquals(listOf(1, 2, 3, 4, 1).map { "video00000$it" }, device.played)
        assertEquals(Now("playlist-1", "audio-1", Status.Playing), player.now.value)
    }

    @Test
    fun without_earbuds_it_plays_nothing_and_fetches_nothing() {
        val device = Device(connected = false)
        val player = player(device)
        player.play(playlist)
        assertEquals(Status.Stopped to AudioPlayer.CONNECT_EARBUDS, player.now.value.let { it.status to it.message })
        assertEquals(emptyList(), device.played + device.saves)
        // Connected afterwards, it still waits for Play.
        device.connected = true
        device.earbuds.onPutBack()
        assertEquals(emptyList(), device.played)
        // Told not to need them, it plays on anything.
        device.connected = false
        player.play(playlist.copy(onlyWithEarbuds = false))
        assertTrue(device.sounding && !device.onEarbuds)
    }

    @Test
    fun taken_out_it_pauses_and_put_back_it_goes_on_with_what_they_paused_alone() {
        val device = Device()
        val player = player(device)
        player.play(playlist)
        device.earbuds.onTakenOut()
        assertEquals(Status.Paused, player.now.value.status)
        assertFalse(device.sounding)
        device.earbuds.onPutBack()
        assertEquals(Status.Playing, player.now.value.status)
        assertEquals(1, device.played.size, "the same track goes on")
        // What the user paused, the earbuds do not start again, were they taken out meanwhile.
        player.pause()
        device.earbuds.onPutBack()
        assertFalse(device.sounding)
        device.earbuds.onTakenOut()
        device.earbuds.onPutBack()
        assertFalse(device.sounding)
        player.resume()
        assertTrue(device.sounding)
        device.end(TrackEnd.EarbudsGone)
        assertEquals(Status.Stopped, player.now.value.status)
        device.earbuds.onPutBack()
        assertFalse(device.sounding, "disconnected: it waits for Play")
    }

    @Test
    fun one_that_cannot_be_saved_is_passed_and_all_of_them_stop_it() {
        val device = Device(refuses = setOf("video000001"))
        val player = player(device)
        player.play(playlist.copy(random = false))
        assertEquals(listOf("video000002"), device.played)
        assertEquals("video unavailable", player.errors.value["video000001"])
        // Passed at the next round too, without being asked for again, until Play is pressed again.
        repeat(5) { device.end(TrackEnd.Finished) }
        assertEquals(listOf(2, 3, 4, 2, 3, 4).map { "video00000$it" }, device.played)
        assertEquals(1, device.saves.count { it == "video000001" })
        device.refuses = audios.map { AudioDomain.videoIdOf(it.url)!! }.toSet()
        device.files.clear()
        player.play(playlist)
        assertEquals(Status.Stopped to "video unavailable", player.now.value.let { it.status to it.message })
    }

    @Test
    fun a_call_pauses_it_and_it_goes_on_after_unless_the_earbuds_are_out() {
        val device = Device()
        val player = player(device)
        player.play(playlist)
        device.earbuds.onInterrupted()
        assertFalse(device.sounding)
        device.earbuds.onGivenBack()
        assertTrue(device.sounding)
        device.earbuds.onInterrupted()
        device.earbuds.onTakenOut()
        device.earbuds.onGivenBack()
        assertFalse(device.sounding, "the call is over, the earbuds are on the table")
        device.earbuds.onPutBack()
        assertTrue(device.sounding)
        // Nothing plays at all during a call: one answer, not one per audio.
        device.end(TrackEnd.Refused("in a call"))
        assertEquals(Status.Stopped to "in a call", player.now.value.let { it.status to it.message })
        assertEquals(1, device.played.size)
    }

    @Test
    fun they_are_saved_one_at_a_time_and_what_is_played_first() {
        val device = Device(slow = true)
        val player = player(device)
        val names = ArrayList<String>()
        player.save(listOf("video000001", "video000002", "video000003")) { id, title -> names += "$id $title" }
        assertEquals(listOf("video000001"), device.saves, "one at a time")
        assertEquals(3, player.saving.value.size)
        player.play(playlist.copy(random = false, audioIds = listOf("audio-4", "audio-3")))
        assertEquals(Status.Saving, player.now.value.status)
        // Taken out of the ears before it is there: it is saved, and waits for them.
        device.earbuds.onTakenOut()
        device.answer()
        assertEquals(listOf("video000001 From YouTube"), names)
        assertEquals(listOf("video000001", "video000004"), device.saves)
        device.answer()
        assertEquals(listOf("video000004"), device.played)
        assertEquals(Status.Paused to false, player.now.value.status to device.sounding)
        device.earbuds.onPutBack()
        assertEquals(Status.Playing to true, player.now.value.status to device.sounding)
        assertEquals("video000003", device.saves.last(), "the next one, while this one is heard")
        device.answer()
        device.answer()
        assertEquals(4, device.files.size)
        assertEquals(4, player.saved.value.size)
        assertEquals(emptySet(), player.saving.value)
    }

    @Test
    fun what_a_device_lacks_is_offered_where_a_save_failed_and_gone_once_it_worked() {
        val device = Device(refuses = setOf("video000001"))
        val player = player(device)
        assertNull(player.remedy.value)
        player.save(listOf("video000001")) { _, _ -> }
        player.fix(assertNotNull(player.remedy.value))
        assertNull(player.remedy.value)
        assertEquals(emptyMap(), player.errors.value)
    }

    @Test
    fun what_yt_dlp_says_is_told_to_the_user_alone() {
        fun said(text: String) = YtDlp.errorOf("WARNING: [youtube] old\n$text\n")
        assertEquals("Video unavailable", said("ERROR: [youtube] dQw4w9WgXcQ: Video unavailable"))
        assertEquals("Sign in to confirm you're not a bot", said("ERROR: [youtube] dQw4w9WgXcQ: Sign in to confirm you're not a bot. Use --cookies-from-browser or --cookies"))
        assertEquals("YouTube could not be reached.", said("ERROR: [youtube] dQw4w9WgXcQ: Unable to download API page: <urlopen error [Errno 7] No address associated with hostname> (caused by URLError)"))
        assertEquals("Requested format is not available", said("ERROR: [youtube] dQw4w9WgXcQ: Requested format is not available; please report this issue on  https://example.org"))
        assertNull(said("WARNING: nothing"))
        assertEquals("A song", YtDlp.titleOf("\n A song \n"))
        assertTrue(YtDlp.options("/files", "dQw4w9WgXcQ").contains("--output" to "/files/dQw4w9WgXcQ.%(ext)s"))
    }

    @Test
    fun the_end_of_a_track_left_changes_nothing() {
        val device = Device()
        val player = player(device)
        player.play(playlist)
        val old = device.end
        player.skip()
        assertEquals(2, device.played.size)
        old(TrackEnd.Finished)
        assertEquals(2, device.played.size)
        player.stop()
        device.end(TrackEnd.Finished)
        assertEquals(Status.Stopped, player.now.value.status)
        // One audio listened to ends there, on any output.
        player.listen(audios[2]) { _, _ -> }
        assertFalse(device.onEarbuds)
        device.end(TrackEnd.Finished)
        assertEquals(Status.Stopped, player.now.value.status)
        assertEquals(3, device.played.size)
    }

    @Test
    fun a_round_plays_each_once_and_never_the_same_twice_in_a_row() {
        assertTrue(PlaylistElement("p").random && PlaylistElement("p").onlyWithEarbuds, "the defaults asked for")
        val random = Random(3)
        var last: Int? = null
        val orders = HashSet<List<Int>>()
        repeat(200) {
            val round = AudioDomain.round(listOf(1, 2, 3, 4), shuffled = true, last, random)
            assertEquals(listOf(1, 2, 3, 4), round.sorted())
            assertNotEquals(last, round.first())
            last = round.last()
            orders += round
        }
        assertEquals(24, orders.size, "every order comes")
        assertEquals(listOf(7), AudioDomain.round(listOf(7), shuffled = true, 7, random))
    }

    @Test
    fun a_link_is_read_for_its_video_alone() {
        val id = "dQw4w9WgXcQ"
        for (url in listOf(
            "https://www.youtube.com/watch?v=$id", "youtube.com/watch?list=PL1&v=$id&t=3s", "https://youtu.be/$id?si=abc", "https://music.youtube.com/watch?v=$id",
            "https://m.youtube.com/shorts/$id", "https://www.youtube.com/live/$id?feature=share", " https://youtu.be/$id ",
        )) assertEquals(id, AudioDomain.videoIdOf(url), url)
        for (url in listOf(
            "", "hello", "https://example.com/watch?v=$id", "https://youtube.com.evil.com/watch?v=$id", "https://youtu.be/../../x", "https://youtu.be/$id%20--exec",
            "https://www.youtube.com/watch?v=--exec=calc", "https://www.youtube.com/playlist?list=$id",
        )) assertNull(AudioDomain.videoIdOf(url), url)
        // Where the app cannot play it, YouTube opens it where the audio starts.
        assertEquals("https://www.youtube.com/watch?v=dQw4w9WgXcQ", AudioDomain.watchUrl("dQw4w9WgXcQ"))
        assertEquals("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=83s", AudioDomain.watchUrl("dQw4w9WgXcQ", 83_500))
    }

    @Test
    fun a_position_is_written_as_it_is_read() {
        for ((text, millis) in listOf("0:00" to 0L, "1:23" to 83_000L, "1:23.5" to 83_500L, "1:02:03" to 3_723_000L)) {
            assertEquals(millis, AudioDomain.parsePosition(text))
            assertEquals(text, AudioDomain.formatPosition(millis))
        }
        assertEquals(83_000L, AudioDomain.parsePosition("83"))
        for (text in listOf("", ":", "a", "1:", "-3", "1:2:3:4")) assertNull(AudioDomain.parsePosition(text), text)
        assertNull(AudioDomain.healed(AudioElement("a", startMillis = 5_000L, endMillis = 4_000L)).endMillis)
    }

    @Test
    fun they_are_kept_undone_synced_and_absent_from_an_older_payload() {
        val before = SchedulerState.empty()
        var s = r(before, SchedulerIntent.SetAudios(audios))
        s = r(s, SchedulerIntent.SetPlaylists(listOf(playlist)))
        val back = assertNotNull(SchedulerStateCodec.decode(SchedulerStateCodec.encode(s)))
        assertEquals(audios, back.audios)
        assertEquals(listOf(playlist), back.playlists)
        val undone = r(back, SchedulerIntent.Undo)
        assertEquals(emptyList(), undone.playlists, "the unit survives the store")
        assertEquals(audios, undone.audios)
        assertEquals(emptyList(), r(undone, SchedulerIntent.Undo).audios)
        val older = SchedulerStateCodec.encode(before)
        assertFalse("audios" in older || "playlists" in older || "bedtimeDevices" in older, "none written: the older shape")
        assertEquals(before.bedtimeDevices, SchedulerStateCodec.decode(older)!!.bedtimeDevices)
        // Two devices each add one: both stay.
        fun snapshot(st: SchedulerState) = SchedulerStateCodec.encodeSnapshot(st)
        val merged = SchedulerStateCodec.decodeSnapshot(
            SnapshotMerge.merge(snapshot(before), snapshot(before.copy(audios = audios.take(1))), snapshot(before.copy(audios = audios.drop(3), playlists = listOf(playlist))))!!,
        )!!
        assertEquals(setOf("audio-1", "audio-4"), merged.audios.map { it.id }.toSet())
        assertEquals(listOf(playlist), merged.playlists)
    }

    @Test
    fun they_are_elements_found_duplicated_and_deleted_and_a_title_typed_is_kept() {
        val s = SchedulerState.empty().copy(audios = audios, playlists = listOf(playlist))
        val rows = listOf(Kind.Audio, Kind.Playlist).flatMap { SearchDomain.itemResults(s, it, "") }
        assertEquals(audios.map { it.id } + "playlist-1", rows.map { it.id })
        val actions = SearchDomain.addedActions("", setOf(Kind.Audio, Kind.Playlist)).associate { it }
        assertTrue(AddedAction.PlaylistPlay in actions.getValue(Kind.Playlist))
        assertTrue(actions.getValue(Kind.Audio).containsAll(listOf(AddedAction.AudioSource, AddedAction.AudioCut, AddedAction.AudioPlaylists)))
        val deleted = SearchDomain.addedIntents(s, rows.take(1), AddedCommand.Delete(Kind.Audio), 0L).fold(s, ::r)
        assertEquals(3, deleted.audios.size)
        assertEquals(audios.toSet(), r(deleted, SchedulerIntent.Undo).audios.toSet())
        // Saved, an audio takes its video's name, never in place of the user's.
        val named = r(r(s, SchedulerIntent.SetAudios(audios + AudioElement("audio-5", url = link(5)))), SchedulerIntent.NameSavedAudio("video000005", "From YouTube"))
        assertEquals("From YouTube", named.audios.last().title)
        assertEquals("Song 1", r(named, SchedulerIntent.NameSavedAudio("video000001", "From YouTube")).audios.first().title)
    }

    private fun Now(owner: String, audio: String, status: Status) = AudioPlayer.Now(owner, audio, status)
}
