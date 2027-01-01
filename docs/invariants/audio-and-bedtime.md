# Audios, playlists and sleep time

User 2027-01-01: *"The user must be able to save audios from Youtube, remove the start and ending, and add to a playlist
that plays only if the earbuds are on my ears and I hit the play button in the action section of an element. The playlist
is random by default. By default, 2 minutes before the sleep interval, it says it is sleep time and closes the app, and
what the app is able to stop to save battery during sleep like Bluetooth and Wifi."*

## Audios and playlists

- **Two types of element**, `Kind.Audio` and `Kind.Playlist` (`AudioDomain.kt`), persisted and synced like every list of
  elements. **The files are not**: each device saves its own, again if need be. No audio byte goes through the server.
- **The cut is two marks** (`startMillis`, `endMillis`), never a rewrite of the file.
- **What reaches a command or a path is the video's id alone** (`AudioDomain.videoIdOf`, 11 characters of a known
  alphabet), never the text of a link: a link is synced data.
- **Only Play starts a playlist** (`AudioPlayer`): not the earbuds, not a start of the app, not a reconnection.
- **It is paused for as long as one of its causes lasts** (`AudioPlayer.Cause`: the user, the earbuds, a call or another
  player): the earbuds' own "play" goes on with what the earbuds paused, never with what the user paused.
- **"On my ears"** is what the system tells: connected, and the pause and the play the earbuds send when they are taken out
  and put back (the WF-1000XM6's wear detection, a setting of Sony's app) — media keys on Android, the media controls on
  Windows (`WindowsMediaControls`), which does not say where a press comes from: each is taken as the earbuds'. While it
  plays it is routed to the earbuds and stops when they go: never on the device's own speaker.
- **What counts as earbuds is what the system says an output is** (`AudioDeviceInfo`; Windows' form factor,
  `WornOutputs`), not its name: Windows names the WF-1000XM6 after its own Bluetooth driver. The name is the fallback.
- "Listen" on one audio plays on any output, to hear where it is cut.
- `AudioPlatform` is an adapter: the rounds, the causes of a pause, the queue of saves and the failures are
  `AudioPlayer`'s (`AudioPlaylistTest`). Saved one at a time, what is played first; one that failed is not asked for again
  until Play is pressed again.
- **`yt-dlp` saves, on both** (`YtDlp`: one list of options, one reading of its answers). YouTube changes and an older one
  stops working: it is installed and updated **at the user's press alone** — a button on the computer (`AudioRemedy`,
  `DesktopTools`), a save on the phone, which fetches the newest before the first one and after a failed one.
- **On the phone it is the youtubedl-android library's** (`androidApp/YoutubeSaver.kt`, handed over as
  `AndroidAudioHost.save`). Licence GPL-3.0: README § License. Its FFmpeg is left out: that of 0.18.1 cannot start
  (issue 369), and nothing needs it.
- **`PlaylistService` runs from the press of Play to the end, pauses included**: Android starts no foreground service for
  an app that is not on the screen, and silences one that plays without it.

## Sleep time

- **Two minutes before a "sleep" block of the calendar** (`Bedtime.nextSleep`): the schedule's nights and the "sleep"
  periods the user placed; blocks that touch are one. Said, then `closeAppForSleep` once the state is written.
- **The block is looked for when what lays it changes, and once it is passed; a tick only compares two instants**
  (`SchedulerEngine.launchBedtime`). The tick and the search are two jobs: one job restarted by each tick would never
  finish a search longer than a tick.
- **Only an instant crossed while the app runs closes it** (at most 60 s late): opened in the night, the app stays open.
- **On the phone the OS holds both alarms** (`androidApp/Bedtime.kt`): sleep time, and the end of the sleep, which starts
  the app again. The user's alarms are OS alarms and ring meanwhile. A reboot in the night re-arms the end. **In a call it
  waits**, two minutes at a time: Wi-Fi or Bluetooth going off would cut it.
- **On a computer its alarms do not ring while it is closed**, so it opens again three minutes before the next ring, or at
  the end of the sleep: a task given to Windows that runs once and removes itself (`DesktopReopen`), by the installed app
  alone. Elsewhere the user opens it. "Close the app at sleep time" (`BedtimeDevices`, synced): every device, the phone
  only, off.
- **Wi-Fi and Bluetooth, on the phone alone, through a helper** (`:androidRadios`): Android answers
  `setWifiEnabled` to no application whose target is 29 or more, and `BluetoothAdapter.disable` to none from 33. The helper's
  target stays at 28 for that, its receiver answers only what is signed with OmniApp's key, and it turns on in the morning only
  what it turned off. "Try Wi-Fi and Bluetooth off" does it for a few seconds by day: a phone that asks is answered then.
